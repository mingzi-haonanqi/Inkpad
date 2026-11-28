// 砚 Inkpad · GRDB 仓储实现（实现契约协议）
//
// 复用 CanvasCore 的 StrokeStorage 纯计算（分块/编码/etag），本层只做：
//   压缩 → 落库 → 解压 → 校验。
// 与 Python canvas_core/dal/repositories.py 语义一一对应。
// 本机无 Xcode，编译验证需 macOS。

import Foundation
import GRDB

// MARK: - 时间工具

private func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

// MARK: - NotebookRepository

public final class GrdbNotebookRepository: NotebookRepository {
    private let db: AppDatabase

    public init(db: AppDatabase) { self.db = db }

    public func observeNotebooks() -> [NotebookDTO] { [] }

    public func listNotebooks() async throws -> [NotebookDTO] {
        try db.reader.read { db in
            try NotebookRecord
                .filter(Column("deleted_at") == nil)
                .order(Column("sort_index"))
                .fetchAll(db)
                .map { $0.toDto() }
        }
    }

    public func createNotebook(title: String) async throws -> NotebookDTO {
        try db.write { db in
            let sort = (try Int64.fetchOne(db, sql: "SELECT COALESCE(MAX(sort_index),0) FROM notebook") ?? 0) + 1000
            let nb = NotebookRecord(
                id: Ulid.new(), title: title.isEmpty ? "未命名笔记本" : title,
                coverColor: nil, sortIndex: sort, createdAt: nowMs(), updatedAt: nowMs(), deletedAt: nil
            )
            try nb.insert(db)
            return nb.toDto()
        }
    }

    public func renameNotebook(id: String, title: String) async throws -> NotebookDTO {
        try db.write { db in
            try db.execute(
                sql: "UPDATE notebook SET title = ?, updated_at = ? WHERE id = ?",
                arguments: [title.isEmpty ? "未命名笔记本" : title, nowMs(), id]
            )
            guard let nb = try NotebookRecord.fetchOne(db, key: id) else {
                throw DomainError.notFound(entity: "notebook", id: id)
            }
            return nb.toDto()
        }
    }

    public func reorderNotebooks(orderedIds: [String]) async throws {
        try db.write { db in
            for (i, id) in orderedIds.enumerated() {
                try db.execute(sql: "UPDATE notebook SET sort_index = ? WHERE id = ?",
                               arguments: [(i + 1) * 1000, id])
            }
        }
    }

    public func deleteNotebook(id: String) async throws {
        try db.write { db in
            try db.execute(sql: "UPDATE notebook SET deleted_at = ? WHERE id = ?",
                           arguments: [nowMs(), id])
        }
    }

    public func restoreNotebook(id: String) async throws -> NotebookDTO {
        try db.write { db in
            try db.execute(sql: "UPDATE notebook SET deleted_at = NULL WHERE id = ?", arguments: [id])
            guard let nb = try NotebookRecord.fetchOne(db, key: id) else {
                throw DomainError.notFound(entity: "notebook", id: id)
            }
            return nb.toDto()
        }
    }

    public func listSections(notebookId: String) async throws -> [SectionDTO] {
        try db.reader.read { db in
            try SectionRecord
                .filter(Column("notebook_id") == notebookId)
                .filter(Column("deleted_at") == nil)
                .order(Column("sort_index"))
                .fetchAll(db)
                .map { SectionDTO(id: $0.id, notebookId: $0.notebookId, title: $0.title, sortIndex: Int($0.sortIndex)) }
        }
    }
}

// MARK: - PageRepository

public final class GrdbPageRepository: PageRepository {
    private let db: AppDatabase

    public init(db: AppDatabase) { self.db = db }

    public func listPages(notebookId: String, cursor: String?, limit: Int) async throws -> PageOf<PageMetaDTO> {
        try db.reader.read { db in
            let pages = try PageRecord
                .filter(Column("notebook_id") == notebookId)
                .filter(Column("deleted_at") == nil)
                .order(Column("sort_index"))
                .fetchAll(db)
                .map { $0.toMetaDto() }
            return PageOf(items: pages, nextCursor: nil)
        }
    }

