// 砚 Inkpad · Room 仓储实现（实现契约接口）
//
// 复用 canvas 模块的 StrokeStorage 纯计算（分块/编码/etag），本层只做：
//   压缩 → 落库 → 解压 → 校验。
// 与 Python canvas_core/dal/repositories.py 语义一一对应。

package com.inkpad.app.dal

import com.inkpad.canvas.InkStroke
import com.inkpad.canvas.SearchCore
import com.inkpad.canvas.StrokeStorage
import com.inkpad.contract.*
import com.inkpad.app.dal.entity.*

/** Room 版 NotebookRepository。 */
class RoomNotebookRepository(private val db: InkpadDatabase) : NotebookRepository {
    private val dao get() = db.notebookDao()

    override suspend fun observeNotebooks(): List<NotebookDTO> = listNotebooksSync()

    override suspend fun listNotebooks(): List<NotebookDTO> = listNotebooksSync()

    /** 一次性读取（含每本页数）。observe 语义在契约中已注明「以快照返回」。 */
    private suspend fun listNotebooksSync(): List<NotebookDTO> =
        dao.listNotebooks().map { it.toDto(dao.pageCount(it.id)) }

    override suspend fun createNotebook(title: String): NotebookDTO {
        val now = System.currentTimeMillis()
        val sort = (dao.listNotebooks().maxOfOrNull { it.sortIndex } ?: 0L) + 1000
        val nb = NotebookEntity(
            id = Ulid.new(), title = title.ifBlank { "未命名笔记本" },
            sortIndex = sort, createdAt = now, updatedAt = now,
        )
        dao.insertNotebook(nb)
        return nb.toDto(0)
    }

    override suspend fun renameNotebook(id: String, title: String): NotebookDTO {
        dao.renameNotebook(id, title.ifBlank { "未命名笔记本" }, System.currentTimeMillis())
        return dao.getNotebook(id)?.toDto(dao.pageCount(id)) ?: throw DomainError.NotFound("notebook", id)
    }

    override suspend fun reorderNotebooks(orderedIds: List<String>) {
        orderedIds.forEachIndexed { i, id ->
            dao.setNotebookSort(id, (i + 1) * 1000L)
        }
    }

    override suspend fun deleteNotebook(id: String) {
        dao.softDeleteNotebook(id, System.currentTimeMillis())
    }

    override suspend fun restoreNotebook(id: String): NotebookDTO {
        dao.restoreNotebook(id)
        return dao.getNotebook(id)?.toDto(dao.pageCount(id)) ?: throw DomainError.NotFound("notebook", id)
    }

    override suspend fun listSections(notebookId: String): List<SectionDTO> =
        dao.listSections(notebookId).map { it.toDto() }

    override suspend fun createSection(notebookId: String, title: String): SectionDTO {
        val sort = dao.maxSectionSort(notebookId) + 1000
        val sec = SectionEntity(
            id = Ulid.new(), notebookId = notebookId,
            title = title.ifBlank { "未命名分区" }, sortIndex = sort,
        )
        dao.insertSection(sec)
        return sec.toDto()
    }

    override suspend fun deleteSection(id: String) {
        dao.softDeleteSection(id, System.currentTimeMillis())
    }
}

/** Room 版 PageRepository。 */
class RoomPageRepository(private val db: InkpadDatabase) : PageRepository {
    private val dao get() = db.pageDao()

    override suspend fun listPages(notebookId: String, cursor: String?, limit: Int): PageOf<PageMetaDTO> {
        val pages = dao.listPages(notebookId)
        // cursor 为该笔记本内 sort_index 游标（契约 2.3 分页），limit 生效
        val filtered = if (cursor == null) pages else pages.filter { it.sortIndex > (cursor.toLongOrNull() ?: 0L) }
        val page = filtered.take(limit)
        val nextCursor = if (page.size < filtered.size) page.last().sortIndex.toString() else null
        return PageOf(page.map { it.toMetaDto(db.pageDao().getPageMeta(it.id), db.pageDao().listPageTags(it.id)) }, nextCursor)
    }

    override suspend fun createPage(notebookId: String, layout: PageLayoutDTO, sectionId: String?): PageMetaDTO {
        val now = System.currentTimeMillis()
        val sort = dao.maxPageSort(notebookId) + 1000
        val page = PageEntity(
            id = Ulid.new(), notebookId = notebookId, sectionId = sectionId,
            sortIndex = sort, widthMm = layout.widthMm, heightMm = layout.heightMm,
            template = layout.template.name.lowercase(),
            background = layout.background.assetUrl, bgKind = layout.background.kind,
            updatedAt = now,
        )
        dao.insertPage(page)
        dao.insertPageMeta(PageMetaEntity(pageId = page.id, title = "页面"))
        return page.toMetaDto(dao.getPageMeta(page.id), dao.listPageTags(page.id))
    }

