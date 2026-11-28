// 砚 Inkpad · Room DAO（数据访问对象）
//
// 与 schema.sql 对齐。FTS5 虚拟表用原生 SQL 建，走 room 的 callback/rawQuery。

package com.inkpad.app.dal

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.SkipQueryVerification
import androidx.room.Update
import com.inkpad.app.dal.entity.*

/** notebook / section 访问。 */
@Dao
interface NotebookDao {
    @Query("SELECT * FROM notebook WHERE deleted_at IS NULL ORDER BY sort_index")
    suspend fun listNotebooks(): List<NotebookEntity>

    @Query("SELECT * FROM notebook WHERE deleted_at IS NOT NULL ORDER BY sort_index")
    suspend fun listDeletedNotebooks(): List<NotebookEntity>

    @Query("SELECT * FROM notebook WHERE id = :id")
    suspend fun getNotebook(id: String): NotebookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotebook(nb: NotebookEntity)

    @Query("UPDATE notebook SET title = :title, updated_at = :ts WHERE id = :id")
    suspend fun renameNotebook(id: String, title: String, ts: Long)

    @Query("UPDATE notebook SET sort_index = :si WHERE id = :id")
    suspend fun setNotebookSort(id: String, si: Long)

    @Query("UPDATE notebook SET deleted_at = :ts WHERE id = :id")
    suspend fun softDeleteNotebook(id: String, ts: Long)

    @Query("UPDATE notebook SET deleted_at = NULL WHERE id = :id")
    suspend fun restoreNotebook(id: String)

    // section
    @Query("SELECT * FROM section WHERE notebook_id = :nb AND deleted_at IS NULL ORDER BY sort_index")
    suspend fun listSections(nb: String): List<SectionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSection(sec: SectionEntity)

    @Query("UPDATE section SET deleted_at = :ts WHERE id = :id")
    suspend fun softDeleteSection(id: String, ts: Long)
}

/** page / page_meta / stroke_chunk / tag / text_block / derived_graphic 访问。 */
@Dao
interface PageDao {
    @Query("SELECT * FROM page WHERE notebook_id = :nb AND deleted_at IS NULL ORDER BY sort_index")
    suspend fun listPages(nb: String): List<PageEntity>

    @Query("SELECT * FROM page WHERE id = :id")
    suspend fun getPage(id: String): PageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPage(page: PageEntity)

    @Query("UPDATE page SET deleted_at = :ts WHERE id = :id")
    suspend fun softDeletePage(id: String, ts: Long)

    @Query("UPDATE page SET updated_at = :ts WHERE id = :id")
    suspend fun touchPage(id: String, ts: Long)

    // page_meta
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPageMeta(meta: PageMetaEntity)

    @Query("UPDATE page_meta SET title = :title WHERE page_id = :id")
    suspend fun setPageTitle(id: String, title: String)

    @Query("UPDATE page_meta SET star = :star WHERE page_id = :id")
    suspend fun setPageStar(id: String, star: Int)

    // stroke_chunk（32 笔/块，zstd 压缩）
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStrokeChunk(chunk: StrokeChunkEntity)

    @Query("SELECT * FROM stroke_chunk WHERE page_id = :id ORDER BY chunk_no")
    suspend fun loadChunks(id: String): List<StrokeChunkEntity>

    @Query("SELECT etag FROM stroke_chunk WHERE page_id = :id ORDER BY chunk_no")
    suspend fun chunkEtags(id: String): List<String>

