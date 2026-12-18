package com.inkpad.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.inkpad.app.ui.screens.CanvasScreen
import com.inkpad.app.ui.screens.LibraryDrawer
import com.inkpad.app.ui.screens.SearchOverlay
import com.inkpad.app.ui.screens.SettingsScreen
import com.inkpad.app.ui.theme.InkpadTheme

/**
 * 砚 Inkpad · 主 Activity。
 *
 * 接入 Jetpack Compose + Room(DAL)，渲染四大界面。
 * 启动默认进入「库」（选择笔记本），而非直接进上次笔记。
 */
class MainActivity : ComponentActivity() {

    private val container by lazy { AppContainer(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            InkpadTheme {
                InkpadApp(viewModel(factory = InkpadViewModel.factory(container)))
            }
        }
    }
}

/** 界面状态。 */
private enum class Screen { LIBRARY, CANVAS, SEARCH, SETTINGS }

@Composable
fun InkpadApp(viewModel: InkpadViewModel) {
    // 启动默认进入库，选择笔记本后再进入画布（问题 7）
    var screen by remember { mutableStateOf(Screen.LIBRARY) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // 当前笔记本标题
    val currentNotebook = uiState.notebooks.firstOrNull { it.id == uiState.currentNotebookId }
    val notebookTitle = currentNotebook?.title ?: "砚 Inkpad"

    // 当前页
    val currentPage = uiState.pages.getOrNull(uiState.currentPageIndex)

    // 导入 PDF：系统文件选择器（问题 6），选中后落为当前页背景
    val pdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importPdfAsBackground(uri.toString())
        }
    }

    when (screen) {
        Screen.LIBRARY -> {
            LibraryDrawer(
                notebooks = uiState.notebooks,
                onClose = {
                    if (uiState.currentNotebookId != null) screen = Screen.CANVAS
                },
                onNotebookClick = { nb ->
                    viewModel.openNotebook(nb.id)
                    screen = Screen.CANVAS
                },
                onCreateNotebook = { title ->
                    viewModel.createNotebook(title)
                },
            )
        }
        Screen.CANVAS -> {
            CanvasScreen(
                viewModel = viewModel,
                notebookTitle = notebookTitle,
                pageIndex = uiState.currentPageIndex + 1,
                pageCount = uiState.pages.size.coerceAtLeast(1),
                onPrevPage = { viewModel.prevPage() },
                onNextPage = { viewModel.nextPage() },
                onOpenLibrary = { screen = Screen.LIBRARY },
                onOpenSearch = { screen = Screen.SEARCH },
                onOpenSettings = { screen = Screen.SETTINGS },
                onImportPdf = { pdfLauncher.launch(arrayOf("application/pdf")) },
            )
        }
        Screen.SEARCH -> {
            SearchOverlay(
                query = uiState.searchQuery,
                hits = uiState.searchHits,
                onQueryChange = { viewModel.search(it) },
                onClose = { screen = Screen.CANVAS },
            )
        }
        Screen.SETTINGS -> {
            SettingsScreen(
                settings = uiState.settings,
                onSettingsChange = { viewModel.updateSettings(it) },
                onBack = { screen = Screen.CANVAS },
            )
        }
    }
}
