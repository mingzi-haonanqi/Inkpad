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

    @Query("SELECT COALESCE(MAX(sort_index), 0) FROM section WHERE notebook_id = :nb")
    suspend fun maxSectionSort(nb: String): Long

    @Query("SELECT COUNT(*) FROM page WHERE notebook_id = :nb AND deleted_at IS NULL")
    suspend fun pageCount(nb: String): Int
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

    @Query("UPDATE page SET deleted_at = NULL WHERE id = :id")
    suspend fun restorePage(id: String)

    @Query("UPDATE page SET updated_at = :ts WHERE id = :id")
    suspend fun touchPage(id: String, ts: Long)

    // 乐观锁：读当前 revision（契约 2.6），写成功后 +1
    @Query("SELECT revision FROM page WHERE id = :id")
    suspend fun getRevision(id: String): Int?

    @Query("UPDATE page SET revision = revision + 1 WHERE id = :id")
    suspend fun incrementRevision(id: String)

    @Query("UPDATE page SET sort_index = :si WHERE id = :id")
    suspend fun setPageSort(id: String, si: Long)

    @Query("UPDATE page SET notebook_id = :nb, section_id = :sec, sort_index = :si WHERE id = :id")
    suspend fun movePage(id: String, nb: String, sec: String?, si: Long)

    @Query("SELECT COALESCE(MAX(sort_index), 0) FROM page WHERE notebook_id = :nb")
    suspend fun maxPageSort(nb: String): Long

    // page_meta
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPageMeta(meta: PageMetaEntity)

    @Query("SELECT * FROM page_meta WHERE page_id = :id")
    suspend fun getPageMeta(id: String): PageMetaEntity?

    @Query("UPDATE page_meta SET title = :title WHERE page_id = :id")
    suspend fun setPageTitle(id: String, title: String)

    @Query("UPDATE page_meta SET star = :star WHERE page_id = :id")
    suspend fun setPageStar(id: String, star: Int)

    @Query("UPDATE page SET template = :template WHERE id = :id")
    suspend fun setPageTemplate(id: String, template: String)

    // stroke_chunk（32 笔/块，zstd 压缩）
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStrokeChunk(chunk: StrokeChunkEntity)

    @Query("SELECT * FROM stroke_chunk WHERE page_id = :id ORDER BY chunk_no")
    suspend fun loadChunks(id: String): List<StrokeChunkEntity>

    // tag
    @Query("SELECT * FROM tag WHERE name = :name COLLATE NOCASE")
    suspend fun findTag(name: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTag(tag: TagEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPageTag(pt: PageTagEntity)

    @Query("DELETE FROM page_tag WHERE page_id = :pageId")
    suspend fun clearPageTags(pageId: String)

    @Query("SELECT t.name FROM tag t JOIN page_tag pt ON pt.tag_id = t.id WHERE pt.page_id = :pageId ORDER BY t.name")
    suspend fun listPageTags(pageId: String): List<String>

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

    // emptyState 辅助：最近更新的页面（跨笔记本，未删除）
    @Query("SELECT * FROM page WHERE deleted_at IS NULL ORDER BY updated_at DESC LIMIT :limit")
    suspend fun recentPages(limit: Int): List<PageEntity>

    // emptyState 辅助：所有标签名（去重）
    @Query("SELECT DISTINCT name FROM tag ORDER BY name")
    suspend fun allTags(): List<String>
}

/** op_log / snapshot 访问（撤销/重做持久化栈）。 */
@Dao
interface HistoryDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun appendOp(op: OpLogEntity): Long

    /** 最近一条「未撤销」的操作（undo 栈顶）。undone_at IS NULL。 */
    @Query("SELECT * FROM op_log WHERE page_id = :id AND undone_at IS NULL ORDER BY id DESC LIMIT 1")
    suspend fun lastUndoneOp(id: String): OpLogEntity?

    /** 最近一条「已撤销」的操作（redo 栈顶）。undone_at IS NOT NULL。 */
    @Query("SELECT * FROM op_log WHERE page_id = :id AND undone_at IS NOT NULL ORDER BY id DESC LIMIT 1")
    suspend fun lastRedoneOp(id: String): OpLogEntity?

    @Query("UPDATE op_log SET undone_at = :ts WHERE id = :id")
    suspend fun markUndone(id: Long, ts: Long)

    @Query("UPDATE op_log SET undone_at = NULL WHERE id = :id")
    suspend fun markRedone(id: Long)

    @Query("SELECT * FROM snapshot WHERE scope = :scope AND (:target IS NULL OR target_id = :target) ORDER BY id DESC")
    suspend fun listSnapshots(scope: String, target: String?): List<SnapshotEntity>

    @Query("SELECT * FROM snapshot WHERE id = :id")
    suspend fun getSnapshot(id: Long): SnapshotEntity?
}