    override suspend fun reorderPages(notebookId: String, orderedIds: List<String>, expectedRevisions: Map<String, Int>) {
        // 整本重排属多页结构操作，乐观锁按页校验（契约 2.6）：
        // expectedRevisions 必须覆盖 orderedIds 每一页，缺失或 revision 不匹配抛 revisionMismatch。
        // 校验全部通过后再落库，成功后逐页递增 revision。
        orderedIds.forEach { id -> checkRevision(id, expectedRevisions[id] ?: -1) }
        orderedIds.forEachIndexed { i, id ->
            dao.setPageSort(id, (i + 1) * 1000L)
            dao.incrementRevision(id)
        }
    }

    override suspend fun movePage(pageId: String, targetNotebookId: String, index: Int, expectedRevision: Int): PageMetaDTO {
        checkRevision(pageId, expectedRevision)
        // 真实重排：目标本现有页面按 sort_index 排序，把 page 插入到 index 位置后统一重编号，
        // 避免 sort_index 冲突（index 是目标位置，不是 sort_index 字面值）。
        val targetPages = dao.listPages(targetNotebookId).toMutableList()
        val moving = dao.getPage(pageId) ?: throw DomainError.NotFound("page", pageId)
        // 从原列表剔除自身（若同本移动），按目标 index 插入
        targetPages.removeAll { it.id == pageId }
        val insertAt = index.coerceIn(0, targetPages.size)
        targetPages.add(insertAt, moving.copy(notebookId = targetNotebookId))
        // 统一重编号 sort_index（步长 1000），并逐条写回
        targetPages.forEachIndexed { i, p ->
            if (p.id == pageId) {
                dao.movePage(pageId, targetNotebookId, p.sectionId, (i + 1) * 1000L)
            } else {
                dao.setPageSort(p.id, (i + 1) * 1000L)
            }
        }
        dao.incrementRevision(pageId)
        return dao.getPage(pageId)?.toMetaDto(dao.getPageMeta(pageId), dao.listPageTags(pageId))
            ?: throw DomainError.NotFound("page", pageId)
    }

    override suspend fun deletePage(pageId: String, expectedRevision: Int) {
        checkRevision(pageId, expectedRevision)
        dao.softDeletePage(pageId, System.currentTimeMillis())
        dao.incrementRevision(pageId)
    }

    override suspend fun restorePage(pageId: String, expectedRevision: Int): PageMetaDTO {
        checkRevision(pageId, expectedRevision)
        dao.restorePage(pageId)
        dao.incrementRevision(pageId)
        return dao.getPage(pageId)?.toMetaDto(dao.getPageMeta(pageId), dao.listPageTags(pageId))
            ?: throw DomainError.NotFound("page", pageId)
    }

    override suspend fun loadStrokes(pageId: String, chunkIndex: Int): List<StrokeDTO> {
        // 契约语义（前后端接口契约 2.5/4.2）：chunkIndex 是「传输块号」，
        // 每块 ≤ 512 笔，与存储块（32 笔/块）解耦。后端解码整页笔迹后按 512 切分，
        // 返回第 chunkIndex 块；越界返回空数组。
        if (chunkIndex < 0) return emptyList()
        val all = loadAllStrokes(pageId)
        val from = chunkIndex * StrokeStorage.STROKES_PER_TRANSFER_CHUNK
        if (from >= all.size) return emptyList()
        val to = minOf(from + StrokeStorage.STROKES_PER_TRANSFER_CHUNK, all.size)
        return all.subList(from, to)
    }

    /** 解码整页全部笔迹（解压 + etag 校验），供 loadStrokes/loadPage 复用。 */
    private suspend fun loadAllStrokes(pageId: String): List<StrokeDTO> {
        val chunks = dao.loadChunks(pageId)
        val result = mutableListOf<StrokeDTO>()
        for (chunk in chunks) {
            val raw = ChunkCompress.decompress(chunk.data)
            if (StrokeStorage.sha256Hex(raw) != chunk.etag) {
                throw DomainError.Corrupted("stroke_chunk $pageId#${chunk.chunkNo}")
            }
            result.addAll(decodeChunkStrokes(raw))
        }
        return result
    }

