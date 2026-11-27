-- 砚 Inkpad · SQLite 本地存储 schema（M2-1）
-- 对应《后端业务处理设计文档》第三节「表结构」。
--
-- 说明：本文件是数据层表结构的单一权威来源，三端（iOS GRDB.swift /
-- Android Room / Python 参考实现）据此建表。字段类型与约束以下方为准，
-- 对外字段一律以《前后端接口契约》第三节 DTO 为准，DTO 与表的映射在
-- 数据层完成，表现层不感知表名与 BLOB。
--
-- 技术要点（后端 3.1）：
--   - WAL 模式，synchronous=NORMAL，foreign_keys=ON
--   - 主键 ULID（26 位，可排序，含时间前缀）
--   - 软删除写 deleted_at，30 天后物理清理
--   - sort_index 留间隔（1000/2000/3000），插入取中值避免全表重排
--   - 笔迹按 32 笔/块存 stroke_chunk，data = zstd(protobuf RepeatedStroke)
--   - etag = sha256(data)，用于备份比对与去重

PRAGMA journal_mode = WAL;
PRAGMA synchronous = NORMAL;
PRAGMA foreign_keys = ON;

-- 笔记本
CREATE TABLE notebook (
  id           TEXT PRIMARY KEY,        -- ULID
  title        TEXT NOT NULL DEFAULT '未命名笔记本',
  cover_color  TEXT,
  sort_index   INTEGER NOT NULL DEFAULT 0,
  created_at   INTEGER NOT NULL,
  updated_at   INTEGER NOT NULL,
  deleted_at   INTEGER                  -- 墓碑，非空即已删
);

-- 分区（三级结构中间层）
CREATE TABLE section (
  id           TEXT PRIMARY KEY,
  notebook_id  TEXT NOT NULL REFERENCES notebook(id) ON DELETE CASCADE,
  title        TEXT NOT NULL,
  sort_index   INTEGER NOT NULL DEFAULT 0,
  deleted_at   INTEGER
);

-- 页面
CREATE TABLE page (
  id           TEXT PRIMARY KEY,
  notebook_id  TEXT NOT NULL REFERENCES notebook(id) ON DELETE CASCADE,
  section_id   TEXT REFERENCES section(id) ON DELETE SET NULL,
  sort_index   INTEGER NOT NULL DEFAULT 0,
  width_mm     REAL NOT NULL,
  height_mm    REAL NOT NULL,
  template     TEXT,                    -- lined | grid | dots | svg:<name>
  background   TEXT,                    -- 背景资源 key（PDF 页渲染图 / 图片）
  bg_kind      TEXT,                    -- none | pdf | image
  updated_at   INTEGER NOT NULL,
  deleted_at   INTEGER
);

CREATE INDEX idx_page_notebook ON page(notebook_id, sort_index);

-- 笔迹分块：32 笔/块，避免一行一笔造成写入放大
CREATE TABLE stroke_chunk (
  page_id      TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
  chunk_no     INTEGER NOT NULL,
  data         BLOB NOT NULL,           -- zstd(protobuf RepeatedStroke)
  etag         TEXT NOT NULL,           -- sha256(data)，用于备份比对
  version      INTEGER NOT NULL DEFAULT 1,
  PRIMARY KEY (page_id, chunk_no)
);

-- 页面元数据
CREATE TABLE page_meta (
  page_id      TEXT PRIMARY KEY REFERENCES page(id) ON DELETE CASCADE,
  title        TEXT,
  star         INTEGER NOT NULL DEFAULT 0,
  ocr_state    INTEGER NOT NULL DEFAULT 0,  -- 0 待处理 1 处理中 2 完成 3 失败 4 跳过
  ocr_at       INTEGER,
  thumb_key    TEXT
);

-- 标签
CREATE TABLE tag (
  id    TEXT PRIMARY KEY,
  name  TEXT NOT NULL UNIQUE COLLATE NOCASE
);

CREATE TABLE page_tag (
  page_id TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
  tag_id  TEXT NOT NULL REFERENCES tag(id) ON DELETE CASCADE,
  PRIMARY KEY (page_id, tag_id)
);

-- 识别索引
CREATE TABLE page_index (
  page_id   TEXT PRIMARY KEY REFERENCES page(id) ON DELETE CASCADE,
  text      TEXT NOT NULL,
  boxes     BLOB,                        -- protobuf：每行归一化矩形
  conf      REAL NOT NULL DEFAULT 0      -- 平均置信度
);

-- 文本块：插入文本、转字体结果
CREATE TABLE text_block (
  id         TEXT PRIMARY KEY,           -- ULID
  page_id    TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
  content    TEXT NOT NULL,
  x          REAL NOT NULL,
  y          REAL NOT NULL,
  width      REAL,
  font_style TEXT,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_text_block_page ON text_block(page_id, created_at);

-- 生成物：数学函数图 / 规整图形
CREATE TABLE derived_graphic (
  id         TEXT PRIMARY KEY,           -- ULID
  page_id    TEXT NOT NULL REFERENCES page(id) ON DELETE CASCADE,
  source_id  TEXT NOT NULL,
  kind       TEXT NOT NULL,              -- function_graph | shape
  spec       TEXT NOT NULL,
  rect       BLOB,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_derived_page ON derived_graphic(page_id);

-- FTS5 全文索引（识别文本）
CREATE VIRTUAL TABLE page_fts USING fts5(
  text,
  content='page_index',
  content_rowid='rowid',
  tokenize='unicode61'
);

-- 操作日志（撤销/重做持久化栈）
CREATE TABLE op_log (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  page_id    TEXT NOT NULL,
  type       TEXT NOT NULL,             -- add | erase | lasso_transform | delete_page | add_text | add_graphic ...
  payload    BLOB NOT NULL,             -- protobuf：before / after 差量
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_op_page ON op_log(page_id, id DESC);

-- 快照
CREATE TABLE snapshot (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  scope      TEXT NOT NULL,             -- library | notebook | page
  target_id  TEXT,
  file_key   TEXT NOT NULL,
  size       INTEGER NOT NULL,
  created_at INTEGER NOT NULL
);

-- 键值存储（schema_version 等）
CREATE TABLE kv (
  k TEXT PRIMARY KEY,
  v TEXT
);

-- schema 版本
INSERT INTO kv (k, v) VALUES ('schema_version', '1');