/** page_index 访问（识别索引 + FTS）。 */
@Dao
interface SearchDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIndex(idx: PageIndexEntity)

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
        "snippet(page_fts, 0, '<b>', '</b>', '...', 12) AS snippet, " +
        "pg.notebook_id AS notebookId, " +
        "COALESCE(nb.title, '') AS notebookTitle, " +
        "COALESCE(pm.title, '') AS pageTitle " +
        "FROM page_fts JOIN page_index pi ON pi.rowid = page_fts.rowid " +
        "LEFT JOIN page pg ON pg.id = pi.page_id " +
        "LEFT JOIN notebook nb ON nb.id = pg.notebook_id " +
        "LEFT JOIN page_meta pm ON pm.page_id = pi.page_id " +
        "WHERE page_fts MATCH :query " +
        "AND (:notebookId IS NULL OR pg.notebook_id = :notebookId) " +
        "AND pg.deleted_at IS NULL " +
        "ORDER BY bm25(page_fts) LIMIT :limit"
    )
    suspend fun search(query: String, limit: Int, notebookId: String?): List<SearchHit>

    // ---- metadata 通道（标题 / 标签，M2-3 排期） ----

    /** 按页标题检索（page_meta.title LIKE 子串匹配，忽略大小写）。 */
    @Query(
        "SELECT pg.id AS pageId, pg.notebook_id AS notebookId, " +
        "COALESCE(nb.title, '') AS notebookTitle, " +
        "COALESCE(pm.title, '') AS pageTitle, " +
        "COALESCE(pm.star, 0) AS star, pg.updated_at AS updatedAt " +
        "FROM page pg " +
        "LEFT JOIN notebook nb ON nb.id = pg.notebook_id " +
        "LEFT JOIN page_meta pm ON pm.page_id = pg.id " +
        "WHERE pg.deleted_at IS NULL " +
        "AND pm.title LIKE '%' || :query || '%' COLLATE NOCASE " +
        "AND (:notebookId IS NULL OR pg.notebook_id = :notebookId) " +
        "ORDER BY pg.updated_at DESC LIMIT :limit"
    )
    suspend fun searchByTitle(query: String, limit: Int, notebookId: String?): List<MetadataHit>

    /** 按标签检索（tag.name LIKE 子串匹配）。 */
    @Query(
        "SELECT DISTINCT pg.id AS pageId, pg.notebook_id AS notebookId, " +
        "COALESCE(nb.title, '') AS notebookTitle, " +
        "COALESCE(pm.title, '') AS pageTitle, " +
        "COALESCE(pm.star, 0) AS star, pg.updated_at AS updatedAt " +
        "FROM page pg " +
        "JOIN page_tag pt ON pt.page_id = pg.id " +
        "JOIN tag t ON t.id = pt.tag_id " +
        "LEFT JOIN notebook nb ON nb.id = pg.notebook_id " +
        "LEFT JOIN page_meta pm ON pm.page_id = pg.id " +
        "WHERE pg.deleted_at IS NULL " +
        "AND t.name LIKE '%' || :query || '%' COLLATE NOCASE " +
        "AND (:notebookId IS NULL OR pg.notebook_id = :notebookId) " +
        "ORDER BY pg.updated_at DESC LIMIT :limit"
    )
    suspend fun searchByTag(query: String, limit: Int, notebookId: String?): List<MetadataHit>

    data class SearchHit(
        val pageId: String,
        val conf: Double,
        val snippet: String?,
        val notebookId: String?,
        val notebookTitle: String,
        val pageTitle: String,
    )

    data class MetadataHit(
        val pageId: String,
        val notebookId: String?,
        val notebookTitle: String,
        val pageTitle: String,
        val star: Int,
        val updatedAt: Long,
    )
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

    // 页面索引表占用（page_index 的 text + boxes）
    @Query("SELECT COALESCE(SUM(length(text) + COALESCE(length(boxes), 0)), 0) FROM page_index")
    suspend fun indexBytes(): Long

    // 快照表占用（size 列累计）
    @Query("SELECT COALESCE(SUM(size), 0) FROM snapshot")
    suspend fun snapshotBytes(): Long

    // op_log 历史日志占用
    @Query("SELECT COALESCE(SUM(length(payload)), 0) FROM op_log")
    suspend fun cacheBytes(): Long

    // 背景资源占用（page.background 非空字节，TEXT 存 key/url）
    @Query("SELECT COALESCE(SUM(length(background)), 0) FROM page WHERE background IS NOT NULL")
    suspend fun backgroundBytes(): Long

    // 清除可再生缓存：识别索引（page_index 可重建）按 scope 过滤。
    // scope 语义：all = 全部；否则仅清理指定笔记本下页面的索引。
    @Query("DELETE FROM page_index WHERE page_id IN (SELECT id FROM page WHERE :scope = 'all' OR notebook_id = :scope)")
    suspend fun clearIndexCache(scope: String): Int

    // 同步清理 page_fts（FTS5 外部内容表）：删除 page_index 已不存在的孤儿 rowid，
    // 避免 clearIndexCache 后 FTS 残留脏数据（issue：page_index 与 page_fts 不一致）。
    @SkipQueryVerification
    @Query("DELETE FROM page_fts WHERE rowid NOT IN (SELECT rowid FROM page_index)")
    suspend fun clearOrphanFts(): Int

    // 清除已撤销且不会再重做的 op_log（undo/redo 之外的纯历史日志）。
    @Query("DELETE FROM op_log WHERE undone_at IS NOT NULL")
    suspend fun clearUndoneOps(): Int
}