    public func loadStrokes(pageId: String, chunkIndex: Int) async throws -> [StrokeDTO] {
        try db.reader.read { db in
            // 契约语义（前后端接口契约 2.5/4.2）：chunkIndex 是「传输块号」，
            // 每块 ≤ 512 笔，与存储块（32 笔/块）解耦。后端解码整页笔迹后按 512 切分，
            // 返回第 chunkIndex 块；越界返回空数组。
            if chunkIndex < 0 { return [] }
            let chunks = try StrokeChunkRecord
                .filter(Column("page_id") == pageId)
                .order(Column("chunk_no"))
                .fetchAll(db)
            var all: [StrokeDTO] = []
            for chunk in chunks {
                let raw = ChunkCompress.decompress(chunk.data)
                if StrokeStorage.sha256Hex(raw) != chunk.etag {
                    throw DomainError.corrupted(target: "stroke_chunk \(pageId)#\(chunk.chunkNo)")
                }
                all.append(contentsOf: StrokeStorage.decodeStrokes(raw).map { $0.toDto() })
            }
            let from = chunkIndex * StrokeStorage.strokesPerTransferChunk
            if from >= all.count { return [] }
            let to = min(from + StrokeStorage.strokesPerTransferChunk, all.count)
            return Array(all[from..<to])
        }
    }

    public func saveStrokes(pageId: String, strokes: [StrokeDTO], expectedRevision: Int) async throws -> SaveResult {
        try db.write { db in
            let ink = strokes.map { $0.toInkStroke() }
            let chunks = StrokeStorage.chunkStrokes(pageId: pageId, strokes: ink)
            for c in chunks {
                var rec = StrokeChunkRecord(
                    pageId: pageId, chunkNo: c.chunkNo,
                    data: ChunkCompress.compress(c.data), etag: c.etag, version: 1
                )
                try rec.insert(db)
            }
            try db.execute(sql: "UPDATE page SET updated_at = ? WHERE id = ?", arguments: [nowMs(), pageId])
            return SaveResult(revision: expectedRevision + 1, affectedChunks: chunks.map { $0.chunkNo })
        }
    }

    public func deleteStrokes(pageId: String, strokeIds: [String], expectedRevision: Int) async throws -> SaveResult {
        if strokeIds.isEmpty {
            return SaveResult(revision: expectedRevision + 1, affectedChunks: [])
        }
        try db.write { db in
            let toDelete = Set(strokeIds)
            // 读取全部块，解压解码出所有笔迹
            let chunks = try StrokeChunkRecord
                .filter(Column("page_id") == pageId)
                .order(Column("chunk_no"))
                .fetchAll(db)
            var all: [InkStroke] = []
            for c in chunks {
                let raw = ChunkCompress.decompress(c.data)
                all.append(contentsOf: StrokeStorage.decodeStrokes(raw))
            }
            let remaining = all.filter { !toDelete.contains($0.id) }
            // 记录 op_log（erase）
            var op = OpLogRecord(
                id: nil, pageId: pageId, type: "erase",
                payload: strokeIds.joined(separator: "\u{0}").data(using: .utf8) ?? Data(),
                createdAt: nowMs()
            )
            try op.insert(db)
            // 清空该页旧块，重写剩余（重算 etag）
            try db.execute(sql: "DELETE FROM stroke_chunk WHERE page_id = ?", arguments: [pageId])
            let rebuilt = StrokeStorage.chunkStrokes(pageId: pageId, strokes: remaining)
            for c in rebuilt {
                var rec = StrokeChunkRecord(
                    pageId: pageId, chunkNo: c.chunkNo,
                    data: ChunkCompress.compress(c.data), etag: c.etag, version: 1
                )
                try rec.insert(db)
            }
            try db.execute(sql: "UPDATE page SET updated_at = ? WHERE id = ?", arguments: [nowMs(), pageId])
            return SaveResult(revision: expectedRevision + 1, affectedChunks: rebuilt.map { $0.chunkNo })
        }
    }

