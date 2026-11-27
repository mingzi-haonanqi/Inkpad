"""备份包：manifest、校验、还原落地规则（M2-2 数据层纯计算部分）。

对应《后端业务处理设计文档》第五节（备份包格式）与第六节（备份与还原）：
  - .inkpad 为 zip 容器，manifest.json 描述版本/时间/校验清单
  - 还原六步校验：zip 可读 → format_version → sha256 → integrity_check →
    页数/块数一致 → 空间足够
  - 落地规则：同名且 base_etag 相同判重；同名不同保留两份；用户覆盖时旧者
    进回收站（快照保留 7 天）
  - ConflictPolicy：keepBoth / preferIncoming / preferLocal

本模块为「备份包逻辑」的纯计算部分，不含真实 zip 读写与 SQLite 校验，
只定义：
  - manifest 数据结构的构造与解析（字段语义与默认值）
  - 六步校验的判定顺序与失败归类（DomainError 映射）
  - 还原冲突消解（同名判重 / 保留两份 / 覆盖进回收站）
  - 备份文件名生成
真实 zip / sha256 / integrity_check 由业务层真实依赖（ZIPFoundation /
java.util.zip / SQLite）在运行时执行，本模块提供判定逻辑。

约束（D3/D5）：不 import UI、不 import 数据库驱动，纯计算。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
from enum import Enum
from typing import Dict, List, Optional, Tuple

# 备份包格式标识与版本（后端 5.1）
FORMAT_NAME = "inkpad"
FORMAT_VERSION = 1

# 快照回收站保留天数（后端 5.4：覆盖时旧者进回收站保留 7 天）
RECYCLE_SNAPSHOT_DAYS = 7


class ImportStep(Enum):
    """还原六步校验（后端 5.3）。"""
    ZIP_READABLE = "zip_readable"           # 1 zip 可读、manifest 存在
    FORMAT_VERSION = "format_version"       # 2 format_version ≤ 支持上限
    SHA256 = "sha256"                        # 3 每个文件 sha256 匹配
    INTEGRITY = "integrity"                  # 4 SQLite integrity_check 通过
    CONTENT_COUNT = "content_count"          # 5 页数/块数与 manifest 一致
    SPACE = "space"                          # 6 目标库空间足够


class ConflictPolicy(Enum):
    """还原冲突策略（契约 3.2 ConflictPolicy）。"""
    KEEP_BOTH = "keepBoth"
    PREFER_INCOMING = "preferIncoming"
    PREFER_LOCAL = "preferLocal"


@dataclass
class ManifestFile:
    """manifest.files 中的一项（后端 5.1）。"""
    path: str
    size: int
    sha256: str


@dataclass
class BackupManifest:
    """备份包 manifest.json（后端 5.1）。"""
    format: str = FORMAT_NAME
    format_version: int = FORMAT_VERSION
    app_version: str = "1.0.0"
    created_at: int = 0                      # epoch 毫秒
    notebook_id: str = ""
    notebook_title: str = ""
    page_count: int = 0
    files: List[ManifestFile] = field(default_factory=list)
    base_etag: str = ""                      # 打包时库整体版本指纹

    @property
    def package_id(self) -> str:
        """包唯一标识（用于 restoreBackup 去重，契约 2.7）。"""
        return self.base_etag or self.notebook_id

    def to_dict(self) -> Dict:
        return {
            "format": self.format,
            "format_version": self.format_version,
            "app_version": self.app_version,
            "created_at": self.created_at,
            "notebook_id": self.notebook_id,
            "notebook_title": self.notebook_title,
            "page_count": self.page_count,
            "files": [{"path": f.path, "size": f.size, "sha256": f.sha256}
                      for f in self.files],
            "base_etag": self.base_etag,
        }

    @classmethod
    def from_dict(cls, d: Dict) -> "BackupManifest":
        return cls(
            format=d.get("format", FORMAT_NAME),
            format_version=d.get("format_version", 1),
            app_version=d.get("app_version", "1.0.0"),
            created_at=d.get("created_at", 0),
            notebook_id=d.get("notebook_id", ""),
            notebook_title=d.get("notebook_title", ""),
            page_count=d.get("page_count", 0),
            files=[ManifestFile(path=f["path"], size=f["size"], sha256=f["sha256"])
                   for f in d.get("files", [])],
            base_etag=d.get("base_etag", ""),
        )


def backup_filename(title: str, now_ms: int) -> str:
    """备份包命名：<笔记本名>-<yyyyMMdd-HHmm>.inkpad（后端 5.2）。

    重名自动加序号由业务层文件系统处理。
    """
    t = (title or "").strip() or "未命名笔记本"
    dt = datetime.utcfromtimestamp(now_ms / 1000.0)
    return f"{t}-{dt.strftime('%Y%m%d-%H%M')}.inkpad"


@dataclass
class ImportConflict:
    """单个冲突（契约 ImportConflictDTO）。"""
    page_id: str
    page_title: str
    local_updated_at: int
    incoming_updated_at: int
    resolution: str = "keepBoth"           # keepBoth / keepLocal / keepIncoming


@dataclass
class RestoreReport:
    """还原报告（契约 ImportReportDTO）。"""
    restored: int
    skipped: int
    conflicts: List[ImportConflict] = field(default_factory=list)
    warnings: List[str] = field(default_factory=list)
    elapsed_ms: int = 0


@dataclass
class RestoreDecision:
    """同名笔记本还原的落地决策（后端 5.4）。"""
    action: str          # "restore" | "duplicate" | "keep_both" | "replace"
    title_suffix: str = ""   # 保留两份时追加来源后缀，如「 (备份)」


def decide_restore(local_base_etag: str,
                   incoming_base_etag: str,
                   policy: ConflictPolicy) -> RestoreDecision:
    """同名笔记本还原的落地规则（后端 5.4）。

    - base_etag 相同 → 判重（duplicate），提示「已存在相同内容」
    - base_etag 不同：
        keepBoth        → keep_both，新还原者标题追加「 (备份)」
        preferIncoming  → replace，旧者进回收站（快照保留 7 天）
        preferLocal     → 跳过（保留本地）
    """
    if local_base_etag and local_base_etag == incoming_base_etag:
        return RestoreDecision(action="duplicate")
    if policy == ConflictPolicy.KEEP_BOTH:
        return RestoreDecision(action="keep_both", title_suffix=" (备份)")
    if policy == ConflictPolicy.PREFER_INCOMING:
        return RestoreDecision(action="replace")
    # preferLocal
    return RestoreDecision(action="skip")


def resolve_conflict(page_id: str, page_title: str,
                     local_updated_at: int, incoming_updated_at: int,
                     policy: ConflictPolicy) -> str:
    """单页级冲突消解（契约 ImportConflictDTO.resolution）。

    返回 resolution：keepBoth / keepLocal / keepIncoming。
    """
    if policy == ConflictPolicy.KEEP_BOTH:
        return "keepBoth"
    if policy == ConflictPolicy.PREFER_INCOMING:
        return "keepIncoming"
    return "keepLocal"


# MARK: - 六步校验

@dataclass
class ImportCheck:
    """一步校验结果。"""
    step: ImportStep
    ok: bool
    error: str = ""          # 失败时的 DomainError 归类
    detail: str = ""         # 失败提示文案


def check_format_version(incoming: int, supported: int = FORMAT_VERSION) -> ImportCheck:
    """步骤 2：format_version ≤ 支持上限，否则 schemaTooNew。"""
    ok = incoming <= supported
    return ImportCheck(
        step=ImportStep.FORMAT_VERSION,
        ok=ok,
        error="" if ok else "schemaTooNew",
        detail="" if ok else "文件由更新版本创建，请升级 App",
    )


def check_sha256(actual: str, expected: str) -> ImportCheck:
    """步骤 3：文件 sha256 匹配，否则 corrupted。"""
    ok = actual == expected
    return ImportCheck(
        step=ImportStep.SHA256,
        ok=ok,
        error="" if ok else "corrupted",
        detail="" if ok else "文件不完整，请重新导出",
    )


def check_content_count(manifest_pages: int, actual_pages: int,
                        manifest_chunks: int, actual_chunks: int) -> ImportCheck:
    """步骤 5：页数、笔迹块数与 manifest 一致，否则 corrupted。"""
    ok = (manifest_pages == actual_pages) and (manifest_chunks == actual_chunks)
    return ImportCheck(
        step=ImportStep.CONTENT_COUNT,
        ok=ok,
        error="" if ok else "corrupted",
        detail="" if ok else "内容缺失，无法还原",
    )


def check_space(estimated_bytes: int, available_bytes: int) -> ImportCheck:
    """步骤 6：目标库空间足够（预估体积 × 2），否则 quotaExceeded。"""
    need = estimated_bytes * 2
    ok = available_bytes >= need
    return ImportCheck(
        step=ImportStep.SPACE,
        ok=ok,
        error="" if ok else "quotaExceeded",
        detail="" if ok else "空间不足，清理后重试",
    )


def run_import_checks(checks: List[ImportCheck]) -> Tuple[bool, Optional[str]]:
    """按序执行六步校验，任一失败即中止（后端 5.3）。

    返回 (通过?, 失败的错误归类)。顺序即 checks 列表顺序。
    """
    for c in checks:
        if not c.ok:
            return False, c.error or "corrupted"
    return True, None


# MARK: - 回收站（快照保留）

def within_recycle_window(days_since: float,
                          window_days: int = RECYCLE_SNAPSHOT_DAYS) -> bool:
    """覆盖进回收站后，快照是否仍在保留窗口内（7 天）。"""
    return 0.0 <= days_since <= window_days