    override suspend fun saveStrokes(pageId: String, strokes: List<StrokeDTO>, expectedRevision: Int): SaveResult {
        // 乐观锁（契约 2.6）：所有写接口带 expectedRevision，不匹配抛 revisionMismatch，不做静默合并
        checkRevision(pageId, expectedRevision)
        if (strokes.isEmpty()) return SaveResult(revision = expectedRevision + 1, affectedChunks = emptyList())
        val ink = strokes.map { it.toInkStroke() }
        // 追加语义（关键修复）：读取该页已有全部笔迹，与新增笔迹合并后整体重写。
        // 若只对新增笔迹单独 chunkStrokes（chunkNo 从 0 起）会覆盖已有块，导致只留最后一笔。
        val existing = dao.loadChunks(pageId)
            .flatMap { c -> StrokeStorage.decodeStrokes(ChunkCompress.decompress(c.data)) }
        val merged = existing + ink
        dao.clearChunks(pageId)
        val chunks = StrokeStorage.chunkStrokes(pageId, merged)
        chunks.forEach { c ->
            dao.upsertStrokeChunk(
                StrokeChunkEntity(pageId, c.chunkNo, ChunkCompress.compress(c.data), c.etag, 1)
            )
        }
        dao.touchPage(pageId, System.currentTimeMillis())
        dao.incrementRevision(pageId)
        // 记录 op_log（add 差量）：payload 存完整笔迹序列化，undo 据此精确删除、redo 据此重建
        db.historyDao().appendOp(
            OpLogEntity(
                pageId = pageId, type = "add",
                payload = OpPayload.encode(ink),
                createdAt = System.currentTimeMillis(),
            )
        )
        return SaveResult(revision = expectedRevision + 1, affectedChunks = chunks.map { it.chunkNo })
    }

    override suspend fun deleteStrokes(pageId: String, strokeIds: List<String>, expectedRevision: Int): SaveResult {
        // 乐观锁校验先行（契约 2.6），空列表也要保证 revision 一致性
        checkRevision(pageId, expectedRevision)
        if (strokeIds.isEmpty()) return SaveResult(revision = expectedRevision + 1, affectedChunks = emptyList())
        val toDelete = strokeIds.toSet()
        // 读取全部块，解压解码出所有笔迹
        val chunks = dao.loadChunks(pageId)
        val all = chunks.flatMap { c -> StrokeStorage.decodeStrokes(ChunkCompress.decompress(c.data)) }
        val removed = all.filter { it.id in toDelete }
        val remaining = all.filter { it.id !in toDelete }
        // 记录 op_log（erase 差量）：payload 存被删笔迹的完整序列化，undo 据此恢复、redo 据此再删
        if (removed.isNotEmpty()) {
            db.historyDao().appendOp(
                OpLogEntity(
                    pageId = pageId, type = "erase",
                    payload = OpPayload.encode(removed),
                    createdAt = System.currentTimeMillis(),
                )
            )
        }
        // 清空该页旧块，重写剩余（重算 etag）
        dao.clearChunks(pageId)
        val rebuilt = StrokeStorage.chunkStrokes(pageId, remaining)
        rebuilt.forEach { c ->
            dao.upsertStrokeChunk(StrokeChunkEntity(pageId, c.chunkNo, ChunkCompress.compress(c.data), c.etag, 1))
        }
        dao.touchPage(pageId, System.currentTimeMillis())
        dao.incrementRevision(pageId)
        return SaveResult(revision = expectedRevision + 1, affectedChunks = rebuilt.map { it.chunkNo })
    }

    /** 乐观锁校验（契约 2.6）：revision 不匹配抛 Conflict，不静默合并。 */
    private suspend fun checkRevision(pageId: String, expectedRevision: Int) {
        val actual = dao.getRevision(pageId)
            ?: throw DomainError.NotFound("page", pageId)
        if (actual != expectedRevision) {
            throw DomainError.Conflict(
                ConflictReason.REVISION_MISMATCH,
                "expected $expectedRevision, actual $actual",
            )
        }
    }

    override suspend fun replaceStroke(
        pageId: String,
        oldStrokeId: String,
        newStroke: StrokeDTO,
        expectedRevision: Int,
    ): SaveResult {
        checkRevision(pageId, expectedRevision)
        // 读取全部笔迹，删除旧笔迹、追加残留笔迹，整体重写（单次乐观锁操作，避免两次 revision 竞争）
        val chunks = dao.loadChunks(pageId)
        val all = chunks.flatMap { c -> StrokeStorage.decodeStrokes(ChunkCompress.decompress(c.data)) }
        val removed = all.filter { it.id == oldStrokeId }
        val remaining = all.filter { it.id != oldStrokeId }
        val newInk = newStroke.toInkStroke()
        val rebuiltList = remaining + newInk
        // 记录 op_log（erase + add 合并语义：payload 存被删笔迹，undo 恢复旧笔、redo 再替换）
        if (removed.isNotEmpty()) {
            db.historyDao().appendOp(
                OpLogEntity(
                    pageId = pageId, type = "erase",
                    payload = OpPayload.encode(removed),
                    createdAt = System.currentTimeMillis(),
                )
            )
        }
        dao.clearChunks(pageId)
        val rebuilt = StrokeStorage.chunkStrokes(pageId, rebuiltList)
        rebuilt.forEach { c ->
            dao.upsertStrokeChunk(StrokeChunkEntity(pageId, c.chunkNo, ChunkCompress.compress(c.data), c.etag, 1))
        }
        dao.touchPage(pageId, System.currentTimeMillis())
        dao.incrementRevision(pageId)
        return SaveResult(revision = expectedRevision + 1, affectedChunks = rebuilt.map { it.chunkNo })
    }

