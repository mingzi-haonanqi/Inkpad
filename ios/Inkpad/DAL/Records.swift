// 砚 Inkpad · GRDB 记录类型（映射 schema.sql 的 13 张表）
//
// 与 Python canvas_core/dal 对齐。主键 ULID（TEXT 26 位），时间 Int64 epoch 毫秒。
// 软删除：deletedAt 墓碑，30 天后物理清理。
// 依赖 GRDB.swift（见 Package.swift 声明），本机无 Xcode，编译验证需 macOS。

import Foundation
import GRDB

// MARK: - notebook

struct NotebookRecord: Codable, FetchableRecord, PersistableRecord {
    var id: String
    var title: String
    var coverColor: String?
    var sortIndex: Int64
    var createdAt: Int64
    var updatedAt: Int64
    var deletedAt: Int64?

    static let databaseTableName = "notebook"
}

// MARK: - section

struct SectionRecord: Codable, FetchableRecord, PersistableRecord {
    var id: String
    var notebookId: String
    var title: String
    var sortIndex: Int64
    var deletedAt: Int64?

    static let databaseTableName = "section"
}

// MARK: - page

struct PageRecord: Codable, FetchableRecord, PersistableRecord {
    var id: String
    var notebookId: String
    var sectionId: String?
    var sortIndex: Int64
    var widthMm: Double
    var heightMm: Double
    var template: String?
    var background: String?
    var bgKind: String?
    var updatedAt: Int64
    var deletedAt: Int64?

    static let databaseTableName = "page"
}

// MARK: - stroke_chunk

struct StrokeChunkRecord: Codable, FetchableRecord, PersistableRecord {
    var pageId: String
    var chunkNo: Int
    var data: Data
    var etag: String
    var version: Int

    static let databaseTableName = "stroke_chunk"
}

// MARK: - page_meta

struct PageMetaRecord: Codable, FetchableRecord, PersistableRecord {
    var pageId: String
    var title: String?
    var star: Int
    var ocrState: Int
    var ocrAt: Int64?
    var thumbKey: String?

    static let databaseTableName = "page_meta"
}

// MARK: - tag / page_tag

struct TagRecord: Codable, FetchableRecord, PersistableRecord {
    var id: String
    var name: String

    static let databaseTableName = "tag"
}

struct PageTagRecord: Codable, FetchableRecord, PersistableRecord {
    var pageId: String
    var tagId: String

    static let databaseTableName = "page_tag"
}

// MARK: - page_index

struct PageIndexRecord: Codable, FetchableRecord, PersistableRecord {
    var pageId: String
    var text: String
    var boxes: Data?
    var conf: Double

    static let databaseTableName = "page_index"
}

// MARK: - text_block

struct TextBlockRecord: Codable, FetchableRecord, PersistableRecord {
    var id: String
    var pageId: String
    var content: String
    var x: Double
    var y: Double
    var width: Double?
    var fontStyle: String?
    var createdAt: Int64

    static let databaseTableName = "text_block"
}

// MARK: - derived_graphic

struct DerivedGraphicRecord: Codable, FetchableRecord, PersistableRecord {
    var id: String
    var pageId: String
    var sourceId: String
    var kind: String
    var spec: String
    var rect: Data?
    var createdAt: Int64

    static let databaseTableName = "derived_graphic"
}

// MARK: - op_log

struct OpLogRecord: Codable, FetchableRecord, PersistableRecord {
    var id: Int64?
    var pageId: String
    var type: String
    var payload: Data
    var createdAt: Int64

    static let databaseTableName = "op_log"
}

// MARK: - snapshot

struct SnapshotRecord: Codable, FetchableRecord, PersistableRecord {
    var id: Int64?
    var scope: String
    var targetId: String?
    var fileKey: String
    var size: Int64
    var createdAt: Int64

    static let databaseTableName = "snapshot"
}

// MARK: - kv

struct KvRecord: Codable, FetchableRecord, PersistableRecord {
    var k: String
    var v: String?

    static let databaseTableName = "kv"
}
