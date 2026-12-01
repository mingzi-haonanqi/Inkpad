// 砚 Inkpad · Room 实体（映射 schema.sql 的 13 张表）
//
// 与 Python 参考实现 canvas_core/dal 对齐。字段名/类型以 schema.sql 为准，
// 主键 ULID（TEXT，26 位），时间戳统一 epoch 毫秒 INTEGER。
// 软删除：deleted_at 墓碑，30 天后物理清理。

package com.inkpad.app.dal.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** notebook 表。 */
@Entity(tableName = "notebook")
data class NotebookEntity(
    @PrimaryKey val id: String,
    val title: String = "未命名笔记本",
    @ColumnInfo(name = "cover_color") val coverColor: String? = null,
    @ColumnInfo(name = "sort_index") val sortIndex: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

/** section 表。 */
@Entity(
    tableName = "section",
    foreignKeys = [
        ForeignKey(entity = NotebookEntity::class, parentColumns = ["id"],
            childColumns = ["notebook_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["notebook_id"])],
)
data class SectionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "notebook_id") val notebookId: String,
    val title: String,
    @ColumnInfo(name = "sort_index") val sortIndex: Long = 0,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

/** page 表。 */
@Entity(
    tableName = "page",
    foreignKeys = [
        ForeignKey(entity = NotebookEntity::class, parentColumns = ["id"],
            childColumns = ["notebook_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = SectionEntity::class, parentColumns = ["id"],
            childColumns = ["section_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index(value = ["notebook_id", "sort_index"]),
        Index(value = ["section_id"]),
    ],
)
data class PageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "notebook_id") val notebookId: String,
    @ColumnInfo(name = "section_id") val sectionId: String? = null,
    @ColumnInfo(name = "sort_index") val sortIndex: Long = 0,
    @ColumnInfo(name = "width_mm") val widthMm: Double,
    @ColumnInfo(name = "height_mm") val heightMm: Double,
    val template: String? = null,      // lined | grid | dots | svg:<name>
    val background: String? = null,
    @ColumnInfo(name = "bg_kind") val bgKind: String? = null,  // none | pdf | image
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0,
    @ColumnInfo(name = "revision") val revision: Int = 0,  // 页面级乐观锁版本，每次写 +1（契约 2.6）
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

/** stroke_chunk 表（笔迹分块，32 笔/块，data = zstd 压缩）。 */
@Entity(
    tableName = "stroke_chunk",
    primaryKeys = ["page_id", "chunk_no"],
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"],
            childColumns = ["page_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class StrokeChunkEntity(
    @ColumnInfo(name = "page_id") val pageId: String,
    @ColumnInfo(name = "chunk_no") val chunkNo: Int,
    val data: ByteArray,               // zstd(紧凑二进制)
    val etag: String,                  // sha256(压缩前 data)
    val version: Int = 1,
) {
    override fun equals(other: Any?): Boolean =
        other is StrokeChunkEntity && pageId == other.pageId && chunkNo == other.chunkNo &&
            data.contentEquals(other.data) && etag == other.etag && version == other.version
    override fun hashCode(): Int =
        31 * (31 * (31 * (31 * pageId.hashCode() + chunkNo) + data.contentHashCode()) +
            etag.hashCode()) + version
}

/** page_meta 表。 */
@Entity(
    tableName = "page_meta",
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"],
            childColumns = ["page_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PageMetaEntity(
    @PrimaryKey @ColumnInfo(name = "page_id") val pageId: String,
    val title: String? = null,
    val star: Int = 0,
    @ColumnInfo(name = "ocr_state") val ocrState: Int = 0,  // 0 待处理 1 处理中 2 完成 3 失败 4 跳过
    @ColumnInfo(name = "ocr_at") val ocrAt: Long? = null,
    @ColumnInfo(name = "thumb_key") val thumbKey: String? = null,
)

/** tag 表。 */
@Entity(tableName = "tag", indices = [Index(value = ["name"], unique = true)])
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
)

/** page_tag 表（多对多）。 */
@Entity(
    tableName = "page_tag",
    primaryKeys = ["page_id", "tag_id"],
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"],
            childColumns = ["page_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"],
            childColumns = ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
    // 复合主键 (page_id, tag_id) 只覆盖 page_id 前缀，tag_id 作为外键后缀需单独索引
    indices = [Index(value = ["tag_id"])],
)
data class PageTagEntity(
    @ColumnInfo(name = "page_id") val pageId: String,
    @ColumnInfo(name = "tag_id") val tagId: String,
)

/** page_index 表（识别索引）。 */
@Entity(
    tableName = "page_index",
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"],
            childColumns = ["page_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PageIndexEntity(
    @PrimaryKey @ColumnInfo(name = "page_id") val pageId: String,
    val text: String,
    val boxes: ByteArray? = null,      // protobuf 每行归一化矩形
    val conf: Double = 0.0,
) {
    override fun equals(other: Any?): Boolean =
        other is PageIndexEntity && pageId == other.pageId && text == other.text &&
            boxes.contentEquals(other.boxes) && conf == other.conf
    override fun hashCode(): Int =
        31 * (31 * (31 * pageId.hashCode() + text.hashCode()) + (boxes?.contentHashCode() ?: 0)) +
            conf.hashCode()
}

/** text_block 表。 */
@Entity(
    tableName = "text_block",
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"],
            childColumns = ["page_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["page_id", "created_at"])],
)
data class TextBlockEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "page_id") val pageId: String,
    val content: String,
    val x: Double,
    val y: Double,
    val width: Double? = null,
    @ColumnInfo(name = "font_style") val fontStyle: String? = null,
    @ColumnInfo(name = "font_size_mm") val fontSizeMm: Double? = null,
    val color: String? = null,           // #RRGGBBAA
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
)

/** derived_graphic 表。 */
@Entity(
    tableName = "derived_graphic",
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"],
            childColumns = ["page_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["page_id"])],
)
data class DerivedGraphicEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "page_id") val pageId: String,
    @ColumnInfo(name = "source_id") val sourceId: String,
    val kind: String,                  // function_graph | shape
    val spec: String,
    val rect: ByteArray? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
) {
    override fun equals(other: Any?): Boolean =
        other is DerivedGraphicEntity && id == other.id && pageId == other.pageId &&
            sourceId == other.sourceId && kind == other.kind && spec == other.spec &&
            rect.contentEquals(other.rect) && createdAt == other.createdAt
    override fun hashCode(): Int =
        31 * (31 * (31 * (31 * (31 * id.hashCode() + pageId.hashCode()) + sourceId.hashCode()) +
            kind.hashCode()) + spec.hashCode()) + (rect?.contentHashCode() ?: 0)
}

/** op_log 表（append-only 操作日志，undo/redo 持久游标基于 undone_at 墓碑列）。 */
@Entity(tableName = "op_log", indices = [Index(value = ["page_id"])])
data class OpLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "page_id") val pageId: String,
    val type: String,                  // add | erase | lasso_transform | ...
    val payload: ByteArray,            // 完整笔迹序列化差量（before/after 可重放）
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
    @ColumnInfo(name = "undone_at") val undoneAt: Long? = null,  // 非空 = 已撤销（墓碑游标）
) {
    override fun equals(other: Any?): Boolean =
        other is OpLogEntity && id == other.id && pageId == other.pageId && type == other.type &&
            payload.contentEquals(other.payload) && createdAt == other.createdAt &&
            undoneAt == other.undoneAt
    override fun hashCode(): Int =
        31 * (31 * (31 * (31 * (31 * id.hashCode() + pageId.hashCode()) + type.hashCode()) +
            payload.contentHashCode()) + createdAt.hashCode()) + (undoneAt?.hashCode() ?: 0)
}

/** snapshot 表。 */
@Entity(tableName = "snapshot")
data class SnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scope: String,                 // library | notebook | page
    @ColumnInfo(name = "target_id") val targetId: String? = null,
    @ColumnInfo(name = "file_key") val fileKey: String,
    val size: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
)

/** kv 表（schema_version 等）。 */
@Entity(tableName = "kv")
data class KvEntity(
    @PrimaryKey val k: String,
    val v: String? = null,
)