    override suspend fun updatePageMeta(pageId: String, patch: PageMetaPatch, expectedRevision: Int): PageMetaDTO {
        checkRevision(pageId, expectedRevision)
        patch.title?.let { dao.setPageTitle(pageId, it) }
        patch.star?.let { dao.setPageStar(pageId, if (it) 1 else 0) }
        patch.template?.let { dao.setPageTemplate(pageId, it.name.lowercase()) }
        patch.tags?.let { tags ->
            // 全量替换该页标签（契约 4.2 tags 字段）
            dao.clearPageTags(pageId)
            tags.distinctBy { it.lowercase() }.forEach { name ->
                val tag = dao.findTag(name) ?: TagEntity(Ulid.new(), name).also { dao.insertTag(it) }
                dao.insertPageTag(PageTagEntity(pageId, tag.id))
            }
        }
        dao.incrementRevision(pageId)
        return dao.getPage(pageId)?.toMetaDto(dao.getPageMeta(pageId), dao.listPageTags(pageId))
            ?: throw DomainError.NotFound("page", pageId)
    }

    override suspend fun backgroundUrl(pageId: String): String? = dao.getPage(pageId)?.background

    override suspend fun loadPage(pageId: String): PageContentDTO {
        val meta = dao.getPage(pageId)?.toMetaDto(dao.getPageMeta(pageId), dao.listPageTags(pageId))
            ?: throw DomainError.NotFound("page", pageId)
        val blocks = dao.listTextBlocks(pageId).map { it.toDto() }
        // chunkCount 为传输块数 = ceil(strokeCount / 512)（契约 3.1），
        // 必须用「笔迹数」而非「文本块数」计算。
        val strokeCount = loadAllStrokes(pageId).size
        return PageContentDTO(meta, chunkCount = StrokeStorage.transferChunkCount(strokeCount), textBlocks = blocks)
    }

    override suspend fun listTextBlocks(pageId: String): List<TextBlockDTO> =
        dao.listTextBlocks(pageId).map { it.toDto() }

    override suspend fun upsertTextBlock(pageId: String, block: TextBlockDTO, expectedRevision: Int): TextBlockDTO {
        checkRevision(pageId, expectedRevision)
        val e = TextBlockEntity(
            id = block.id.ifEmpty { Ulid.new() }, pageId = pageId, content = block.text,
            x = block.rect.x.toDouble(), y = block.rect.y.toDouble(),
            width = block.rect.w.toDouble(), fontSizeMm = block.fontSizeMm, color = block.color,
            createdAt = System.currentTimeMillis(),
        )
        dao.upsertTextBlock(e)
        dao.incrementRevision(pageId)
        return e.toDto()
    }

    override suspend fun deleteTextBlock(pageId: String, blockId: String, expectedRevision: Int) {
        checkRevision(pageId, expectedRevision)
        dao.deleteTextBlock(blockId)
        dao.incrementRevision(pageId)
    }

    // ---- 辅助 ----

    private fun decodeChunkStrokes(data: ByteArray): List<StrokeDTO> =
        StrokeStorage.decodeStrokes(data).map { it.toDto() }
}

/** Room 版 HistoryRepository。 */
class RoomHistoryRepository(private val db: InkpadDatabase) : HistoryRepository {
    private val dao get() = db.historyDao()
    private val pageDao get() = db.pageDao()

    override suspend fun canUndo(pageId: String): Boolean = dao.lastUndoneOp(pageId) != null

    override suspend fun undo(pageId: String): HistoryResult {
        val op = dao.lastUndoneOp(pageId) ?: return HistoryResult(emptyList())
        val strokes = OpPayload.decode(op.payload)
        when (op.type) {
            // 撤销「add」= 删除这些笔迹；撤销「erase」= 恢复这些笔迹
            "add" -> applyDelta(pageId, strokes, remove = true)
            "erase" -> applyDelta(pageId, strokes, remove = false)
            else -> return HistoryResult(emptyList())  // 暂不支持 transform 等类型
        }
        dao.markUndone(op.id, System.currentTimeMillis())
        pageDao.incrementRevision(pageId)  // 写操作也递增 revision（契约 2.6）
        return HistoryResult(chunkNosOf(pageId))
    }

