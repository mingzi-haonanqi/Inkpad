// 砚 Inkpad · 主界面 ViewModel
//
// 把真实数据（Room/DAL）以 StateFlow 暴露给 Compose 界面。
// 界面层不再持有硬编码示例数据，全部来自 NotebookRepository / PageRepository /
// SearchRepository / SettingsRepository。

package com.inkpad.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.inkpad.contract.NotebookDTO
import com.inkpad.contract.PageMetaDTO
import com.inkpad.contract.PageOf
import com.inkpad.contract.PaperTemplate
import com.inkpad.contract.PageLayoutDTO
import com.inkpad.contract.BackgroundDTO
import com.inkpad.contract.SearchHitDTO
import com.inkpad.contract.SettingsDTO
import com.inkpad.contract.StrokeDTO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 主界面 UI 状态。 */
data class InkpadUiState(
    val notebooks: List<NotebookDTO> = emptyList(),
    val currentNotebookId: String? = null,
    val pages: List<PageMetaDTO> = emptyList(),
    val currentPageIndex: Int = 0,        // 当前页在 pages 中的下标（0-based）
    val searchQuery: String = "",
    val searchHits: List<SearchHitDTO> = emptyList(),
    val settings: SettingsDTO = SettingsDTO.defaults(),
    val loading: Boolean = true,
    val importedPdfUri: String? = null,
    // 当前笔选择（记住上次使用，跨界面切换保留）
    val brushTool: String = "pen",
    val brushColorHex: String = "#16181DFF",
    val brushWidthIndex: Int = 1,
)

class InkpadViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(InkpadUiState())
    val uiState: StateFlow<InkpadUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    /** 全量刷新：笔记本 → 选中首本 → 其页面 → 设置。 */
    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loading = true)
            val notebooks = container.notebookRepository.listNotebooks()
            val settings = container.settingsRepository.observeSettings()

            // 首次启动若无笔记本，则创建一本默认笔记本，保证书写页有真实载体
            val nbList = if (notebooks.isEmpty()) {
                listOf(container.notebookRepository.createNotebook("我的笔记本"))
            } else {
                notebooks
            }
            val first = nbList.first()
            val pages = container.pageRepository.listPages(first.id, null).items

            // 若无页面，则创建首页（A4 方格纸）
            val pageList = if (pages.isEmpty()) {
                listOf(
                    container.pageRepository.createPage(
                        first.id,
                        PageLayoutDTO(
                            widthMm = 210.0, heightMm = 297.0,
                            template = PaperTemplate.GRID,
                            background = BackgroundDTO(kind = "none"),
                        ),
                    )
                )
            } else {
                pages
            }

            _uiState.value = InkpadUiState(
                notebooks = nbList,
                currentNotebookId = first.id,
                pages = pageList,
                currentPageIndex = 0,
                settings = settings,
                loading = false,
            )
        }
    }

    /** 打开某笔记本，加载其页面。 */
    fun openNotebook(notebookId: String) {
        viewModelScope.launch {
            val pages = container.pageRepository.listPages(notebookId, null).items
            _uiState.value = _uiState.value.copy(
                currentNotebookId = notebookId,
                pages = pages,
                currentPageIndex = 0,
            )
        }
    }

    /** 翻页。 */
    fun goToPage(index: Int) {
        val pages = _uiState.value.pages
        if (pages.isEmpty()) return
        val clamped = index.coerceIn(0, pages.lastIndex)
        _uiState.value = _uiState.value.copy(currentPageIndex = clamped)
    }

    fun nextPage() = goToPage(_uiState.value.currentPageIndex + 1)
    fun prevPage() = goToPage(_uiState.value.currentPageIndex - 1)

    /** 新建笔记本。 */
    fun createNotebook(title: String) {
        viewModelScope.launch {
            container.notebookRepository.createNotebook(title)
            refresh()
        }
    }

    /** 导入 PDF 作为当前页背景。
     *  当前里程碑仅记录 Uri（PDF 逐页渲染属后续里程碑，背景仍为纸张纹理）。
     *  此处保存到内存状态，供后续接入 PDF 渲染层时使用。 */
    fun importPdfAsBackground(uri: String) {
        _uiState.value = _uiState.value.copy(importedPdfUri = uri)
    }

    /** 记住当前笔型选择（跨界面切换保留）。 */
    fun setBrushTool(tool: String) {
        _uiState.value = _uiState.value.copy(brushTool = tool)
    }

    /** 记住当前笔颜色（#RRGGBBAA）。 */
    fun setBrushColor(hex: String) {
        _uiState.value = _uiState.value.copy(brushColorHex = hex)
    }

    /** 记住当前笔宽档位（0..4）。 */
    fun setBrushWidthIndex(index: Int) {
        _uiState.value = _uiState.value.copy(brushWidthIndex = index)
    }

    /** 搜索（双通道合并，元数据优先由仓库层处理）。 */
    fun search(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
        if (query.isBlank()) {
            _uiState.value = _uiState.value.copy(searchHits = emptyList())
            return
        }
        viewModelScope.launch {
            val result: PageOf<SearchHitDTO> = container.searchRepository.search(
                query = query,
                scope = "library",
                filters = emptyMap(),
            )
            _uiState.value = _uiState.value.copy(searchHits = result.items)
        }
    }

    /** 更新设置（patch 非空字段）。 */
    fun updateSettings(patch: com.inkpad.contract.SettingsPatch) {
        viewModelScope.launch {
            val next = container.settingsRepository.updateSettings(patch)
            _uiState.value = _uiState.value.copy(settings = next)
        }
    }

    // ---- 笔迹渲染（渲染模块接入） ----

    /** 当前页 id（无页面时为 null）。 */
    val currentPageId: String?
        get() = _uiState.value.pages.getOrNull(_uiState.value.currentPageIndex)?.id

    /** 当前页 revision（落库乐观锁用）。 */
    val currentPageRevision: Int
        get() = _uiState.value.pages.getOrNull(_uiState.value.currentPageIndex)?.revision ?: 0

    /** 加载当前页全部笔迹（渲染层启动时调用，分块解码合并）。 */
    suspend fun loadStrokes(): List<StrokeDTO> {
        val pageId = currentPageId ?: return emptyList()
        val all = mutableListOf<StrokeDTO>()
        var chunk = 0
        while (true) {
            val part = container.pageRepository.loadStrokes(pageId, chunk)
            if (part.isEmpty()) break
            all.addAll(part)
            chunk++
        }
        return all
    }

    /** 保存一批笔迹（抬笔后落库），成功后更新内存中的页面 revision。 */
    fun saveStrokes(strokes: List<StrokeDTO>, onDone: (Int) -> Unit = {}) {
        val pageId = currentPageId ?: return
        val expected = currentPageRevision
        viewModelScope.launch {
            try {
                val result = container.pageRepository.saveStrokes(pageId, strokes, expected)
                updateRevision(result.revision)
                onDone(result.revision)
            } catch (e: Throwable) {
                // 落库失败不回退已上屏笔迹（渲染层约束），仅丢弃本次
            }
        }
    }

    /** 删除一批笔迹（橡皮擦除），成功后更新 revision。 */
    fun deleteStrokes(strokeIds: List<String>, onDone: () -> Unit = {}) {
        val pageId = currentPageId ?: return
        val expected = currentPageRevision
        viewModelScope.launch {
            try {
                val result = container.pageRepository.deleteStrokes(pageId, strokeIds, expected)
                updateRevision(result.revision)
                onDone()
            } catch (e: Throwable) {
                // 删除失败静默，等下次重载对齐
            }
        }
    }

    /** 替换一条笔迹（橡皮局部擦除：删除旧笔迹 + 写入残留片段）。 */
    fun replaceStroke(oldStrokeId: String, newStroke: StrokeDTO, onDone: () -> Unit = {}) {
        val pageId = currentPageId ?: return
        val expected = currentPageRevision
        viewModelScope.launch {
            try {
                val result = container.pageRepository.replaceStroke(pageId, oldStrokeId, newStroke, expected)
                updateRevision(result.revision)
                onDone()
            } catch (e: Throwable) {
                // 替换失败静默，等下次重载对齐
            }
        }
    }

    private fun updateRevision(revision: Int) {
        val pages = _uiState.value.pages.toMutableList()
        val idx = _uiState.value.currentPageIndex
        if (idx in pages.indices) {
            pages[idx] = pages[idx].copy(revision = revision)
            _uiState.value = _uiState.value.copy(pages = pages)
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    InkpadViewModel(container) as T
            }
    }
}
