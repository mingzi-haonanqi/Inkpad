"""契约仓储的 SQLite 落库实现。

每个仓储对应 schema.sql 的一张或多张表，实现契约层同名接口。
笔迹读写复用 canvas_core.storage 的分块/编码/etag，本层只做：
  压缩 → 落库 → 解压 → 校验。

软删除统一规则：delete 写 deleted_at 墓碑（不物理删），
purge_deleted() 清理超过 30 天的墓碑行。
"""
from __future__ import annotations

import sqlite3
import time
from typing import List, Optional, Tuple

from .. import storage as _storage
from ..stroke import Stroke
from ..point import Point
from . import compress as _compress
from .bigram import bigram as _bigram

_DELETED_RETENTION_MS = 30 * 24 * 60 * 60 * 1000


def _now_ms() -> int:
    return int(time.time() * 1000)


# ---------------------------------------------------------------------------
# NotebookRepository
# ---------------------------------------------------------------------------

class NotebookRepository:
    """notebook / section 表。"""

    def __init__(self, conn: sqlite3.Connection):
        self._conn = conn

    def list_notebooks(self, include_deleted: bool = False) -> List[dict]:
        sql = "SELECT * FROM notebook"
        if not include_deleted:
            sql += " WHERE deleted_at IS NULL"
        sql += " ORDER BY sort_index"
        return [dict(r) for r in self._conn.execute(sql)]

    def create_notebook(self, title: str = "未命名笔记本",
                        cover_color: str | None = None) -> dict:
        nid = _ulid()
        now = _now_ms()
        # 排序取末尾：当前最大 sort_index + 1000
        row = self._conn.execute(
            "SELECT COALESCE(MAX(sort_index), 0) AS m FROM notebook"
        ).fetchone()
        sort_index = (row["m"] or 0) + 1000
        self._conn.execute(
            "INSERT INTO notebook (id, title, cover_color, sort_index, created_at, updated_at)"
            " VALUES (?, ?, ?, ?, ?, ?)",
            (nid, title or "未命名笔记本", cover_color, sort_index, now, now),
        )
        self._conn.commit()
        return self.get_notebook(nid)

    def get_notebook(self, nid: str) -> dict:
        row = self._conn.execute(
            "SELECT * FROM notebook WHERE id = ?", (nid,)
        ).fetchone()
        if row is None:
            raise KeyError(nid)
        return dict(row)

    def rename_notebook(self, nid: str, title: str) -> dict:
        self._conn.execute(
            "UPDATE notebook SET title = ?, updated_at = ? WHERE id = ?",
            (title or "未命名笔记本", _now_ms(), nid),
        )
        self._conn.commit()
        return self.get_notebook(nid)

    def reorder_notebooks(self, ordered_ids: List[str]) -> None:
        for i, nid in enumerate(ordered_ids):
            self._conn.execute(
                "UPDATE notebook SET sort_index = ? WHERE id = ?",
                ((i + 1) * 1000, nid),
            )
        self._conn.commit()

    def delete_notebook(self, nid: str) -> None:
        self._conn.execute(
            "UPDATE notebook SET deleted_at = ? WHERE id = ?", (_now_ms(), nid)
        )
        self._conn.commit()

    def restore_notebook(self, nid: str) -> dict:
        self._conn.execute(
            "UPDATE notebook SET deleted_at = NULL WHERE id = ?", (nid,)
        )
        self._conn.commit()
        return self.get_notebook(nid)

    # ---- section ----

    def list_sections(self, notebook_id: str) -> List[dict]:
        return [dict(r) for r in self._conn.execute(
            "SELECT * FROM section WHERE notebook_id = ? AND deleted_at IS NULL"
            " ORDER BY sort_index", (notebook_id,))]

    def create_section(self, notebook_id: str, title: str) -> dict:
        sid = _ulid()
        row = self._conn.execute(
            "SELECT COALESCE(MAX(sort_index), 0) AS m FROM section WHERE notebook_id = ?",
            (notebook_id,),
        ).fetchone()
        sort_index = (row["m"] or 0) + 1000
        self._conn.execute(
            "INSERT INTO section (id, notebook_id, title, sort_index) VALUES (?, ?, ?, ?)",
            (sid, notebook_id, title, sort_index),
        )
        self._conn.commit()
        return dict(self._conn.execute(
            "SELECT * FROM section WHERE id = ?", (sid,)).fetchone())

    def delete_section(self, sid: str) -> None:
        self._conn.execute(
            "UPDATE section SET deleted_at = ? WHERE id = ?", (_now_ms(), sid)
        )
        self._conn.commit()