    public func updatePageMeta(pageId: String, patch: PageMetaPatch) async throws -> PageMetaDTO {
        try db.write { db in
            if let title = patch.title {
                try db.execute(sql: "UPDATE page_meta SET title = ? WHERE page_id = ?", arguments: [title, pageId])
            }
            if let star = patch.star {
                try db.execute(sql: "UPDATE page_meta SET star = ? WHERE page_id = ?", arguments: [star ? 1 : 0, pageId])
            }
            guard let page = try PageRecord.fetchOne(db, key: pageId) else {
                throw DomainError.notFound(entity: "page", id: pageId)
            }
            return page.toMetaDto()
        }
    }

    public func backgroundUrl(pageId: String) async throws -> String? {
        try db.reader.read { db in
            try PageRecord.fetchOne(db, key: pageId)?.background
        }
    }

    public func loadPage(pageId: String) async throws -> PageContentDTO {
        try db.reader.read { db in
            guard let page = try PageRecord.fetchOne(db, key: pageId) else {
                throw DomainError.notFound(entity: "page", id: pageId)
            }
            let blocks = try TextBlockRecord
                .filter(Column("page_id") == pageId)
                .order(Column("created_at"))
                .fetchAll(db)
                .map { $0.toDto() }
            // chunkCount 为传输块数 = ceil(strokeCount / 512)（契约 3.1），
            // 必须用「笔迹数」而非「文本块数」计算。
            let chunks = try StrokeChunkRecord
                .filter(Column("page_id") == pageId)
                .fetchAll(db)
            var strokeCount = 0
            for c in chunks {
                strokeCount += StrokeStorage.decodeStrokes(ChunkCompress.decompress(c.data)).count
            }
            return PageContentDTO(
                meta: page.toMetaDto(),
                chunkCount: StrokeStorage.transferChunkCount(strokeCount: strokeCount),
                textBlocks: blocks
            )
        }
    }

    public func listTextBlocks(pageId: String) async throws -> [TextBlockDTO] {
        try db.reader.read { db in
            try TextBlockRecord
                .filter(Column("page_id") == pageId)
                .order(Column("created_at"))
                .fetchAll(db)
                .map { $0.toDto() }
        }
    }

    public func upsertTextBlock(pageId: String, block: TextBlockDTO) async throws -> TextBlockDTO {
        try db.write { db in
            var rec = TextBlockRecord(
                id: block.id.isEmpty ? Ulid.new() : block.id,
                pageId: pageId, content: block.text,
                x: Double(block.rect.x), y: Double(block.rect.y),
                width: Double(block.rect.w), fontStyle: nil, createdAt: nowMs()
            )
            try rec.insert(db)
            return rec.toDto()
        }
    }

    public func deleteTextBlock(pageId: String, blockId: String) async throws {
        try db.write { db in
            _ = try TextBlockRecord.deleteOne(db, key: blockId)
        }
    }
}

// MARK: - HistoryRepository

public final class GrdbHistoryRepository: HistoryRepository {
    private let db: AppDatabase

    public init(db: AppDatabase) { self.db = db }

    public func canUndo(pageId: String) async throws -> Bool {
        try db.reader.read { db in
            try OpLogRecord.filter(Column("page_id") == pageId).fetchCount(db) > 0
        }
    }

    public func undo(pageId: String) async throws -> HistoryResult { HistoryResult(affectedChunks: []) }
    public func redo(pageId: String) async throws -> HistoryResult { HistoryResult(affectedChunks: []) }

    public func listSnapshots(scope: String, targetId: String?) async throws -> [SnapshotDTO] {
        try db.reader.read { db in
            var req = SnapshotRecord.filter(Column("scope") == scope)
            if let t = targetId { req = req.filter(Column("target_id") == t) }
            return try req.order(Column("id").desc).fetchAll(db).map { $0.toDto() }
        }
    }

    public func restoreSnapshot(id: String) async throws -> RestoreReport { RestoreReport(restored: 0, warnings: []) }
}

// MARK: - SearchRepository

public final class GrdbSearchRepository: SearchRepository {
    private let db: AppDatabase

    public init(db: AppDatabase) { self.db = db }