    override suspend fun redo(pageId: String): HistoryResult {
        val op = dao.lastRedoneOp(pageId) ?: return HistoryResult(emptyList())
        val strokes = OpPayload.decode(op.payload)
        when (op.type) {
            // 重做「add」= 重新加回；重做「erase」= 再次删除
            "add" -> applyDelta(pageId, strokes, remove = false)
            "erase" -> applyDelta(pageId, strokes, remove = true)
            else -> return HistoryResult(emptyList())
        }
        dao.markRedone(op.id)
        pageDao.incrementRevision(pageId)  // 写操作也递增 revision（契约 2.6）
        return HistoryResult(chunkNosOf(pageId))
    }

    override suspend fun listSnapshots(scope: String, targetId: String?): List<SnapshotDTO> =
        dao.listSnapshots(scope, targetId).map { it.toDto() }

    override suspend fun restoreSnapshot(id: String): RestoreReport {
        // 快照 content 存于 snapshot.file_key（外部文件），真实还原依赖 BackupService（M2-2 未排期）。
        // 此处仅校验元数据存在性；文件存储未接入，显式抛出 Unsupported（与 BackupService 一致），
        // 避免返回假的 restored=0 误导前端。
        dao.getSnapshot(id.toLongOrNull() ?: throw DomainError.NotFound("snapshot", id))
            ?: throw DomainError.NotFound("snapshot", id)
        throw DomainError.Unsupported("snapshot-restore")
    }

    /** 对整页笔迹应用 add/erase 差量并重写所有存储块，返回该页当前块号列表。 */
    private suspend fun applyDelta(pageId: String, delta: List<InkStroke>, remove: Boolean) {
        val chunks = pageDao.loadChunks(pageId)
        val all = chunks.flatMap { c -> StrokeStorage.decodeStrokes(ChunkCompress.decompress(c.data)) }
        val ids = delta.map { it.id }.toSet()
        val next = if (remove) all.filter { it.id !in ids } else {
            // 恢复：合并 delta（按 id 去重，避免重复插入）
            val existing = all.filter { it.id !in ids }
            existing + delta
        }
        pageDao.clearChunks(pageId)
        val rebuilt = StrokeStorage.chunkStrokes(pageId, next)
        rebuilt.forEach { c ->
            pageDao.upsertStrokeChunk(StrokeChunkEntity(pageId, c.chunkNo, ChunkCompress.compress(c.data), c.etag, 1))
        }
        pageDao.touchPage(pageId, System.currentTimeMillis())
    }

    private suspend fun chunkNosOf(pageId: String): List<Int> =
        pageDao.loadChunks(pageId).map { it.chunkNo }
}

/** Room 版 SearchRepository。 */
class RoomSearchRepository(private val db: InkpadDatabase) : SearchRepository {
    private val dao get() = db.searchDao()

    override suspend fun search(query: String, scope: String, filters: Map<String, String>): PageOf<SearchHitDTO> {
        // 查询串 bigram 切分（issue IKYLC8），与写入 token 同构
        val q = Bigram.tokenize(query)
        if (q.isEmpty()) return PageOf(emptyList(), null)
        // scope = 检索范围（library / notebook / page）；filters 可含 notebookId 精确过滤。
        val notebookId = filters["notebookId"]?.takeIf { it.isNotBlank() }
            ?: if (scope == "notebook" || scope == "page") filters["id"]?.takeIf { it.isNotBlank() } else null

        // ---- 双通道合并（M2-3）：元数据优先 + 识别文本 ----
        // 1) metadata 通道：标题 / 标签（权重 1.0，星标优先）
        val metadataHits = searchMetadata(query, notebookId)
        // 2) recognized 通道：识别文本 FTS（权重 0.8，低置信 ×0.6）
        val recognizedHits = dao.search(q, 50, notebookId).map {
            SearchCore.SearchHit(
                pageId = it.pageId, notebookId = it.notebookId ?: "", notebookTitle = it.notebookTitle,
                pageTitle = it.pageTitle, kind = SearchCore.HitKind.RECOGNIZED,
                snippet = it.snippet, score = SearchCore.recognizedScore(it.conf.toDouble(), it.conf),
                confidence = it.conf,
            )
        }

        // 复用 SearchCore 的合并/排序逻辑（元数据去重优先，识别过滤门槛）
        val merged = SearchCore.mergeHits(metadataHits, recognizedHits)
        val sorted = SearchCore.sortHits(merged)
        return PageOf(sorted.map { it.toDto() }, null)
    }