# ---------------------------------------------------------------------------
# PageRepository
# ---------------------------------------------------------------------------

class PageRepository:
    """page / page_meta / stroke_chunk / text_block / derived_graphic / tag 表。"""

    def __init__(self, conn: sqlite3.Connection):
        self._conn = conn

    # ---- page ----

    def list_pages(self, notebook_id: str,
                   include_deleted: bool = False) -> List[dict]:
        sql = "SELECT * FROM page WHERE notebook_id = ?"
        if not include_deleted:
            sql += " AND deleted_at IS NULL"
        sql += " ORDER BY sort_index"
        return [dict(r) for r in self._conn.execute(sql, (notebook_id,))]

    def create_page(self, notebook_id: str, width_mm: float = 210.0,
                    height_mm: float = 297.0, template: str = "blank",
                    section_id: str | None = None) -> dict:
        pid = _ulid()
        row = self._conn.execute(
            "SELECT COALESCE(MAX(sort_index), 0) AS m FROM page WHERE notebook_id = ?",
            (notebook_id,),
        ).fetchone()
        sort_index = (row["m"] or 0) + 1000
        self._conn.execute(
            "INSERT INTO page (id, notebook_id, section_id, sort_index, width_mm,"
            " height_mm, template, bg_kind, updated_at) VALUES (?,?,?,?,?,?,?,?,?)",
            (pid, notebook_id, section_id, sort_index, width_mm, height_mm,
             template, "none", _now_ms()),
        )
        self._conn.execute(
            "INSERT OR REPLACE INTO page_meta (page_id) VALUES (?)", (pid,)
        )
        self._conn.commit()
        return self.get_page(pid)

    def get_page(self, pid: str) -> dict:
        row = self._conn.execute(
            "SELECT * FROM page WHERE id = ?", (pid,)).fetchone()
        if row is None:
            raise KeyError(pid)
        return dict(row)

    def delete_page(self, pid: str) -> None:
        self._conn.execute(
            "UPDATE page SET deleted_at = ? WHERE id = ?", (_now_ms(), pid)
        )
        self._conn.commit()

    def update_page_meta(self, pid: str, title: str | None = None,
                         star: bool | None = None) -> None:
        sets, args = [], []
        if title is not None:
            sets.append("title = ?")
            args.append(title)
        if star is not None:
            sets.append("star = ?")
            args.append(1 if star else 0)
        if sets:
            sets.append("")
            args.append(pid)
            self._conn.execute(
                f"UPDATE page_meta SET {', '.join(sets[:-1])} WHERE page_id = ?",
                args,
            )
            self._conn.commit()

    # ---- stroke_chunk（压缩落库 + etag 校验） ----

    def save_strokes(self, page_id: str, strokes: List[Stroke]) -> int:
        """将一页笔迹分块压缩落库，返回落库块数。"""
        chunks = _storage.chunk_strokes(page_id, strokes)
        for c in chunks:
            compressed = _compress.compress(c.data)
            self._conn.execute(
                "INSERT OR REPLACE INTO stroke_chunk (page_id, chunk_no, data, etag, version)"
                " VALUES (?, ?, ?, ?, 1)",
                (page_id, c.chunk_no, compressed, c.etag),
            )
        self._conn.execute(
            "UPDATE page SET updated_at = ? WHERE id = ?", (_now_ms(), page_id)
        )
        self._conn.commit()
        return len(chunks)

    def load_strokes(self, page_id: str) -> List[Stroke]:
        """读取一页全部笔迹（解压 + etag 校验）。"""
        rows = self._conn.execute(
            "SELECT chunk_no, data, etag FROM stroke_chunk WHERE page_id = ?"
            " ORDER BY chunk_no", (page_id,),
        ).fetchall()
        strokes: List[Stroke] = []
        for r in rows:
            raw = _compress.decompress(r["data"])
            # etag 校验：sha256(解压后 data) == 存库 etag
            if _storage.sha256_hex(raw) != r["etag"]:
                raise ValueError(f"etag 校验失败：page={page_id} chunk={r['chunk_no']}")
            # 解码块内笔迹
            strokes.extend(_decode_chunk_data(raw))
        return strokes

    def chunk_etags(self, page_id: str) -> List[str]:
        return [r["etag"] for r in self._conn.execute(
            "SELECT etag FROM stroke_chunk WHERE page_id = ? ORDER BY chunk_no",
            (page_id,))]

    def delete_strokes(self, page_id: str, stroke_ids: List[str]) -> List[int]:
        """增量删除指定笔迹：过滤后重写受影响块，重算 etag，写 op_log。

        语义（后端 4.4 / issue IKYLCQ）：
          - 读取该页全部块，解压解码出所有笔迹；
          - 剔除 stroke_ids 命中的笔迹；
          - 剩余笔迹按 32 笔/块重新分块，全量重写 stroke_chunk；
          - 记录一条 erase op_log（payload 为被删笔迹 id 的紧凑字节）；
          - 返回受影响（被重写）的块号列表，前端据此重绘。

        说明：块号重排后可能与旧块号不同，返回的是重写后的全部块号。
        """
        to_delete = set(stroke_ids)
        if not to_delete:
            return []
        strokes = self.load_strokes(page_id)
        remaining = [s for s in strokes if s.id not in to_delete]
        # 记录 op_log（被删笔迹 id）
        payload = b"\x00".join(sid.encode("utf-8") for sid in stroke_ids)
        self._conn.execute(
            "INSERT INTO op_log (page_id, type, payload, created_at)"
            " VALUES (?, 'erase', ?, ?)",
            (page_id, payload, _now_ms()),
        )
        # 删除该页旧块，重写剩余
        self._conn.execute(
            "DELETE FROM stroke_chunk WHERE page_id = ?", (page_id,))
        if remaining:
            chunks = _storage.chunk_strokes(page_id, remaining)
            for c in chunks:
                compressed = _compress.compress(c.data)
                self._conn.execute(
                    "INSERT INTO stroke_chunk (page_id, chunk_no, data, etag, version)"
                    " VALUES (?, ?, ?, ?, 1)",
                    (page_id, c.chunk_no, compressed, c.etag),
                )
        self._conn.execute(
            "UPDATE page SET updated_at = ? WHERE id = ?", (_now_ms(), page_id)
        )
        self._conn.commit()
        return [c.chunk_no for c in
                (_storage.chunk_strokes(page_id, remaining) if remaining else [])]

    # ---- tag ----

    def add_tag(self, page_id: str, name: str) -> None:
        tag_id = self._ensure_tag(name)
        self._conn.execute(
            "INSERT OR IGNORE INTO page_tag (page_id, tag_id) VALUES (?, ?)",
            (page_id, tag_id),
        )
        self._conn.commit()

    def remove_tag(self, page_id: str, name: str) -> None:
        row = self._conn.execute(
            "SELECT id FROM tag WHERE name = ?", (name,)).fetchone()
        if row:
            self._conn.execute(
                "DELETE FROM page_tag WHERE page_id = ? AND tag_id = ?",
                (page_id, row["id"]),
            )
            self._conn.commit()

    def _ensure_tag(self, name: str) -> str:
        row = self._conn.execute(
            "SELECT id FROM tag WHERE name = ? COLLATE NOCASE", (name,)
        ).fetchone()
        if row:
            return row["id"]
        tid = _ulid()
        self._conn.execute(
            "INSERT INTO tag (id, name) VALUES (?, ?)", (tid, name)
        )
        return tid


