"""M4-4 设置页与异常状态框架：状态字典 + 备份时间描述 + 5 秒撤销条。

纯算法层，与渲染平台无关。三端（Python/Swift/Kotlin）同步实现。

规格来源（方案文档 4.7 状态框架 / 前端设计文档）：
状态字典（每个异常只有一种说法，并给出下一步）：
    识别中       → 页脚 4px 进度点，无文案
    该页未识别   → 搜索结果底部淡字「还有 N 页在识别，稍后可见」
    备份未完成   → 设置页淡字「上次备份 X 天前」
    空间不足     → 贴边提示条「空间不足，已暂停备份。去清理」
    内容将丢失   → 全产品唯一模态「这页有未保存的修改，先保存再离开」

规则：错误不进模态框；可逆优先于警告，删除后提供 5 秒撤销条，不弹确认。
"""

from enum import Enum
from dataclasses import dataclass


UNDO_BAR_DURATION_MS = 5000     # 撤销条展示时长（5 秒）


class StatusKind(str, Enum):
    """异常状态类型。"""
    RECOGNIZING = "recognizing"        # 识别中
    NOT_RECOGNIZED = "not_recognized"  # 该页未识别
    BACKUP_STALE = "backup_stale"      # 备份未完成
    QUOTA_EXCEEDED = "quota_exceeded"  # 空间不足
    UNSAVED = "unsaved"                # 内容将丢失


@dataclass
class StatusMessage:
    """状态字典条目：文案 + 呈现形态 + 下一步。"""
    kind: StatusKind
    text: str                 # 文案（无文案则为空串）
    presentation: str         # 呈现形态：progressDot / footnote / strip / modal
    action: str               # 下一步指引（无则为空串）
    modal: bool               # 是否模态（全产品仅「内容将丢失」为模态）


def status_message(kind: StatusKind, pending_pages: int = 0,
                   days_ago: int = 0) -> StatusMessage:
    """返回状态字典中唯一文案与呈现形态。

    - 识别中：无文案，页脚 4px 进度点
    - 该页未识别：底部淡字「还有 N 页在识别，稍后可见」
    - 备份未完成：设置页淡字「上次备份 X 天前」
    - 空间不足：贴边提示条「空间不足，已暂停备份。去清理」
    - 内容将丢失：唯一模态「这页有未保存的修改，先保存再离开」
    """
    if kind == StatusKind.RECOGNIZING:
        return StatusMessage(kind, "", "progressDot", "", modal=False)
    if kind == StatusKind.NOT_RECOGNIZED:
        return StatusMessage(
            kind,
            f"还有 {pending_pages} 页在识别，稍后可见",
            "footnote", "", modal=False)
    if kind == StatusKind.BACKUP_STALE:
        return StatusMessage(
            kind,
            backup_age_text(days_ago),
            "footnote", "", modal=False)
    if kind == StatusKind.QUOTA_EXCEEDED:
        return StatusMessage(
            kind,
            "空间不足，已暂停备份。去清理",
            "strip", "去清理", modal=False)
    if kind == StatusKind.UNSAVED:
        return StatusMessage(
            kind,
            "这页有未保存的修改，先保存再离开",
            "modal", "先保存再离开", modal=True)
    raise ValueError(f"未知状态 {kind}")


def backup_age_text(days_ago: int) -> str:
    """备份时间描述：「上次备份 X 天前」，当天备份为「上次备份今天」。"""
    if days_ago <= 0:
        return "上次备份今天"
    return f"上次备份 {days_ago} 天前"


def is_modal(kind: StatusKind) -> bool:
    """是否模态。全产品唯一模态是「内容将丢失」。"""
    return kind == StatusKind.UNSAVED


@dataclass
class UndoBar:
    """5 秒撤销条状态。"""
    remaining_ms: int
    active: bool = True

    def tick(self, dt_ms: int) -> "UndoBar":
        """倒计时一步；归零后失效。"""
        if not self.active:
            return self
        remaining = self.remaining_ms - dt_ms
        if remaining <= 0:
            return UndoBar(0, active=False)
        return UndoBar(remaining, active=True)


def new_undo_bar() -> UndoBar:
    """删除类操作后创建 5 秒撤销条（可逆优先，不弹确认）。"""
    return UndoBar(UNDO_BAR_DURATION_MS, active=True)


def undo_bar_active(bar: UndoBar) -> bool:
    """撤销条是否仍在 5 秒窗口内可撤销。"""
    return bar.active and bar.remaining_ms > 0
