"""DAL 真库落库测试（pytest）。

验证：
  1. 建库后 13 表 + FTS5 存在，schema_version=1；
  2. notebook/page/section 增删改查 + 软删除墓碑；
  3. 笔迹压缩落库 → 解压读取 → etag 与 storage 纯计算一致；
  4. 分块 32 笔/块，压缩后数据可往返；
  5. 跨端一致性：落库 etag == storage.chunk_strokes 的 etag。
"""
import os
import tempfile
import time

import pytest

from canvas_core.dal import Database, compress
from canvas_core.storage import chunk_strokes, sha256_hex
from canvas_core.stroke import Stroke
from canvas_core.point import Point


@pytest.fixture
def db():
    fd, path = tempfile.mkstemp(suffix=".db")
    os.close(fd)
    d = Database(path)
    yield d
    d.close()
    os.remove(path)


def _stroke(sid: str, x0: int) -> Stroke:
    pts = [Point(x0 + i, 100 + i, 200, 10) for i in range(5)]
    return Stroke(id=sid, tool="pen", color="#2F6BFFFF",
                  base_width_mm=0.5, points=pts, created_at=1700000000000)


def test_schema_loaded(db):
    tables = {r["name"] for r in db.conn.execute(
        "SELECT name FROM sqlite_master WHERE type IN ('table','view')")}
    for t in ["notebook", "section", "page", "stroke_chunk", "page_meta",
              "tag", "page_tag", "page_index", "text_block",
              "derived_graphic", "op_log", "snapshot", "kv", "page_fts"]:
        assert t in tables, f"缺少表 {t}"
    assert db.settings.get("schema_version") == "1"


def test_notebook_crud_softdelete(db):
    nb = db.notebooks.create_notebook("数学笔记")
    assert nb["title"] == "数学笔记"
    assert nb["deleted_at"] is None

    # 重命名
    nb2 = db.notebooks.rename_notebook(nb["id"], "高数笔记")
    assert nb2["title"] == "高数笔记"

    # 软删除
    db.notebooks.delete_notebook(nb["id"])
    assert db.notebooks.list_notebooks() == []
    assert len(db.notebooks.list_notebooks(include_deleted=True)) == 1

    # 恢复
    db.notebooks.restore_notebook(nb["id"])
    assert len(db.notebooks.list_notebooks()) == 1


def test_page_and_section(db):
    nb = db.notebooks.create_notebook("笔记")
    sec = db.notebooks.create_section(nb["id"], "第一章")
    page = db.pages.create_page(nb["id"], section_id=sec["id"])

    assert page["section_id"] == sec["id"]
    assert page["width_mm"] == 210.0
    assert db.pages.get_page(page["id"])["template"] == "blank"

    # 软删除页
    db.pages.delete_page(page["id"])
    assert db.pages.list_pages(nb["id"]) == []


def test_stroke_roundtrip_etag_consistent(db):
    nb = db.notebooks.create_notebook("笔记")
    page = db.pages.create_page(nb["id"])

    strokes = [_stroke(f"s{i:03d}", i * 10) for i in range(40)]  # 40 笔 → 2 块
    # 纯计算基准
    ref_chunks = chunk_strokes(page["id"], strokes)
    assert len(ref_chunks) == 2  # 32 + 8
    ref_etags = [c.etag for c in ref_chunks]

    # 落库
    n = db.pages.save_strokes(page["id"], strokes)
    assert n == 2

    # 落库 etag 与纯计算一致
    assert db.pages.chunk_etags(page["id"]) == ref_etags

    # 读回
    loaded = db.pages.load_strokes(page["id"])
    assert len(loaded) == 40
    assert [s.id for s in loaded] == [s.id for s in strokes]

    # 逐条内容一致（坐标、颜色、宽度）
    for a, b in zip(loaded, strokes):
        assert a.tool == b.tool
        assert a.color == b.color
        assert a.base_width_mm == b.base_width_mm
        assert a.points == b.points


def test_compress_roundtrip(db):
    data = b"x" * 1000
    c = compress.compress(data)
    assert len(c) < len(data)  # 可压缩
    assert compress.decompress(c) == data
    assert compress.codec_name() == "zstd"


def test_search_index_and_fts(db):
    nb = db.notebooks.create_notebook("笔记")
    page = db.pages.create_page(nb["id"])
    db.search.index_page(page["id"], "今天学了泰勒展开", conf=0.92)

    # 中文 bigram 切分后，2 字子串可命中（issue IKYLC8 修复验收点）
    hits = db.search.search("泰勒")
    assert len(hits) >= 1
    assert hits[0]["page_id"] == page["id"]

    # 其余 2 字词也命中
    assert len(db.search.search("展开")) >= 1
    assert len(db.search.search("今天")) >= 1