# ---------------------------------------------------------------------------
# HistoryRepository（op_log / snapshot）
# ---------------------------------------------------------------------------

class HistoryRepository:
    def __init__(self, conn: sqlite3.Connection):
        self._conn = conn

    def append_op(self, page_id: str, op_type: str, payload: bytes) -> int:
        cur = self._conn.execute(
            "INSERT INTO op_log (page_id, type, payload, created_at) VALUES (?,?,?,?)",
            (page_id, op_type, payload, _now_ms()),
        )
        self._conn.commit()
        return cur.lastrowid

    def recent_ops(self, page_id: str, limit: int = 50) -> List[dict]:
        return [dict(r) for r in self._conn.execute(
            "SELECT * FROM op_log WHERE page_id = ? ORDER BY id DESC LIMIT ?",
            (page_id, limit))]

    def add_snapshot(self, scope: str, target_id: str | None,
                     file_key: str, size: int) -> int:
        cur = self._conn.execute(
            "INSERT INTO snapshot (scope, target_id, file_key, size, created_at)"
            " VALUES (?,?,?,?,?)",
            (scope, target_id, file_key, size, _now_ms()),
        )
        self._conn.commit()
        return cur.lastrowid

    def list_snapshots(self, scope: str, target_id: str | None = None) -> List[dict]:
        sql = "SELECT * FROM snapshot WHERE scope = ?"
        args: list = [scope]
        if target_id is not None:
            sql += " AND target_id = ?"
            args.append(target_id)
        sql += " ORDER BY id DESC"
        return [dict(r) for r in self._conn.execute(sql, args)]


