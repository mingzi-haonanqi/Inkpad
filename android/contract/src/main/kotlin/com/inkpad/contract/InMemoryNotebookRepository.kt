// 砚 Inkpad · InMemoryNotebookRepository（Kotlin）
// 契约 4.1 的假实现，供前端在无数据库环境下独立开发（契约九）。
// 仅内存存储，不落盘；本实现不包含任何数据库/文件 API，满足 D3。

package com.inkpad.contract

/** 内存版 NotebookRepository 假实现。 */
class InMemoryNotebookRepository : NotebookRepository {

    private val notebooks = LinkedHashMap<String, NotebookDTO>()
    private val sections = LinkedHashMap<String, MutableList<SectionDTO>>()
    // 软删除墓碑：deleted 集合记录已删除的 notebook，restore 从中恢复
    private val deleted = LinkedHashMap<String, NotebookDTO>()

    override suspend fun observeNotebooks(): List<NotebookDTO> = sorted()

    override suspend fun listNotebooks(): List<NotebookDTO> = sorted()

    override suspend fun createNotebook(title: String): NotebookDTO {
        val idx = notebooks.size
        val nb = NotebookDTO(
            id = "nb-${idx + 1}",
            title = title.ifBlank { "未命名笔记本" },
            sortIndex = idx,
        )
        notebooks[nb.id] = nb
        return nb
    }

    override suspend fun renameNotebook(id: String, title: String): NotebookDTO {
        val nb = notebooks[id] ?: throw DomainError.NotFound("notebook", id)
        val updated = nb.copy(title = title.ifBlank { "未命名笔记本" })
        notebooks[id] = updated
        return updated
    }

    override suspend fun reorderNotebooks(orderedIds: List<String>) {
        orderedIds.forEachIndexed { i, id ->
            notebooks[id]?.let { nb -> notebooks[id] = nb.copy(sortIndex = i) }
        }
    }

    override suspend fun deleteNotebook(id: String) {
        val nb = notebooks.remove(id) ?: return
        deleted[id] = nb
    }

    override suspend fun restoreNotebook(id: String): NotebookDTO {
        val nb = deleted.remove(id) ?: throw DomainError.NotFound("notebook", id)
        notebooks[id] = nb
        return nb
    }

    override suspend fun listSections(notebookId: String): List<SectionDTO> {
        return (sections[notebookId] ?: emptyList()).sortedBy { it.sortIndex }
    }

    override suspend fun createSection(notebookId: String, title: String): SectionDTO {
        val list = sections.getOrPut(notebookId) { mutableListOf() }
        val sec = SectionDTO(
            id = "sec-${list.size + 1}", notebookId = notebookId,
            title = title.ifBlank { "未命名分区" },
            sortIndex = (list.maxOfOrNull { it.sortIndex } ?: -1) + 1,
        )
        list.add(sec)
        return sec
    }

    override suspend fun deleteSection(id: String) {
        sections.values.forEach { it.removeAll { sec -> sec.id == id } }
    }

    private fun sorted(): List<NotebookDTO> = notebooks.values.sortedBy { it.sortIndex }

    /** 测试辅助：预置笔记本。 */
    fun seedNotebook(nb: NotebookDTO) {
        notebooks[nb.id] = nb
    }

    /** 测试辅助：预置分区。 */
    fun seedSection(sec: SectionDTO) {
        sections.getOrPut(sec.notebookId) { mutableListOf() }.add(sec)
    }
}
