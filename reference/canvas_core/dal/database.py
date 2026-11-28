"""SQLite 数据库封装：建库、PRAGMA、schema 迁移、仓储门面。

对应 schema.sql 的权威定义。本模块：
  - 打开/创建数据库，施加 WAL / synchronous=NORMAL / foreign_keys=ON；
  - 执行 schema.sql 建 13 表 + FTS5 虚拟表 + schema_version；
  - 用 PRAGMA user_version 做迁移版本控制（kv.schema_version 作双保险）；
  - 暴露各仓储（Notebook/Page/History/Search/Settings）的落库实现。
"""
from __future__ import annotations

import os
import sqlite3
from typing import Optional

from . import ulid, compress
from .repositories import (
    NotebookRepository,
    PageRepository,
    HistoryRepository,
    SearchRepository,
    SettingsRepository,
)

# 权威 schema 文件（相对本文件定位）
_SCHEMA_PATH = os.path.join(os.path.dirname(__file__), "..", "..", "schema.sql")

# 软删除墓碑保留天数（后端 3.1：30 天后物理清理）
_DELETED_RETENTION_MS = 30 * 24 * 60 * 60 * 1000


def _now_ms() -> int:
    import time
    return int(time.time() * 1000)


class Database:
    """砚 Inkpad 本地库门面。一个实例 = 一个 SQLite 连接（WAL）。"""

    def __init__(self, path: str):
        self.path = path
        self._conn = sqlite3.connect(path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._apply_pragmas()
        self._migrate()

        # 仓储
        self.notebooks = NotebookRepository(self._conn)
        self.pages = PageRepository(self._conn)
        self.history = HistoryRepository(self._conn)
        self.search = SearchRepository(self._conn)
        self.settings = SettingsRepository(self._conn)

    # ---- 生命周期 ----

    def close(self) -> None:
        self._conn.close()

    def __enter__(self) -> "Database":
        return self

    def __exit__(self, *exc) -> None:
        self.close()

    def _apply_pragmas(self) -> None:
        self._conn.execute("PRAGMA journal_mode = WAL")
        self._conn.execute("PRAGMA synchronous = NORMAL")
        self._conn.execute("PRAGMA foreign_keys = ON")

    # ---- 迁移 ----

    def _migrate(self) -> None:
        """执行 schema.sql 建表；已建库则跳过（幂等）。"""
        # schema.sql 内已含 CREATE TABLE IF NOT EXISTS 语义等价（首建）
        if not self._schema_loaded():
            self._load_schema()
            self._conn.execute(
                "INSERT OR REPLACE INTO kv (k, v) VALUES ('schema_version', '1')"
            )
            self._conn.execute("PRAGMA user_version = 1")
            self._conn.commit()

    def _schema_loaded(self) -> bool:
        try:
            row = self._conn.execute(
                "SELECT v FROM kv WHERE k = 'schema_version'"
            ).fetchone()
            return row is not None
        except sqlite3.OperationalError:
            return False

    def _load_schema(self) -> None:
        """执行 schema.sql。表定义用 IF NOT EXISTS 保证幂等。"""
        if not os.path.exists(_SCHEMA_PATH):
            # 兜底：schema 文件不存在时用内联最小定义，避免硬依赖路径
            raise FileNotFoundError(f"schema 文件缺失：{_SCHEMA_PATH}")
        with open(_SCHEMA_PATH, "r", encoding="utf-8") as f:
            script = f.read()
        # 逐条执行（schema.sql 含 PRAGMA 与注释）
        self._conn.executescript(script)

    # ---- 通用工具（供仓储复用） ----

    def purge_deleted(self) -> int:
        """物理清理超过 30 天墓碑的行（后端 3.1 / issue IKYLCQ）。

        覆盖 notebook / section / page 三张带 deleted_at 的表；子表
        （stroke_chunk/page_meta/text_block/derived_graphic/page_index/
        page_tag）依赖外键 ON DELETE CASCADE 自动级联删除。

        删除顺序：page → section → notebook，确保级联正确触发。
        返回本次物理删除的行数（三表之和）。
        """
        cutoff = _now_ms() - _DELETED_RETENTION_MS
        total = 0
        for table in ("page", "section", "notebook"):
            cur = self._conn.execute(
                f"DELETE FROM {table} WHERE deleted_at IS NOT NULL"
                f" AND deleted_at < ?",
                (cutoff,),
            )
            total += cur.rowcount
        self._conn.commit()
        return total

    @staticmethod
    def now_ms() -> int:
        return _now_ms()

    @staticmethod
    def new_id() -> str:
        return ulid.new_ulid()

    @staticmethod
    def compress(data: bytes) -> bytes:
        return compress.compress(data)

    @staticmethod
    def decompress(data: bytes) -> bytes:
        return compress.decompress(data)

    def commit(self) -> None:
        self._conn.commit()

    @property
    def conn(self) -> sqlite3.Connection:
        return self._conn