# ---------------------------------------------------------------------------
# SearchRepository（page_index / page_fts）
# ---------------------------------------------------------------------------

class SearchRepository:
    def __init__(self, conn: sqlite3.Connection):
        self._conn = conn

    def index_page(self, page_id: str, text: str, conf: float = 0.0,
                   boxes: bytes | None = None) -> None:
        self._conn.execute(
            "INSERT OR REPLACE INTO page_index (page_id, text, boxes, conf)"
            " VALUES (?, ?, ?, ?)",
            (page_id, text, boxes, conf),
        )
        # 同步 FTS5：page_fts 以 page_index 为外部内容表，rowid 对齐 page_index 的隐式 rowid。
        # 中文 bigram 切分（issue IKYLC8），使 2 字子串可检索。
        ft_text = _bigram(text)
        self._conn.execute(
            "INSERT INTO page_fts (rowid, text) VALUES ((SELECT rowid FROM page_index WHERE page_id = ?), ?)",
            (page_id, ft_text),
        )
        self._conn.commit()

    def search(self, query: str, limit: int = 50) -> List[dict]:
        # 查询串同样 bigram 切分，与写入 token 同构
        q = _bigram(query)
        if not q:
            return []
        rows = self._conn.execute(
            "SELECT pi.page_id, pi.conf,"
            " snippet(page_fts, 0, '<b>', '</b>', '...', 12) AS sn"
            " FROM page_fts JOIN page_index pi ON pi.rowid = page_fts.rowid"
            " WHERE page_fts MATCH ? ORDER BY bm25(page_fts) LIMIT ?",
            (q, limit),
        )
        return [dict(r) for r in rows]


# ---------------------------------------------------------------------------
# SettingsRepository（kv）
# ---------------------------------------------------------------------------

class SettingsRepository:
    def __init__(self, conn: sqlite3.Connection):
        self._conn = conn

    def get(self, key: str, default: str | None = None) -> str | None:
        row = self._conn.execute(
            "SELECT v FROM kv WHERE k = ?", (key,)).fetchone()
        return row["v"] if row else default

    def set(self, key: str, value: str) -> None:
        self._conn.execute(
            "INSERT OR REPLACE INTO kv (k, v) VALUES (?, ?)", (key, value)
        )
        self._conn.commit()


# ---------------------------------------------------------------------------
# 工具
# ---------------------------------------------------------------------------

def _ulid() -> str:
    from . import ulid
    return ulid.new_ulid()


def _decode_chunk_data(data: bytes) -> List[Stroke]:
    """把一块的紧凑二进制解码为 Stroke 列表（复用 storage.decode_strokes）。"""
    return _storage.decode_strokes(data)
