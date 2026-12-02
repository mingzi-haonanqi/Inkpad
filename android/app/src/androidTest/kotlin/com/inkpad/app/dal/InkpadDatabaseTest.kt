// 砚 Inkpad · Room 落库单测（对齐 Python test_dal.py）
//
// 用 Room.inMemoryDatabaseBuilder 验证：建表、软删除、笔迹压缩往返 + etag 一致、
// 分块 32 笔/块、搜索索引。

package com.inkpad.app.dal

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.inkpad.canvas.CanvasPoint
import com.inkpad.canvas.InkStroke
import com.inkpad.canvas.StrokeStorage
import com.inkpad.contract.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InkpadDatabaseTest {

    private lateinit var db: InkpadDatabase

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            InkpadDatabase::class.java,
        )
            .addCallback(InkpadDatabase.FTS_CALLBACK)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() = db.close()

    private fun stroke(sid: String, x0: Int): InkStroke {
        val pts = (0 until 5).map { CanvasPoint(x0 + it, 100 + it, 200, 10) }
        return InkStroke(sid, "pen", "#2F6BFFFF", 0.5, pts, 1700000000000L)
    }

    private fun dto(sid: String, x0: Int): StrokeDTO {
        val ink = stroke(sid, x0)
        val bbox = RectI(x0, 100, 5, 5)
        return StrokeDTO(
            id = sid, tool = StrokeTool.PEN, color = "#2F6BFFFF", baseWidthMm = 0.5,
            bbox = bbox, points = PointBuffer(StrokeStorage.packPointBuffer(ink.points)),
            createdAt = 1700000000000L,
        )
    }

    @Test
    fun notebookCrudSoftDelete() = runBlocking {
        val repo = RoomNotebookRepository(db)
        val nb = repo.createNotebook("数学笔记")
        assertEquals("数学笔记", nb.title)

        val renamed = repo.renameNotebook(nb.id, "高数笔记")
        assertEquals("高数笔记", renamed.title)

        repo.deleteNotebook(nb.id)
        assertTrue(repo.listNotebooks().isEmpty())

        repo.restoreNotebook(nb.id)
        assertEquals(1, repo.listNotebooks().size)
    }

    @Test
    fun strokeRoundtripEtagConsistent() = runBlocking {
        val repo = RoomPageRepository(db)
        // 预置 notebook + page（走契约 createPage）
        val nbRepo = RoomNotebookRepository(db)
        val nb = nbRepo.createNotebook("笔记")
        val pageMeta = repo.createPage(nb.id, PageLayoutDTO(
            widthMm = 210.0, heightMm = 297.0, template = PaperTemplate.BLANK,
            background = BackgroundDTO(kind = "none"),
        ))

        val strokes = (0 until 40).map { dto("s%03d".format(it), it * 10) }
        // 纯计算基准：40 笔 → 2 块（32 + 8）
        val refChunks = StrokeStorage.chunkStrokes(
            pageMeta.id, strokes.map { it.toInkStrokeForTest() }
        )
        assertEquals(2, refChunks.size)

        val result = repo.saveStrokes(pageMeta.id, strokes, 0)
        assertEquals(listOf(0, 1), result.affectedChunks)

        // 读回：loadStrokes 内部走 loadAllStrokes，逐块 etag 校验（sha256 不符即抛 Corrupted），
        // 能完整读回 40 笔即证明落库 etag 与压缩前数据一致、未被篡改。
        val loaded = repo.loadStrokes(pageMeta.id, 0)
        assertEquals(40, loaded.size)
        assertEquals(strokes.map { it.id }, loaded.map { it.id })
    }

    @Test
    fun compressRoundtrip() {
        val data = ByteArray(1000) { 'x'.code.toByte() }
        val c = ChunkCompress.compress(data)
        assertTrue(c.size < data.size)
        assertArrayEquals(data, ChunkCompress.decompress(c))
    }

    @Test
    fun searchIndex() = runBlocking {
        val nbRepo = RoomNotebookRepository(db)
        val nb = nbRepo.createNotebook("笔记")
        val repo = RoomSearchRepository(db)
        val pageRepo = RoomPageRepository(db)
        val pageMeta = pageRepo.createPage(nb.id, PageLayoutDTO(
            widthMm = 210.0, heightMm = 297.0, template = PaperTemplate.BLANK,
            background = BackgroundDTO(kind = "none"),
        ))
        repo.indexPage(pageMeta.id, "今天学了泰勒展开", conf = 0.92)

        // 中文 bigram 切分后，2 字子串可命中（issue IKYLC8 修复验收点）
        val hits = repo.search("泰勒", "library", emptyMap())
        assertTrue(hits.items.isNotEmpty())
        assertEquals(pageMeta.id, hits.items[0].pageId)
    }

    @Test
    fun ulidMonotonic() {
        val a = Ulid.new(1000L)
        val b = Ulid.new(2000L)
        assertEquals(26, a.length)
        assertTrue(a < b)  // 时间前缀保证字典序
    }
}

// 测试辅助：把 StrokeDTO 转回 InkStroke（避免依赖私有映射）
private fun StrokeDTO.toInkStrokeForTest(): InkStroke = InkStroke(
    id = id, tool = tool.name.lowercase(), color = color, baseWidthMm = baseWidthMm,
    points = StrokeStorage.unpackPointBuffer(points.bytes), createdAt = createdAt,
)