    public func search(query: String, scope: String, filters: [String: String]) async throws -> PageOf<SearchHitDTO> {
        // 查询串 bigram 切分（issue IKYLC8），与写入 token 同构
        let q = Bigram.tokenize(query)
        guard !q.isEmpty else { return PageOf(items: [], nextCursor: nil) }
        try db.reader.read { db in
            let rows = try Row.fetchAll(db, sql: """
                SELECT pi.page_id AS pageId, pi.conf AS conf,
                       snippet(page_fts, 0, '<b>', '</b>', '...', 12) AS sn
                FROM page_fts JOIN page_index pi ON pi.rowid = page_fts.rowid
                WHERE page_fts MATCH ? ORDER BY bm25(page_fts) LIMIT 50
                """, arguments: [q])
            let hits = rows.map { row in
                SearchHitDTO(
                    pageId: row["pageId"], notebookId: "", notebookTitle: "", pageTitle: "",
                    kind: "recognized", snippet: row["sn"], score: row["conf"]
                )
            }
            return PageOf(items: hits, nextCursor: nil)
        }
    }

    public func emptyState() async throws -> EmptyStateDTO { EmptyStateDTO(recentPages: [], tags: []) }

    /// 索引页面识别文本（写入 page_index + 同步 FTS，中文 bigram 切分）。
    public func indexPage(pageId: String, text: String, conf: Double = 0.0) async throws {
        try db.write { db in
            var idx = PageIndexRecord(pageId: pageId, text: text, boxes: nil, conf: conf)
            try idx.insert(db)
            try db.execute(
                sql: "INSERT INTO page_fts (rowid, text) VALUES ((SELECT rowid FROM page_index WHERE page_id = ?), ?)",
                arguments: [pageId, Bigram.tokenize(text)]
            )
        }
    }
}

// MARK: - SettingsRepository

public final class GrdbSettingsRepository: SettingsRepository {
    private let db: AppDatabase

    public init(db: AppDatabase) { self.db = db }

    public func observeSettings() async throws -> SettingsDTO { try load() }

    public func updateSettings(_ patch: SettingsPatch) async throws -> SettingsDTO {
        let cur = try load()
        let next = SettingsDTO(
            theme: patch.theme ?? cur.theme,
            defaultTool: patch.defaultTool ?? cur.defaultTool,
            strokeWidthLevel: patch.strokeWidthLevel ?? cur.strokeWidthLevel,
            eraserRadiusLevel: patch.eraserRadiusLevel ?? cur.eraserRadiusLevel,
            palmRejectionEnabled: patch.palmRejectionEnabled ?? cur.palmRejectionEnabled,
            palmRejectionLevel: patch.palmRejectionLevel ?? cur.palmRejectionLevel,
            recognitionEnabled: patch.recognitionEnabled ?? cur.recognitionEnabled,
            toolbarSize: patch.toolbarSize ?? cur.toolbarSize,
            toolbarAutoHide: patch.toolbarAutoHide ?? cur.toolbarAutoHide,
            autoBackupTarget: patch.autoBackupTarget ?? cur.autoBackupTarget
        )
        try db.write { db in
            try db.execute(sql: "INSERT OR REPLACE INTO kv (k, v) VALUES ('settings', ?)", arguments: [next.toJson()])
        }
        return next
    }

    private func load() throws -> SettingsDTO {
        try db.reader.read { db in
            guard let raw = try String.fetchOne(db, sql: "SELECT v FROM kv WHERE k = 'settings'") else {
                return SettingsDTO.defaults()
            }
            return SettingsDTO.fromJson(raw)
        }
    }
}

// MARK: - StorageService

public final class GrdbStorageService: StorageService {
    private let db: AppDatabase

    public init(db: AppDatabase) { self.db = db }

    public func usage() async throws -> StorageUsageDTO {
        try db.reader.read { db in
            let strokes = try Int64.fetchOne(db, sql: "SELECT COALESCE(SUM(length(data)),0) FROM stroke_chunk") ?? 0
            return StorageUsageDTO(
                strokesBytes: strokes, backgroundBytes: 0, indexBytes: 0,
                snapshotBytes: 0, cacheBytes: 0, availableBytes: 0
            )
        }
    }

    public func purgeDeleted() async throws -> Int {
        try db.write { db in
            let cutoff = nowMs() - 30 * 24 * 60 * 60 * 1000
            // 顺序：page → section → notebook，依赖外键 CASCADE 级联删除子表
            var total = 0
            for table in ["page", "section", "notebook"] {
                total += try db.execute(
                    sql: "DELETE FROM \(table) WHERE deleted_at IS NOT NULL AND deleted_at < ?",
                    arguments: [cutoff]
                )
            }
            return total
        }
    }

