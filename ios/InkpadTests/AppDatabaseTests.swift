// 砚 Inkpad · GRDB 落库测试（对齐 Python test_dal.py / Kotlin InkpadDatabaseTest）
//
// 本机无 Xcode，编译验证需 macOS。测试语义与 Python 基准一一对应。

import XCTest
import GRDB
@testable import Inkpad

final class AppDatabaseTests: XCTestCase {

    private var db: AppDatabase!

    override func setUp() {
        super.setUp()
        db = try! AppDatabase(inMemory: true)
    }

    override func tearDown() {
        db = nil
        super.tearDown()
    }

    func testSchemaLoaded() throws {
        let tables = try db.reader.read { db in
            try Row.fetchAll(db, sql: "SELECT name FROM sqlite_master WHERE type IN ('table','view')")
                .map { $0["name"] as String }
        }
        for t in ["notebook", "section", "page", "stroke_chunk", "page_meta",
                  "tag", "page_tag", "page_index", "text_block",
                  "derived_graphic", "op_log", "snapshot", "kv", "page_fts"] {
            XCTAssertTrue(tables.contains(t), "缺少表 \(t)")
        }
    }

    func testNotebookCrudSoftDelete() async throws {
        let repo = GrdbNotebookRepository(db: db)
        let nb = try await repo.createNotebook(title: "数学笔记")
        XCTAssertEqual(nb.title, "数学笔记")

        let renamed = try await repo.renameNotebook(id: nb.id, title: "高数笔记")
        XCTAssertEqual(renamed.title, "高数笔记")

        try await repo.deleteNotebook(id: nb.id)
        let listed = try await repo.listNotebooks()
        XCTAssertTrue(listed.isEmpty)

        _ = try await repo.restoreNotebook(id: nb.id)
        XCTAssertEqual(try await repo.listNotebooks().count, 1)
    }

    func testStrokeRoundtripEtagConsistent() async throws {
        let pageId = "p1"
        let nbId = "nb1"
        // 预置 notebook + page
        try db.write { db in
            try db.execute(sql: "INSERT INTO notebook (id, title, sort_index, created_at, updated_at) VALUES (?, '笔记', 0, 0, 0)", arguments: [nbId])
            try db.execute(sql: "INSERT INTO page (id, notebook_id, sort_index, width_mm, height_mm, updated_at) VALUES (?, ?, 0, 210, 297, 0)", arguments: [pageId, nbId])
        }

        let strokes = (0..<40).map { i in
            StrokeDTO(
                id: String(format: "s%03d", i), tool: .pen, color: "#2F6BFFFF",
                baseWidthMm: 0.5,
                bbox: RectI(x: i * 10, y: 100, w: 5, h: 5),
                points: PointBuffer(bytes: StrokeStorage.packPointBuffer(
                    (0..<5).map { CanvasPoint(x: Int32(i * 10 + $0), y: Int32(100 + $0), pressure: 200, dtMs: 10) }
                )),
                createdAt: 1700000000000
            )
        }
        // 纯计算基准：40 笔 → 2 块
        let refChunks = StrokeStorage.chunkStrokes(pageId: pageId, strokes: strokes.map { $0.toInkStroke() })
        XCTAssertEqual(refChunks.count, 2)
        let refEtags = refChunks.map { $0.etag }

        let repo = GrdbPageRepository(db: db)
        let result = try await repo.saveStrokes(pageId: pageId, strokes: strokes, expectedRevision: 0)
        XCTAssertEqual(result.affectedChunks, [0, 1])

        // 落库 etag 与纯计算一致
        let dbEtags = try db.reader.read { db in
            try String.fetchAll(db, sql: "SELECT etag FROM stroke_chunk WHERE page_id = ? ORDER BY chunk_no", arguments: [pageId])
        }
        XCTAssertEqual(dbEtags, refEtags)

        // 读回
        let loaded = try await repo.loadStrokes(pageId: pageId, chunkIndex: 0)
        XCTAssertEqual(loaded.count, 40)
        XCTAssertEqual(loaded.map { $0.id }, strokes.map { $0.id })
    }

    func testCompressRoundtrip() {
        let data = Data(repeating: 0x78, count: 1000)
        let c = ChunkCompress.compress(data)
        XCTAssertLessThan(c.count, data.count)
        XCTAssertEqual(ChunkCompress.decompress(c), data)
    }

    func testUlidMonotonic() {
        let a = Ulid.new(timestampMs: 1000)
        let b = Ulid.new(timestampMs: 2000)
        XCTAssertEqual(a.count, 26)
        XCTAssertLessThan(a, b)
    }