    /** metadata 通道：标题 + 标签检索，星标/更新时间排序。 */
    private suspend fun searchMetadata(query: String, notebookId: String?): List<SearchCore.SearchHit> {
        val hits = mutableListOf<SearchCore.SearchHit>()
        // 标题命中
        dao.searchByTitle(query, 50, notebookId).forEach {
            hits.add(SearchCore.SearchHit(
                pageId = it.pageId, notebookId = it.notebookId ?: "", notebookTitle = it.notebookTitle,
                pageTitle = it.pageTitle, kind = SearchCore.HitKind.METADATA,
                score = SearchCore.METADATA_WEIGHT, star = it.star != 0, updatedAt = it.updatedAt,
            ))
        }
        // 标签命中（snippet 记录命中的标签名）
        dao.searchByTag(query, 50, notebookId).forEach {
            hits.add(SearchCore.SearchHit(
                pageId = it.pageId, notebookId = it.notebookId ?: "", notebookTitle = it.notebookTitle,
                pageTitle = it.pageTitle, kind = SearchCore.HitKind.METADATA,
                snippet = "标签匹配", score = SearchCore.METADATA_WEIGHT, star = it.star != 0,
                updatedAt = it.updatedAt,
            ))
        }
        return hits
    }

    override suspend fun emptyState(): EmptyStateDTO {
        val recent = db.pageDao().recentPages(6).map { it.toMetaDto(db.pageDao().getPageMeta(it.id), db.pageDao().listPageTags(it.id)) }
        val tags = db.pageDao().allTags()
        return EmptyStateDTO(recent, tags)
    }

    /** 索引页面识别文本（写入 page_index + 同步 FTS，中文 bigram 切分）。 */
    suspend fun indexPage(pageId: String, text: String, conf: Double = 0.0) {
        dao.upsertIndex(PageIndexEntity(pageId = pageId, text = text, conf = conf))
        dao.insertFts(pageId, Bigram.tokenize(text))
    }
}

/** Room 版 SettingsRepository。 */
class RoomSettingsRepository(private val db: InkpadDatabase) : SettingsRepository {
    private val dao get() = db.kvDao()

    override suspend fun observeSettings(): SettingsDTO = load()

    override suspend fun updateSettings(patch: SettingsPatch): SettingsDTO {
        val cur = load()
        val next = SettingsDTO(
            theme = patch.theme ?: cur.theme,
            defaultTool = patch.defaultTool ?: cur.defaultTool,
            strokeWidthLevel = patch.strokeWidthLevel ?: cur.strokeWidthLevel,
            eraserRadiusLevel = patch.eraserRadiusLevel ?: cur.eraserRadiusLevel,
            palmRejectionEnabled = patch.palmRejectionEnabled ?: cur.palmRejectionEnabled,
            palmRejectionLevel = patch.palmRejectionLevel ?: cur.palmRejectionLevel,
            recognitionEnabled = patch.recognitionEnabled ?: cur.recognitionEnabled,
            toolbarSize = patch.toolbarSize ?: cur.toolbarSize,
            toolbarAutoHide = patch.toolbarAutoHide ?: cur.toolbarAutoHide,
            autoBackupTarget = patch.autoBackupTarget ?: cur.autoBackupTarget,
        )
        dao.set(KvEntity("settings", next.toJson()))
        return next
    }

    private suspend fun load(): SettingsDTO {
        val raw = dao.get("settings")
        return if (raw != null) SettingsDTO.fromJson(raw) else SettingsDTO.defaults()
    }
}

/** Room 版 StorageService（占用统计 / 软删除物理清理 / 缓存清理）。 */
class RoomStorageService(private val db: InkpadDatabase) : StorageService {
    private val dao get() = db.storageDao()

    override suspend fun usage(): StorageUsageDTO {
        return StorageUsageDTO(
            strokesBytes = dao.strokeBytes(),
            backgroundBytes = dao.backgroundBytes(),
            indexBytes = dao.indexBytes(),
            snapshotBytes = dao.snapshotBytes(),
            cacheBytes = dao.cacheBytes(),
            availableBytes = availableBytes(),
        )
    }

    /** 系统可用空间（应用数据分区，StatFs 实时计算）。 */
    private fun availableBytes(): Long = try {
        val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
        stat.availableBytes
    } catch (e: Exception) {
        0L
    }

    override suspend fun purgeDeleted(): Int {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        // 顺序：page → section → notebook，依赖外键 CASCADE 级联删除子表
        var total = dao.purgeDeletedPages(cutoff)
        total += dao.purgeDeletedSections(cutoff)
        total += dao.purgeDeletedNotebooks(cutoff)
        return total
    }