    public func clearCache(scope: String) async throws -> Int { 0 }
}

// MARK: - BackupService / RecognizeService / GraphicService

/// GRDB 版 BackupService（M2-2 .inkpad 备份包，暂未排期，显式抛出 unsupported）。
public final class GrdbBackupService: BackupService {
    private let db: AppDatabase
    public init(db: AppDatabase) { self.db = db }

    public func createBackup(scope: BackupScope, destinationUrl: String) async throws -> BackupInfoDTO {
        throw DomainError.unsupported(feature: "backup")
    }
    public func inspectBackup(url: String) async throws -> BackupPreviewDTO {
        throw DomainError.unsupported(feature: "backup")
    }
    public func restoreBackup(url: String, policy: ConflictPolicy) async throws -> ImportReportDTO {
        throw DomainError.unsupported(feature: "backup")
    }
}

/// GRDB 版 RecognizeService（M3-2 手写识别，端侧模型未接入，显式抛出 unsupported）。
public final class GrdbRecognizeService: RecognizeService {
    private let db: AppDatabase
    public init(db: AppDatabase) { self.db = db }

    public func recognize(pageId: String, strokeIds: [String]) async throws -> [StrokeRecognitionDTO] {
        throw DomainError.unsupported(feature: "recognize")
    }
    public func decideConvert(recognitions: [StrokeRecognitionDTO]) async throws -> ConvertDecisionDTO {
        throw DomainError.unsupported(feature: "recognize")
    }
}

/// GRDB 版 GraphicService（M3-3/M3-4 生成物缓存，落库 derived_graphic）。
public final class GrdbGraphicService: GraphicService {
    private let db: AppDatabase
    public init(db: AppDatabase) { self.db = db }

    public func detectOnly(pageId: String, sourceId: String) async throws -> Bool { false }

    public func detectAndGenerate(pageId: String, sourceId: String, kind: GraphicKind) async throws {
        throw DomainError.unsupported(feature: "graphic-generate")
    }

    public func getGraphic(pageId: String, sourceId: String) async throws -> DerivedGraphicDTO? {
        try db.reader.read { db in
            try DerivedGraphicRecord
                .filter(Column("page_id") == pageId && Column("source_id") == sourceId)
                .fetchOne(db)?
                .toDto()
        }
    }

    public func removeGraphic(pageId: String, sourceId: String) async throws {
        try db.write { db in
            try db.execute(
                sql: "DELETE FROM derived_graphic WHERE page_id = ? AND source_id = ?",
                arguments: [pageId, sourceId]
            )
        }
    }
}

// MARK: - DTO <-> Record 映射

extension NotebookRecord {
    func toDto() -> NotebookDTO {
        NotebookDTO(id: id, title: title, coverColor: coverColor,
                    pageCount: 0, sortIndex: Int(sortIndex), updatedAt: updatedAt)
    }
}

extension PageRecord {
    func toMetaDto() -> PageMetaDTO {
        PageMetaDTO(id: id, notebookId: notebookId, title: "页面", revision: 0)
    }
}

extension TextBlockRecord {
    func toDto() -> TextBlockDTO {
        TextBlockDTO(id: id, rect: RectI(x: Int(x), y: Int(y), w: Int(width ?? 0), h: 0),
                     text: content, fontSizeMm: 0.0, color: "#000000FF")
    }
}

extension DerivedGraphicRecord {
    func toDto() -> DerivedGraphicDTO {
        DerivedGraphicDTO(
            id: id, pageId: pageId, sourceId: sourceId,
            kind: GraphicKind(rawValue: kind) ?? .functionGraph,
            spec: spec,
            rect: Self.decodeRect(rect),
            createdAt: createdAt
        )
    }

    static func decodeRect(_ data: Data?) -> RectI {
        guard let data, data.count >= 16 else { return RectI(x: 0, y: 0, w: 0, h: 0) }
        func get(_ i: Int) -> Int {
            Int(data[i]) << 24 | Int(data[i + 1]) << 16 | Int(data[i + 2]) << 8 | Int(data[i + 3])
        }
        return RectI(x: get(0), y: get(4), w: get(8), h: get(12))
    }
}