    // tag
    @Query("SELECT * FROM tag WHERE name = :name COLLATE NOCASE")
    suspend fun findTag(name: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTag(tag: TagEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPageTag(pt: PageTagEntity)

    @Query("DELETE FROM page_tag WHERE page_id = :pageId AND tag_id = :tagId")
    suspend fun removePageTag(pageId: String, tagId: String)

    // text_block
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTextBlock(block: TextBlockEntity)

    @Query("SELECT * FROM text_block WHERE page_id = :id ORDER BY created_at")
    suspend fun listTextBlocks(id: String): List<TextBlockEntity>

    @Query("DELETE FROM text_block WHERE id = :blockId")
    suspend fun deleteTextBlock(blockId: String)

    // 增量删除辅助：物理删除该页全部块（deleteStrokes 重写前清空）
    @Query("DELETE FROM stroke_chunk WHERE page_id = :id")
    suspend fun clearChunks(id: String)
}

/** op_log / snapshot 访问（撤销/重做持久化栈）。 */
@Dao
interface HistoryDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun appendOp(op: OpLogEntity): Long

    @Query("SELECT * FROM op_log WHERE page_id = :id ORDER BY id DESC LIMIT :limit")
    suspend fun recentOps(id: String, limit: Int): List<OpLogEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun addSnapshot(snap: SnapshotEntity): Long

    @Query("SELECT * FROM snapshot WHERE scope = :scope AND (:target IS NULL OR target_id = :target) ORDER BY id DESC")
    suspend fun listSnapshots(scope: String, target: String?): List<SnapshotEntity>
}

/** page_index 访问（识别索引 + FTS）。 */
@Dao
interface SearchDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIndex(idx: PageIndexEntity)

    @Query("SELECT * FROM page_index WHERE page_id = :id")
    suspend fun getIndex(id: String): PageIndexEntity?

    // FTS5：外部内容表 page_index，rowid 对齐其隐式 rowid。
    // 中文 bigram 切分（issue IKYLC8），2 字子串可检索。
    // page_fts 是 onCreate 里用原生 SQL 建的 FTS5 虚拟表，Room 编译期无法
    // 从 @Database(entities) 感知它，故跳过静态 SQL 校验（运行时表确实存在）。
    @SkipQueryVerification
    @Query("INSERT INTO page_fts (rowid, text) VALUES ((SELECT rowid FROM page_index WHERE page_id = :id), :text)")
    suspend fun insertFts(id: String, text: String)

    @SkipQueryVerification
    @Query(
        "SELECT pi.page_id AS pageId, pi.conf AS conf, " +
        "snippet(page_fts, 0, '<b>', '</b>', '...', 12) AS snippet " +
        "FROM page_fts JOIN page_index pi ON pi.rowid = page_fts.rowid " +
        "WHERE page_fts MATCH :query ORDER BY bm25(page_fts) LIMIT :limit"
    )
    suspend fun search(query: String, limit: Int): List<SearchHit>

    data class SearchHit(val pageId: String, val conf: Double, val snippet: String?)
}

/** kv 访问（schema_version / 设置）。 */
@Dao
interface KvDao {
    @Query("SELECT v FROM kv WHERE k = :key")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun set(entry: KvEntity)

    @Query("DELETE FROM kv WHERE k = :key")
    suspend fun delete(key: String)
}

/** derived_graphic 访问（函数图 / 规整图形的生成物缓存，M3-3/M3-4）。 */
@Dao
interface GraphicDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGraphic(g: DerivedGraphicEntity)

    @Query("SELECT * FROM derived_graphic WHERE page_id = :pageId AND source_id = :sourceId")
    suspend fun getGraphic(pageId: String, sourceId: String): DerivedGraphicEntity?

    @Query("DELETE FROM derived_graphic WHERE page_id = :pageId AND source_id = :sourceId")
    suspend fun deleteGraphic(pageId: String, sourceId: String)
}

/** 存储服务（purgeDeleted / 占用统计）。 */
@Dao
interface StorageDao {
    // 物理清理超过 cutoff 的墓碑行。子表依赖外键 CASCADE 自动级联。
    @Query("DELETE FROM page WHERE deleted_at IS NOT NULL AND deleted_at < :cutoff")
    suspend fun purgeDeletedPages(cutoff: Long): Int

    @Query("DELETE FROM section WHERE deleted_at IS NOT NULL AND deleted_at < :cutoff")
    suspend fun purgeDeletedSections(cutoff: Long): Int

    @Query("DELETE FROM notebook WHERE deleted_at IS NOT NULL AND deleted_at < :cutoff")
    suspend fun purgeDeletedNotebooks(cutoff: Long): Int

    @Query("SELECT COALESCE(SUM(length(data)), 0) FROM stroke_chunk")
    suspend fun strokeBytes(): Long
}