    override suspend fun clearCache(scope: String): Int {
        // 清可再生缓存：识别索引（可重建）+ 已撤销的历史日志（不再参与 undo/redo）。
        // scope 为 "all" 时清全部索引；否则按笔记本过滤。
        var cleared = dao.clearIndexCache(scope)
        // 同步清理 page_fts 孤儿行，避免 FTS 残留脏数据
        cleared += dao.clearOrphanFts()
        cleared += dao.clearUndoneOps()
        return cleared
    }
}

/** Room 版 BackupService（M2-2 .inkpad 备份包，暂未排期，显式抛出 Unsupported）。 */
class RoomBackupService(private val db: InkpadDatabase) : BackupService {
    override suspend fun createBackup(scope: BackupScope, destinationUrl: String): BackupInfoDTO =
        throw DomainError.Unsupported("backup")

    override suspend fun inspectBackup(url: String): BackupPreviewDTO =
        throw DomainError.Unsupported("backup")

    override suspend fun restoreBackup(url: String, policy: ConflictPolicy): ImportReportDTO =
        throw DomainError.Unsupported("backup")
}

/** Room 版 RecognizeService（M3-2 手写识别，端侧模型未接入，显式抛出 Unsupported）。 */
class RoomRecognizeService(private val db: InkpadDatabase) : RecognizeService {
    override suspend fun recognize(pageId: String, strokeIds: List<String>): List<StrokeRecognitionDTO> =
        throw DomainError.Unsupported("recognize")

    override suspend fun decideConvert(recognitions: List<StrokeRecognitionDTO>): ConvertDecisionDTO =
        throw DomainError.Unsupported("recognize")
}

/** Room 版 GraphicService（M3-3/M3-4 生成物缓存，落库 derived_graphic）。 */
class RoomGraphicService(private val db: InkpadDatabase) : GraphicService {
    private val dao get() = db.graphicDao()

    override suspend fun detectOnly(pageId: String, sourceId: String): Boolean =
        throw DomainError.Unsupported("graphic-detect")

    override suspend fun detectAndGenerate(pageId: String, sourceId: String, kind: GraphicKind) =
        throw DomainError.Unsupported("graphic-generate")

    override suspend fun getGraphic(pageId: String, sourceId: String): DerivedGraphicDTO? =
        dao.getGraphic(pageId, sourceId)?.toDto()

    override suspend fun removeGraphic(pageId: String, sourceId: String) {
        dao.deleteGraphic(pageId, sourceId)
    }
}

// ---------------------------------------------------------------------------
// op_log payload 编解码（完整笔迹差量，undo/redo 可精确重放）
// ---------------------------------------------------------------------------
//
// 与 Python 参考（payload 仅存 id 列表）不同：为支持 add+erase 完整可撤销，
// payload 存受影响笔迹的完整序列化（复用 StrokeStorage.encodeStroke/decodeStroke）。
// 编码格式：4 字节大端 count + 逐笔 encodeStroke（每条自含长度）。

private object OpPayload {
    fun encode(strokes: List<InkStroke>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        // 4 字节大端笔迹数
        val n = strokes.size
        out.write((n shr 24) and 0xFF)
        out.write((n shr 16) and 0xFF)
        out.write((n shr 8) and 0xFF)
        out.write(n and 0xFF)
        strokes.forEach { out.write(StrokeStorage.encodeStroke(it)) }
        return out.toByteArray()
    }

    fun decode(data: ByteArray): List<InkStroke> {
        if (data.size < 4) return emptyList()
        val n = ((data[0].toInt() and 0xFF) shl 24) or ((data[1].toInt() and 0xFF) shl 16) or
            ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
        // 逐条解码（encodeStroke 自含长度：idLen 前缀 + 固定头 + point 数）
        val result = ArrayList<InkStroke>(n)
        var pos = 4
        for (i in 0 until n) {
            if (pos >= data.size) break
            val s = StrokeStorage.decodeStroke(data.copyOfRange(pos, data.size)) ?: break
            result.add(s)
            pos += encodedLen(s)
        }
        return result
    }

    private fun encodedLen(s: InkStroke): Int {
        val idLen = s.id.toByteArray(Charsets.UTF_8).size
        return 1 + idLen + 1 + 4 + 4 + 8 + 2 + s.points.size * 8
    }
}

// ---------------------------------------------------------------------------
// DTO <-> Entity 映射
// ---------------------------------------------------------------------------

private fun NotebookEntity.toDto(pageCount: Int): NotebookDTO = NotebookDTO(
    id = id, title = title, coverColor = coverColor, pageCount = pageCount,
    sortIndex = sortIndex.toInt(), updatedAt = updatedAt,
)

private fun SectionEntity.toDto(): SectionDTO =
    SectionDTO(id = id, notebookId = notebookId, title = title, sortIndex = sortIndex.toInt())