extension SnapshotRecord {
    func toDto() -> SnapshotDTO {
        SnapshotDTO(id: String(id ?? 0), scope: scope, targetId: targetId,
                    sizeBytes: size, createdAt: createdAt)
    }
}

extension StrokeDTO {
    func toInkStroke() -> InkStroke {
        InkStroke(
            id: id, tool: tool, color: color,
            baseWidthMm: baseWidthMm,
            points: StrokeStorage.unpackPointBuffer(points.bytes), createdAt: createdAt
        )
    }
}

extension InkStroke {
    func toDto() -> StrokeDTO {
        let xs = points.map { Int($0.x) }, ys = points.map { Int($0.y) }
        let bbox = points.isEmpty
            ? RectI(x: 0, y: 0, w: 0, h: 0)
            : RectI(x: xs.min()!, y: ys.min()!, w: xs.max()! - xs.min()!, h: ys.max()! - ys.min()!)
        return StrokeDTO(
            id: id, tool: tool, color: color, baseWidthMm: baseWidthMm,
            bbox: bbox, points: PointBuffer(bytes: StrokeStorage.packPointBuffer(points)),
            createdAt: createdAt
        )
    }
}

// MARK: - SettingsDTO 序列化（kv 存 JSON）

extension SettingsDTO {
    static func defaults() -> SettingsDTO {
        SettingsDTO(
            theme: SettingsDefaults.theme, defaultTool: SettingsDefaults.defaultTool,
            strokeWidthLevel: SettingsDefaults.strokeWidthLevel,
            eraserRadiusLevel: SettingsDefaults.eraserRadiusLevel,
            palmRejectionEnabled: SettingsDefaults.palmRejectionEnabled,
            palmRejectionLevel: SettingsDefaults.palmRejectionLevel,
            recognitionEnabled: SettingsDefaults.recognitionEnabled,
            toolbarSize: SettingsDefaults.toolbarSize,
            toolbarAutoHide: SettingsDefaults.toolbarAutoHide
        )
    }

    func toJson() -> String {
        let d = [
            "theme": theme, "defaultTool": defaultTool.rawValue,
            "strokeWidthLevel": "\(strokeWidthLevel)",
            "eraserRadiusLevel": "\(eraserRadiusLevel)",
            "palmRejectionEnabled": "\(palmRejectionEnabled)",
            "palmRejectionLevel": "\(palmRejectionLevel)",
            "recognitionEnabled": "\(recognitionEnabled)",
            "toolbarSize": toolbarSize, "toolbarAutoHide": "\(toolbarAutoHide)",
        ]
        if let data = try? JSONSerialization.data(withJSONObject: d),
           let s = String(data: data, encoding: .utf8) {
            return s
        }
        return "{}"
    }

    static func fromJson(_ raw: String) -> SettingsDTO {
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return defaults()
        }
        let d = SettingsDefaults.self
        func str(_ k: String) -> String? { obj[k] as? String }
        func bool(_ k: String, _ dv: Bool) -> Bool {
            if let b = obj[k] as? Bool { return b }
            if let s = obj[k] as? String { return s == "true" }
            return dv
        }
        func int(_ k: String, _ dv: Int) -> Int {
            if let n = obj[k] as? Int { return n }
            if let s = obj[k] as? String, let n = Int(s) { return n }
            return dv
        }
        return SettingsDTO(
            theme: str("theme") ?? d.theme,
            defaultTool: StrokeTool(rawValue: str("defaultTool") ?? d.defaultTool.rawValue) ?? d.defaultTool,
            strokeWidthLevel: int("strokeWidthLevel", d.strokeWidthLevel),
            eraserRadiusLevel: int("eraserRadiusLevel", d.eraserRadiusLevel),
            palmRejectionEnabled: bool("palmRejectionEnabled", d.palmRejectionEnabled),
            palmRejectionLevel: int("palmRejectionLevel", d.palmRejectionLevel),
            recognitionEnabled: bool("recognitionEnabled", d.recognitionEnabled),
            toolbarSize: str("toolbarSize") ?? d.toolbarSize,
            toolbarAutoHide: bool("toolbarAutoHide", d.toolbarAutoHide)
        )
    }
}