    func testSearchIndexChineseSubstring() async throws {
        let pageId = "p1"
        let nbId = "nb1"
        try db.write { db in
            try db.execute(sql: "INSERT INTO notebook (id, title, sort_index, created_at, updated_at) VALUES (?, '笔记', 0, 0, 0)", arguments: [nbId])
            try db.execute(sql: "INSERT INTO page (id, notebook_id, sort_index, width_mm, height_mm, updated_at) VALUES (?, ?, 0, 210, 297, 0)", arguments: [pageId, nbId])
        }
        let repo = GrdbSearchRepository(db: db)
        try await repo.indexPage(pageId: pageId, text: "今天学了泰勒展开", conf: 0.92)

        // 中文 bigram 切分后，2 字子串可命中（issue IKYLC8 修复验收点）
        let hits = try await repo.search(query: "泰勒", scope: "library", filters: [:])
        XCTAssertFalse(hits.items.isEmpty)
        XCTAssertEqual(hits.items.first?.pageId, pageId)
    }

    func testBigramTokenize() {
        XCTAssertEqual(Bigram.tokenize("今天学了泰勒展开"), "今天 天学 学了 了泰 泰勒 勒展 展开")
        XCTAssertEqual(Bigram.tokenize("函数"), "函数")
        XCTAssertEqual(Bigram.tokenize("微积分公式"), "微积 积分 分公 公式")
        XCTAssertEqual(Bigram.tokenize("好"), "好")
        XCTAssertEqual(Bigram.tokenize("学习AI算法"), "学习 AI 算法")
    }

    func testDeleteStrokesIncremental() async throws {
        let pageId = "p1", nbId = "nb1"
        try db.write { db in
            try db.execute(sql: "INSERT INTO notebook (id, title, sort_index, created_at, updated_at) VALUES (?, '笔记', 0, 0, 0)", arguments: [nbId])
            try db.execute(sql: "INSERT INTO page (id, notebook_id, sort_index, width_mm, height_mm, updated_at) VALUES (?, ?, 0, 210, 297, 0)", arguments: [pageId, nbId])
        }
        let strokes = (0..<40).map { i in
            StrokeDTO(
                id: String(format: "s%03d", i), tool: .pen, color: "#2F6BFFFF",
                baseWidthMm: 0.5,
                bbox: RectI(x: i * 10, y: 100, w: 5, h: 5),
                points: PointBuffer(bytes: StrokeStorage.packPointBuffer(
                    (0..<5).map { CanvasPoint(x: Int32(i * 10 + $0), y: Int32(100 + $0), pressure: 200, dtMs: 10) }
                )),
                createdAt: 1700000000000
            )
        }
        let repo = GrdbPageRepository(db: db)
        _ = try await repo.saveStrokes(pageId: pageId, strokes: strokes, expectedRevision: 0)

        let toDelete = ["s002", "s010", "s020", "s030", "s039"]
        _ = try await repo.deleteStrokes(pageId: pageId, strokeIds: toDelete, expectedRevision: 1)

        let loaded = try await repo.loadStrokes(pageId: pageId, chunkIndex: 0)
        XCTAssertEqual(loaded.count, 35)
        let ids = Set(loaded.map { $0.id })
        XCTAssertTrue(ids.isDisjoint(with: Set(toDelete)))
        for sid in ["s000", "s001", "s038"] { XCTAssertTrue(ids.contains(sid)) }

        // op_log 记录 erase
        let hasErase = try db.reader.read { db in
            try OpLogRecord.filter(Column("page_id") == pageId)
                .filter(Column("type") == "erase").fetchCount(db) > 0
        }
        XCTAssertTrue(hasErase)
    }

    func testPurgeDeleted() async throws {
        let nbId = "nb1", pageId = "p1"
        try db.write { db in
            try db.execute(sql: "INSERT INTO notebook (id, title, sort_index, created_at, updated_at) VALUES (?, '笔记', 0, 0, 0)", arguments: [nbId])
            try db.execute(sql: "INSERT INTO page (id, notebook_id, sort_index, width_mm, height_mm, updated_at) VALUES (?, ?, 0, 210, 297, 0)", arguments: [pageId, nbId])
            // 伪造 31 天前墓碑
            let old = nowMsForTest() - 31 * 24 * 60 * 60 * 1000
            try db.execute(sql: "UPDATE page SET deleted_at = ? WHERE id = ?", arguments: [old, pageId])
            try db.execute(sql: "UPDATE notebook SET deleted_at = ? WHERE id = ?", arguments: [old, nbId])
        }

        let svc = GrdbStorageService(db: db)
        let n = try await svc.purgeDeleted()
        XCTAssertGreaterThanOrEqual(n, 2)

        let remain = try db.reader.read { db in
            try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM notebook") ?? 0
        }
        XCTAssertEqual(remain, 0)
    }

    private func nowMsForTest() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}