private fun PageEntity.toMetaDto(meta: PageMetaEntity?, tags: List<String> = emptyList()): PageMetaDTO = PageMetaDTO(
    id = id,
    notebookId = notebookId,
    title = meta?.title ?: "页面",
    revision = revision,
    tags = tags,
    updatedAt = updatedAt,
    layout = PageLayoutDTO(
        widthMm = widthMm,
        heightMm = heightMm,
        template = PaperTemplate.parse(template ?: "blank"),
        background = BackgroundDTO(kind = bgKind ?: "none", assetUrl = background),
    ),
)

private fun TextBlockEntity.toDto(): TextBlockDTO = TextBlockDTO(
    id = id, rect = RectI(x.toInt(), y.toInt(), (width ?: 0.0).toInt(), 0), text = content,
    fontSizeMm = fontSizeMm ?: 0.0, color = color ?: "#000000FF",
)

private fun SnapshotEntity.toDto(): SnapshotDTO = SnapshotDTO(
    id = id.toString(), scope = scope, targetId = targetId, sizeBytes = size, createdAt = createdAt,
)

private fun DerivedGraphicEntity.toDto(): DerivedGraphicDTO = DerivedGraphicDTO(
    id = id, pageId = pageId, sourceId = sourceId,
    kind = when (kind) {
        "shape" -> GraphicKind.SHAPE
        else -> GraphicKind.FUNCTION_GRAPH
    },
    spec = spec,
    rect = decodeRect(rect),
    createdAt = createdAt,
)

/** SearchCore.SearchHit → 契约 SearchHitDTO。 */
private fun SearchCore.SearchHit.toDto(): SearchHitDTO = SearchHitDTO(
    pageId = pageId,
    notebookId = notebookId,
    notebookTitle = notebookTitle,
    pageTitle = pageTitle,
    kind = when (kind) {
        SearchCore.HitKind.METADATA -> "metadata"
        SearchCore.HitKind.RECOGNIZED -> "recognized"
    },
    snippet = snippet,
    rect = rect?.let { RectI(it[0], it[1], it[2], it[3]) },
    score = score,
)

private fun RectI.encodeRect(): ByteArray {
    val out = ByteArray(16)
    fun put(i: Int, v: Int) {
        out[i] = (v shr 24).toByte(); out[i + 1] = (v shr 16).toByte()
        out[i + 2] = (v shr 8).toByte(); out[i + 3] = v.toByte()
    }
    put(0, x); put(4, y); put(8, w); put(12, h)
    return out
}

private fun decodeRect(data: ByteArray?): RectI {
    if (data == null || data.size < 16) return RectI(0, 0, 0, 0)
    fun get(i: Int): Int =
        ((data[i].toInt() and 0xFF) shl 24) or ((data[i + 1].toInt() and 0xFF) shl 16) or
            ((data[i + 2].toInt() and 0xFF) shl 8) or (data[i + 3].toInt() and 0xFF)
    return RectI(get(0), get(4), get(8), get(12))
}

private fun StrokeDTO.toInkStroke(): InkStroke = InkStroke(
    id = id, tool = tool.name.lowercase(), color = color, baseWidthMm = baseWidthMm,
    points = StrokeStorage.unpackPointBuffer(points.bytes), createdAt = createdAt,
)

private fun InkStroke.toDto(): StrokeDTO {
    val bbox = if (points.isEmpty()) RectI(0, 0, 0, 0) else {
        val xs = points.map { it.x }; val ys = points.map { it.y }
        RectI(xs.min(), ys.min(), xs.max() - xs.min(), ys.max() - ys.min())
    }
    return StrokeDTO(
        id = id, tool = StrokeTool.valueOf(tool.uppercase()), color = color, baseWidthMm = baseWidthMm,
        bbox = bbox, points = PointBuffer(StrokeStorage.packPointBuffer(points)), createdAt = createdAt,
    )
}

// ---- SettingsDTO 序列化（kv 存 JSON） ----

private fun SettingsDTO.toJson(): String =
    "{\"theme\":\"$theme\",\"defaultTool\":\"${defaultTool.name}\",\"strokeWidthLevel\":$strokeWidthLevel," +
        "\"eraserRadiusLevel\":$eraserRadiusLevel,\"palmRejectionEnabled\":$palmRejectionEnabled," +
        "\"palmRejectionLevel\":$palmRejectionLevel,\"recognitionEnabled\":$recognitionEnabled," +
        "\"toolbarSize\":\"$toolbarSize\",\"toolbarAutoHide\":$toolbarAutoHide," +
        "\"autoBackupTarget\":\"${autoBackupTarget ?: ""}\"}"