def test_bigram_tokenize(db):
    from canvas_core.dal.bigram import bigram
    assert bigram("今天学了泰勒展开") == "今天 天学 学了 了泰 泰勒 勒展 展开"
    assert bigram("函数") == "函数"
    assert bigram("微积分公式") == "微积 积分 分公 公式"
    # 单字段保留
    assert bigram("好") == "好"
    # 中英混合：英文词保留（ASCII 累积），中文段独立 bigram
    assert bigram("学习AI算法") == "学习 AI 算法"


def test_history_and_snapshot(db):
    nb = db.notebooks.create_notebook("笔记")
    page = db.pages.create_page(nb["id"])
    op_id = db.history.append_op(page["id"], "add", b"\x01\x02")
    assert op_id > 0
    assert db.history.recent_ops(page["id"])[0]["type"] == "add"

    sid = db.history.add_snapshot("page", page["id"], "snap-1", 128)
    snaps = db.history.list_snapshots("page", page["id"])
    assert snaps[0]["file_key"] == "snap-1"


def test_settings_kv(db):
    db.settings.set("theme", "dark")
    assert db.settings.get("theme") == "dark"
    assert db.settings.get("missing", "default") == "default"


def test_delete_strokes_incremental(db):
    """增量删除指定笔迹：过滤 → 重写块 → 重算 etag → 写 op_log。"""
    nb = db.notebooks.create_notebook("笔记")
    page = db.pages.create_page(nb["id"])

    strokes = [_stroke(f"s{i:03d}", i * 10) for i in range(40)]  # 40 笔 → 2 块
    db.pages.save_strokes(page["id"], strokes)
    assert db.pages.chunk_etags(page["id"]) == \
        [c.etag for c in chunk_strokes(page["id"], strokes)]

    # 删除其中 5 笔（跨两个块）
    to_delete = ["s002", "s010", "s020", "s030", "s039"]
    affected = db.pages.delete_strokes(page["id"], to_delete)
    assert len(affected) >= 1

    # 读回后不再包含被删笔迹，且数量 = 40 - 5
    loaded = db.pages.load_strokes(page["id"])
    ids = {s.id for s in loaded}
    assert len(loaded) == 35
    assert ids.isdisjoint(to_delete)
    for sid in ["s000", "s001", "s038"]:
        assert sid in ids

    # 重写后 etag 与纯计算一致（剩余 35 笔重新分块）
    remaining = [s for s in strokes if s.id not in set(to_delete)]
    assert db.pages.chunk_etags(page["id"]) == \
        [c.etag for c in chunk_strokes(page["id"], remaining)]

    # op_log 记录了 erase
    ops = db.history.recent_ops(page["id"])
    assert any(o["type"] == "erase" for o in ops)


def test_delete_strokes_all(db):
    """删除全部笔迹后，块清空，读回为空列表。"""
    nb = db.notebooks.create_notebook("笔记")
    page = db.pages.create_page(nb["id"])
    strokes = [_stroke(f"s{i:03d}", i * 10) for i in range(10)]
    db.pages.save_strokes(page["id"], strokes)

    db.pages.delete_strokes(page["id"], [s.id for s in strokes])
    assert db.pages.load_strokes(page["id"]) == []
    assert db.pages.chunk_etags(page["id"]) == []


def test_purge_deleted(db):
    """purge_deleted 物理清理超过 30 天的墓碑，且级联删除子表。"""
    nb = db.notebooks.create_notebook("笔记")
    page = db.pages.create_page(nb["id"])
    db.pages.save_strokes(page["id"], [_stroke("s001", 0)])
    db.pages.save_strokes(page["id"], [_stroke("s002", 10)])

    # 软删除，并伪造 deleted_at 为 31 天前
    db.pages.delete_page(page["id"])
    db.notebooks.delete_notebook(nb["id"])
    old = int(time.time() * 1000) - 31 * 24 * 60 * 60 * 1000
    db.conn.execute("UPDATE page SET deleted_at = ? WHERE id = ?",
                    (old, page["id"]))
    db.conn.execute("UPDATE notebook SET deleted_at = ? WHERE id = ?",
                    (old, nb["id"]))
    db.conn.commit()

    # 清理
    n = db.purge_deleted()
    assert n >= 2  # notebook + page（page 级联删 stroke_chunk/page_meta）

    # 墓碑行已物理消失
    assert db.pages.list_pages(nb["id"], include_deleted=True) == []
    assert db.notebooks.list_notebooks(include_deleted=True) == []
    # 子表级联删除
    assert db.conn.execute(
        "SELECT COUNT(*) FROM stroke_chunk WHERE page_id = ?",
        (page["id"],)).fetchone()[0] == 0


def test_purge_deleted_keeps_recent(db):
    """未超过 30 天的墓碑不被清理。"""
    nb = db.notebooks.create_notebook("笔记")
    db.notebooks.delete_notebook(nb["id"])  # deleted_at = 现在，未满 30 天

    n = db.purge_deleted()
    assert n == 0
    assert len(db.notebooks.list_notebooks(include_deleted=True)) == 1
