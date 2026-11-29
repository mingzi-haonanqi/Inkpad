// 砚 Inkpad · InMemoryFake（Kotlin）
// 契约 4.2 的假实现，供前端在无数据库环境下独立开发（契约九）。
// 仅内存存储，不落盘；saveStrokes 校验 expectedRevision 并维护 revision 递增。
// 本实现不包含任何数据库/文件 API，满足 D3。

package com.inkpad.contract

/** 内存版 PageRepository 假实现，供前端独立开发与契约测试。 */
class InMemoryPageRepository : PageRepository {

    private val pages = LinkedHashMap<String, PageMetaDTO>()
    private val strokes = LinkedHashMap<String, MutableList<StrokeDTO>>()
    private val revisions = HashMap<String, Int>()
    private val textBlocks = LinkedHashMap<String, MutableList<TextBlockDTO>>()
    private val deletedPages = LinkedHashMap<String, PageMetaDTO>()

    override suspend fun listPages(
        notebookId: String,
        cursor: String?,
        limit: Int,
    ): PageOf<PageMetaDTO> {
        val items = pages.values
            .filter { it.notebookId == notebookId }
            .sortedBy { it.id }
        return PageOf(items.take(limit), null)
    }

    override suspend fun createPage(notebookId: String, layout: PageLayoutDTO, sectionId: String?): PageMetaDTO {
        val id = "p-${pages.size + 1}"
        val meta = PageMetaDTO(id = id, notebookId = notebookId, title = "页面", revision = 0, layout = layout)
        pages[id] = meta
        return meta
    }

    override suspend fun reorderPages(notebookId: String, orderedIds: List<String>) {
        // 内存假实现按插入顺序排序，无需真实重排；保留顺序语义即可
    }

    override suspend fun movePage(pageId: String, targetNotebookId: String, index: Int): PageMetaDTO {
        val meta = pages[pageId] ?: throw DomainError.NotFound("page", pageId)
        val moved = meta.copy(notebookId = targetNotebookId)
        pages[pageId] = moved
        return moved
    }

    override suspend fun deletePage(pageId: String) {
        val meta = pages[pageId] ?: throw DomainError.NotFound("page", pageId)
        deletedPages[pageId] = meta
        pages.remove(pageId)
    }

    override suspend fun restorePage(pageId: String): PageMetaDTO {
        val meta = deletedPages.remove(pageId) ?: throw DomainError.NotFound("page", pageId)
        pages[pageId] = meta
        return meta
    }

    override suspend fun loadStrokes(pageId: String, chunkIndex: Int): List<StrokeDTO> {
        val all = strokes[pageId] ?: return emptyList()
        val start = chunkIndex * 512
        if (start >= all.size) return emptyList()
        val end = minOf(start + 512, all.size)
        return all.subList(start, end)
    }

    override suspend fun saveStrokes(
        pageId: String,
        strokes: List<StrokeDTO>,
        expectedRevision: Int,
    ): SaveResult {
        val current = revisions[pageId] ?: 0
        if (current != expectedRevision) {
            throw DomainError.Conflict(
                ConflictReason.REVISION_MISMATCH,
                "expected $expectedRevision, actual $current",
            )
        }
        val existing = this.strokes.getOrPut(pageId) { mutableListOf() }
        existing.addAll(strokes)
        val next = current + 1
        revisions[pageId] = next
        // affectedChunks = 传输块号列表（≤512 笔/块），与 DAL 真实实现语义一致
        return SaveResult(next, transferChunkNos(existing.size))
    }

    override suspend fun deleteStrokes(
        pageId: String,
        strokeIds: List<String>,
        expectedRevision: Int,
    ): SaveResult {
        val current = revisions[pageId] ?: 0
        if (current != expectedRevision) {
            throw DomainError.Conflict(
                ConflictReason.REVISION_MISMATCH,
                "expected $expectedRevision, actual $current",
            )
        }
        val existing = this.strokes[pageId] ?: return SaveResult(current, emptyList())
        val toRemove = strokeIds.toHashSet()
        val kept = existing.filter { it.id !in toRemove }
        strokes[pageId] = kept.toMutableList()
        val next = current + 1
        revisions[pageId] = next
        return SaveResult(next, transferChunkNos(kept.size))
    }

    /** 传输块号 = [0, ceil(n/512))，与 StrokeStorage.transferChunkCount 对齐。 */
    private fun transferChunkNos(strokeCount: Int): List<Int> {
        if (strokeCount <= 0) return emptyList()
        return (0 until ((strokeCount + 511) / 512)).toList()
    }

    override suspend fun updatePageMeta(pageId: String, patch: PageMetaPatch): PageMetaDTO {
        val meta = pages[pageId] ?: throw DomainError.NotFound("page", pageId)
        val updated = meta.copy(
            title = patch.title ?: meta.title,
            layout = meta.layout.copy(
                template = patch.template ?: meta.layout.template,
            ),
        )
        pages[pageId] = updated
        return updated
    }

    override suspend fun backgroundUrl(pageId: String): String? {
        val meta = pages[pageId] ?: return null
        return meta.layout.background.assetUrl
    }

    override suspend fun loadPage(pageId: String): PageContentDTO {
        val meta = pages[pageId] ?: throw DomainError.NotFound("page", pageId)
        val blocks = textBlocks[pageId] ?: emptyList()
        val strokeCount = strokes[pageId]?.size ?: 0
        val chunkCount = (strokeCount + 511) / 512
        return PageContentDTO(meta, chunkCount, blocks.toList())
    }

    override suspend fun listTextBlocks(pageId: String): List<TextBlockDTO> {
        return (textBlocks[pageId] ?: emptyList()).toList()
    }

    override suspend fun upsertTextBlock(pageId: String, block: TextBlockDTO): TextBlockDTO {
        val list = textBlocks.getOrPut(pageId) { mutableListOf() }
        val idx = list.indexOfFirst { it.id == block.id }
        if (idx >= 0) list[idx] = block else list.add(block)
        return block
    }

    override suspend fun deleteTextBlock(pageId: String, blockId: String) {
        textBlocks[pageId]?.removeAll { it.id == blockId }
    }

    /** 测试辅助：预置页面。 */
    fun seedPage(meta: PageMetaDTO) {
        pages[meta.id] = meta
    }
}
