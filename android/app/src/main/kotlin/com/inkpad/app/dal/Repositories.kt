// 砚 Inkpad · Room 仓储实现（实现契约接口）
//
// 复用 canvas 模块的 StrokeStorage 纯计算（分块/编码/etag），本层只做：
//   压缩 → 落库 → 解压 → 校验。
// 与 Python canvas_core/dal/repositories.py 语义一一对应。

package com.inkpad.app.dal

import com.inkpad.canvas.InkStroke
import com.inkpad.canvas.StrokeStorage
import com.inkpad.contract.*
import com.inkpad.app.dal.entity.*

/** Room 版 NotebookRepository。 */
class RoomNotebookRepository(private val db: InkpadDatabase) : NotebookRepository {
    private val dao get() = db.notebookDao()

    override fun observeNotebooks(): List<NotebookDTO> = emptyList() // 平台层用 Flow 推送，见契约注释

    override suspend fun listNotebooks(): List<NotebookDTO> =
        dao.listNotebooks().map { it.toDto(0) }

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
        return dao.getNotebook(id)?.toDto(0) ?: throw DomainError.NotFound("notebook", id)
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
        return dao.getNotebook(id)?.toDto(0) ?: throw DomainError.NotFound("notebook", id)
    }

    override suspend fun listSections(notebookId: String): List<SectionDTO> =
        dao.listSections(notebookId).map { it.toDto() }
}

/** Room 版 PageRepository。 */
class RoomPageRepository(private val db: InkpadDatabase) : PageRepository {
    private val dao get() = db.pageDao()

    override suspend fun listPages(notebookId: String, cursor: String?, limit: Int): PageOf<PageMetaDTO> {
        val pages = dao.listPages(notebookId)
        return PageOf(pages.map { it.toMetaDto() }, null)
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
        val ink = strokes.map { it.toInkStroke() }
        val chunks = StrokeStorage.chunkStrokes(pageId, ink)
        chunks.forEach { c ->
            dao.upsertStrokeChunk(
                StrokeChunkEntity(pageId, c.chunkNo, ChunkCompress.compress(c.data), c.etag, 1)
            )
        }
        dao.touchPage(pageId, System.currentTimeMillis())
        // 记录 op_log（add 差量）：payload 存完整笔迹序列化，undo 据此精确删除、redo 据此重建
        if (ink.isNotEmpty()) {
            db.historyDao().appendOp(
                OpLogEntity(
                    pageId = pageId, type = "add",
                    payload = OpPayload.encode(ink),
                    createdAt = System.currentTimeMillis(),
                )
            )
        }
        return SaveResult(revision = expectedRevision + 1, affectedChunks = chunks.map { it.chunkNo })
    }

    override suspend fun deleteStrokes(pageId: String, strokeIds: List<String>, expectedRevision: Int): SaveResult {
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
        return SaveResult(revision = expectedRevision + 1, affectedChunks = rebuilt.map { it.chunkNo })
    }

    override suspend fun updatePageMeta(pageId: String, patch: PageMetaPatch): PageMetaDTO {
        patch.title?.let { dao.setPageTitle(pageId, it) }
        patch.star?.let { dao.setPageStar(pageId, if (it) 1 else 0) }
        return dao.getPage(pageId)?.toMetaDto() ?: throw DomainError.NotFound("page", pageId)
    }

    override suspend fun backgroundUrl(pageId: String): String? = dao.getPage(pageId)?.background

    override suspend fun loadPage(pageId: String): PageContentDTO {
        val meta = dao.getPage(pageId)?.toMetaDto() ?: throw DomainError.NotFound("page", pageId)
        val blocks = dao.listTextBlocks(pageId).map { it.toDto() }
        // chunkCount 为传输块数 = ceil(strokeCount / 512)（契约 3.1），
        // 必须用「笔迹数」而非「文本块数」计算。
        val strokeCount = loadAllStrokes(pageId).size
        return PageContentDTO(meta, chunkCount = StrokeStorage.transferChunkCount(strokeCount), textBlocks = blocks)
    }

    override suspend fun listTextBlocks(pageId: String): List<TextBlockDTO> =
        dao.listTextBlocks(pageId).map { it.toDto() }

    override suspend fun upsertTextBlock(pageId: String, block: TextBlockDTO): TextBlockDTO {
        val e = TextBlockEntity(
            id = block.id.ifEmpty { Ulid.new() }, pageId = pageId, content = block.text,
            x = block.rect.x.toDouble(), y = block.rect.y.toDouble(),
            width = block.rect.w.toDouble(), createdAt = System.currentTimeMillis(),
        )
        dao.upsertTextBlock(e)
        return e.toDto()
    }

    override suspend fun deleteTextBlock(pageId: String, blockId: String) {
        dao.deleteTextBlock(blockId)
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
        return HistoryResult(chunkNosOf(pageId))
    }

    override suspend fun listSnapshots(scope: String, targetId: String?): List<SnapshotDTO> =
        dao.listSnapshots(scope, targetId).map { it.toDto() }

    override suspend fun restoreSnapshot(id: String): RestoreReport {
        // 快照 content 存于 snapshot.file_key（外部文件），当前端侧尚未接入文件存储。
        // 仅能校验快照元数据存在性；真实还原依赖 BackupService（M2-2，暂未排期）。
        val snap = dao.getSnapshot(id.toLongOrNull() ?: return RestoreReport(0, listOf("无效快照 ID")))
            ?: return RestoreReport(0, listOf("快照不存在"))
        return RestoreReport(0, listOf("快照还原依赖 BackupService（M2-2 未排期），当前仅校验元数据：$snap"))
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
        val hits = dao.search(q, 50).map {
            SearchHitDTO(
                pageId = it.pageId, notebookId = it.notebookId ?: "", notebookTitle = it.notebookTitle,
                pageTitle = it.pageTitle,
                kind = "recognized", snippet = it.snippet, score = it.conf,
            )
        }
        return PageOf(hits, null)
    }

    override suspend fun emptyState(): EmptyStateDTO {
        val recent = db.pageDao().recentPages(6).map { it.toMetaDto() }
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

    override suspend fun clearCache(scope: String): Int = 0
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

    override suspend fun detectOnly(pageId: String, sourceId: String): Boolean = false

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

private fun PageEntity.toMetaDto(): PageMetaDTO = PageMetaDTO(
    id = id, notebookId = notebookId, title = "页面", revision = 0,
)

private fun TextBlockEntity.toDto(): TextBlockDTO = TextBlockDTO(
    id = id, rect = RectI(x.toInt(), y.toInt(), (width ?: 0.0).toInt(), 0), text = content,
    fontSizeMm = 0.0, color = "#000000FF",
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
        "\"toolbarSize\":\"$toolbarSize\",\"toolbarAutoHide\":$toolbarAutoHide}"

