// 砚 Inkpad · GRDB AppDatabase（建库 + 迁移）
//
// 用 DatabaseMigrator 建 13 表 + FTS5 虚拟表，version=1。
// PRAGMA WAL / foreign_keys=ON 在 configuration 里设置。
// FTS5 需原生 SQL（GRDB 不直接建模 FTS5 注解，走 rawSQL）。

import Foundation
import GRDB

/// 应用数据库门面。一个实例 = 一个 DatabaseQueue（串行访问）。
public final class AppDatabase {
    private let dbQueue: DatabaseQueue

    public init(path: String) throws {
        var config = Configuration()
        config.foreignKeysEnabled = true
        config.prepareDatabase { db in
            // WAL + synchronous=NORMAL（后端 3.1）
            try db.execute(sql: "PRAGMA journal_mode = WAL")
            try db.execute(sql: "PRAGMA synchronous = NORMAL")
        }
        self.dbQueue = try DatabaseQueue(path: path, configuration: config)

        var migrator = DatabaseMigrator()
        migrator.registerMigration("v1") { db in
            try Self.createSchema(db)
        }
        try migrator.migrate(dbQueue)
    }

    public init(inMemory: Bool = false) throws {
        var config = Configuration()
        config.foreignKeysEnabled = true
        self.dbQueue = try DatabaseQueue(configuration: config)
        try dbQueue.write { db in
            try Self.createSchema(db)
        }
    }

    /// 建 13 表 + FTS5 + schema_version（与 reference/schema.sql 一致）。
    private static func createSchema(_ db: Database) throws {
        try db.execute(sql: """
            CREATE TABLE notebook (
              id           TEXT PRIMARY KEY,
              title        TEXT NOT NULL DEFAULT '未命名笔记本',
              cover_color  TEXT,
              sort_index   INTEGER NOT NULL DEFAULT 0,
              created_at   INTEGER NOT NULL,
              updated_at   INTEGER NOT NULL,
              deleted_at   INTEGER
            );
            """)

        try db.execute(sql: """
            CREATE TABLE section (
              id           TEXT PRIMARY KEY,
              notebook_id  TEXT NOT NULL REFERENCES notebook(id) ON DELETE CASCADE,
              title        TEXT NOT NULL,
              sort_index   INTEGER NOT NULL DEFAULT 0,
              deleted_at   INTEGER
            );
            """)

        try db.execute(sql: """
            CREATE TABLE page (
              id           TEXT PRIMARY KEY,
              notebook_id  TEXT NOT NULL REFERENCES notebook(id) ON DELETE CASCADE,
              section_id   TEXT REFERENCES section(id) ON DELETE SET NULL,
              sort_index   INTEGER NOT NULL DEFAULT 0,
              width_mm     REAL NOT NULL,
              height_mm    REAL NOT NULL,
              template     TEXT,
              background   TEXT,
              bg_kind      TEXT,
              updated_at   INTEGER NOT NULL,
              deleted_at   INTEGER
            );
            """)
        try db.execute(sql: "CREATE INDEX idx_page_notebook ON page(notebook_id, sort_index);")

        try db.execute(sql: """
            CREATE TABLE stroke_chunk (
              page_id      TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
              chunk_no     INTEGER NOT NULL,
              data         BLOB NOT NULL,
              etag         TEXT NOT NULL,
              version      INTEGER NOT NULL DEFAULT 1,
              PRIMARY KEY (page_id, chunk_no)
            );
            """)

        try db.execute(sql: """
            CREATE TABLE page_meta (
              page_id      TEXT PRIMARY KEY REFERENCES page(id) ON DELETE CASCADE,
              title        TEXT,
              star         INTEGER NOT NULL DEFAULT 0,
              ocr_state    INTEGER NOT NULL DEFAULT 0,
              ocr_at       INTEGER,
              thumb_key    TEXT
            );
            """)

        try db.execute(sql: """
            CREATE TABLE tag (
              id    TEXT PRIMARY KEY,
              name  TEXT NOT NULL UNIQUE COLLATE NOCASE
            );
            """)

        try db.execute(sql: """
            CREATE TABLE page_tag (
              page_id TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
              tag_id  TEXT NOT NULL REFERENCES tag(id) ON DELETE CASCADE,
              PRIMARY KEY (page_id, tag_id)
            );
            """)

        try db.execute(sql: """
            CREATE TABLE page_index (
              page_id   TEXT PRIMARY KEY REFERENCES page(id) ON DELETE CASCADE,
              text      TEXT NOT NULL,
              boxes     BLOB,
              conf      REAL NOT NULL DEFAULT 0
            );
            """)

        try db.execute(sql: """
            CREATE TABLE text_block (
              id         TEXT PRIMARY KEY,
              page_id    TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
              content    TEXT NOT NULL,
              x          REAL NOT NULL,
              y          REAL NOT NULL,
              width      REAL,
              font_style TEXT,
              created_at INTEGER NOT NULL
            );
            """)
        try db.execute(sql: "CREATE INDEX idx_text_block_page ON text_block(page_id, created_at);")

        try db.execute(sql: """
            CREATE TABLE derived_graphic (
              id         TEXT PRIMARY KEY,
              page_id    TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
              source_id  TEXT NOT NULL,
              kind       TEXT NOT NULL,
              spec       TEXT NOT NULL,
              rect       BLOB,
              created_at INTEGER NOT NULL
            );
            """)
        try db.execute(sql: "CREATE INDEX idx_derived_page ON derived_graphic(page_id);")

        // FTS5（unicode61 分词；中文子串检索属 schema 待决策项，见方案文档）
        try db.execute(sql: """
            CREATE VIRTUAL TABLE page_fts USING fts5(
              text,
              content='page_index',
              content_rowid='rowid',
              tokenize='unicode61'
            );
            """)

        try db.execute(sql: """
            CREATE TABLE op_log (
              id         INTEGER PRIMARY KEY AUTOINCREMENT,
              page_id    TEXT NOT NULL,
              type       TEXT NOT NULL,
              payload    BLOB NOT NULL,
              created_at INTEGER NOT NULL
            );
            """)
        try db.execute(sql: "CREATE INDEX idx_op_page ON op_log(page_id, id DESC);")

        try db.execute(sql: """
            CREATE TABLE snapshot (
              id         INTEGER PRIMARY KEY AUTOINCREMENT,
              scope      TEXT NOT NULL,
              target_id  TEXT,
              file_key   TEXT NOT NULL,
              size       INTEGER NOT NULL,
              created_at INTEGER NOT NULL
            );
            """)

        try db.execute(sql: "CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT);")
        try db.execute(sql: "INSERT INTO kv (k, v) VALUES ('schema_version', '1');")
    }

    /// 供仓储使用的读句柄。
    var reader: DatabaseReader { dbQueue }

    /// 供仓储使用的写句柄。
    func write<T>(_ updates: (Database) throws -> T) throws -> T {
        try dbQueue.write(updates)
    }
}
