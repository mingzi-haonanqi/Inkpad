package com.inkpad.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.inkpad.app.R
import com.inkpad.app.InkpadViewModel
import com.inkpad.app.ui.components.InkCanvas
import com.inkpad.app.ui.components.InkCanvasConfig
import com.inkpad.app.ui.components.PaperBackground
import com.inkpad.app.ui.components.PaperTemplate
import com.inkpad.app.ui.theme.InkLight
import com.inkpad.app.ui.theme.InkPaletteFull
import com.inkpad.app.ui.theme.LineLight
import com.inkpad.app.ui.theme.MutedLight
import com.inkpad.app.ui.theme.PaperLight
import com.inkpad.app.ui.theme.PrimaryLight
import com.inkpad.app.ui.theme.SurfaceLight
import com.inkpad.contract.StrokeTool

/** 笔型（对应 canvas/BrushTool.kt 与 contract/StrokeTool）。 */
enum class BrushType(val label: String, val resId: Int, val tool: StrokeTool) {
    PEN("钢笔", R.drawable.ic_brush_pen, StrokeTool.PEN),
    PENCIL("铅笔", R.drawable.ic_brush_pencil, StrokeTool.PENCIL),
    HIGHLIGHTER("荧光笔", R.drawable.ic_brush_highlighter, StrokeTool.HIGHLIGHTER),
    LASER("激光笔", R.drawable.ic_brush_laser, StrokeTool.LASER),
}

/** 笔宽档位（mm 值与 canvas/StrokeWidth.STROKE_WIDTHS_MM 对齐）。 */
private val STROKE_WIDTHS_MM = listOf(0.5, 1.0, 1.8, 3.0, 5.0)

/** 书写页 —— 一等公民（使用占比 90%）。 */
@Composable
fun CanvasScreen(
    viewModel: InkpadViewModel,
    notebookTitle: String,
    pageIndex: Int,
    pageCount: Int,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onOpenLibrary: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onImportPdf: () -> Unit = {},
) {
    var paper by remember { mutableStateOf(PaperTemplate.GRID) }
    var selectedBrush by remember { mutableStateOf(BrushType.PEN) }
    var selectedColor by remember { mutableStateOf(InkPaletteFull.first()) }
    var selectedWidth by remember { mutableStateOf(2) }  // 0..4 档
    var eraserSize by remember { mutableStateOf(2) }     // 0..4 档
    var eraserActive by remember { mutableStateOf(false) }  // 橡皮是否为当前工具
    var lassoActive by remember { mutableStateOf(false) }   // 套索是否为当前工具
    var showPenPanel by remember { mutableStateOf(false) }
    var showEraserPanel by remember { mutableStateOf(false) }
    var showStrokePanel by remember { mutableStateOf(false) }

    // 从 ViewModel 恢复上次的笔选择（问题 5：默认使用上一次的笔）
    val uiState = viewModel.uiState.collectAsStateWithLifecycle().value
    LaunchedEffect(Unit) {
        selectedBrush = BrushType.entries.firstOrNull { it.tool.name.lowercase() == uiState.brushTool } ?: BrushType.PEN
        selectedColor = parseHexColor(uiState.brushColorHex) ?: InkPaletteFull.first()
        selectedWidth = uiState.brushWidthIndex.coerceIn(0, 4)
    }

    // 当前书写参数（传给 InkCanvas）。橡皮激活时 tool 用 ERASER。
    val activeTool = when {
        eraserActive -> StrokeTool.ERASER
        lassoActive -> selectedBrush.tool  // 套索暂用笔型占位，选中后画布交互待接
        else -> selectedBrush.tool
    }
    val canvasConfig = InkCanvasConfig(
        tool = activeTool,
        color = selectedColor,
        baseWidthMm = STROKE_WIDTHS_MM[selectedWidth],
        eraserSizeLevel = eraserSize,
    )

    // 收起所有面板
    fun dismissPanels() {
        showPenPanel = false
        showEraserPanel = false
        showStrokePanel = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 纸张背景
        PaperBackground(
            template = paper,
            modifier = Modifier.fillMaxSize(),
        )

        // 手写画布（已有笔迹 + 实时书写 + 落库 + 橡皮）
        InkCanvas(
            viewModel = viewModel,
            config = canvasConfig,
            modifier = Modifier.fillMaxSize(),
        )

        // 点击纸面空白处收回展开的面板（仅面板展开时拦截）
        if (showPenPanel || showEraserPanel || showStrokePanel) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { dismissPanels() },
            )
        }

        // 顶部信息条
        TopBar(
            title = notebookTitle,
            onBack = onOpenLibrary,
            onSearch = onOpenSearch,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // 左上：撤销 / 重做
        UndoRedoCluster(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 14.dp, top = 52.dp),
        )

        // 右上：翻页器
        PagePager(
            page = pageIndex,
            total = pageCount,
            onPrev = onPrevPage,
            onNext = onNextPage,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 14.dp, top = 52.dp),
        )

        // 底部居中：胶囊工具栏
        ToolCapsule(
            selectedBrush = selectedBrush,
            eraserActive = eraserActive,
            lassoActive = lassoActive,
            onBrushSelect = { brush ->
                selectedBrush = brush
                eraserActive = false
                lassoActive = false
                viewModel.setBrushTool(brush.tool.name.lowercase())
                showPenPanel = false
                showEraserPanel = false
            },
            onPenClick = {
                eraserActive = false
                lassoActive = false
                showPenPanel = !showPenPanel
                showEraserPanel = false
                showStrokePanel = false
            },
            onEraserClick = {
                // 点击橡皮：切换为橡皮工具；再次点击收起橡皮面板
                lassoActive = false
                if (eraserActive) {
                    showEraserPanel = !showEraserPanel
                } else {
                    eraserActive = true
                    showEraserPanel = false
                }
                showPenPanel = false
                showStrokePanel = false
            },
            onLassoClick = {
                // 套索：切换为选区模式（选区逻辑属后续里程碑，先给出选中态反馈）
                eraserActive = false
                lassoActive = !lassoActive
                showPenPanel = false
                showEraserPanel = false
                showStrokePanel = false
            },
            onInsertClick = { onImportPdf() },
            onMoreClick = { onOpenSettings() },
            onStrokeClick = {
                eraserActive = false
                lassoActive = false
                showStrokePanel = !showStrokePanel
                showPenPanel = false
                showEraserPanel = false
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // 笔种类面板（覆盖式）
        if (showPenPanel) {
            PenPanel(
                selected = selectedBrush,
                onSelect = { brush ->
                    selectedBrush = brush
                    eraserActive = false
                    lassoActive = false
                    viewModel.setBrushTool(brush.tool.name.lowercase())
                    showPenPanel = false
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // 橡皮面板（覆盖式）
        if (showEraserPanel) {
            EraserPanel(
                selectedSize = eraserSize,
                onSelect = {
                    eraserSize = it
                    eraserActive = true
                    showEraserPanel = false
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // 笔宽 + 色板参数面板（覆盖式）
        if (showStrokePanel) {
            StrokePanel(
                selectedWidth = selectedWidth,
                selectedColor = selectedColor,
                onWidthSelect = {
                    selectedWidth = it
                    viewModel.setBrushWidthIndex(it)
                },
                onColorSelect = {
                    selectedColor = it
                    viewModel.setBrushColor(toHexColor(it))
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** 顶部信息条：返回 + 标题 + 搜索。 */
@Composable
private fun TopBar(
    title: String,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(PaperLight.copy(alpha = 0.9f))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 返回
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.ic_back),
            contentDescription = "返回",
            tint = InkLight,
            modifier = Modifier
                .size(20.dp)
                .clickable { onBack() },
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = InkLight,
        )
        Spacer(Modifier.weight(1f))
        // 搜索入口
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.ic_search),
            contentDescription = "搜索",
            tint = InkLight,
            modifier = Modifier
                .size(20.dp)
                .clickable { onSearch() },
        )
    }
}

/** 撤销 / 重做簇（左上角横排）。 */
@Composable
private fun UndoRedoCluster(modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FloatingIconButton(iconRes = R.drawable.ic_undo, tint = InkLight)
        FloatingIconButton(iconRes = R.drawable.ic_redo, tint = MutedLight)
    }
}

/** 翻页器（‹ 页码 ›）。 */
@Composable
private fun PagePager(
    page: Int,
    total: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        FloatingIconButton(iconRes = R.drawable.ic_chevron_left, tint = InkLight, size = 34.dp, onClick = onPrev)
        Text(
            text = "$page / $total",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = InkLight,
            modifier = Modifier
                .clip(RoundedCornerShape(11.dp))
                .background(Color.White.copy(alpha = 0.9f))
                .border(1.dp, LineLight, RoundedCornerShape(11.dp))
                .padding(horizontal = 11.dp, vertical = 7.dp),
        )
        FloatingIconButton(iconRes = R.drawable.ic_chevron_right, tint = InkLight, size = 34.dp, onClick = onNext)
    }
}

/** 胶囊工具栏（底部居中）。 */
@Composable
private fun ToolCapsule(
    selectedBrush: BrushType,
    eraserActive: Boolean,
    lassoActive: Boolean,
    onBrushSelect: (BrushType) -> Unit,
    onPenClick: () -> Unit,
    onEraserClick: () -> Unit,
    onLassoClick: () -> Unit,
    onInsertClick: () -> Unit,
    onMoreClick: () -> Unit,
    onStrokeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .padding(bottom = 18.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.92f))
            .border(1.dp, LineLight, RoundedCornerShape(18.dp))
            .padding(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 当前笔（选中态墨底反白）
        ToolButton(
            iconRes = selectedBrush.resId,
            selected = !eraserActive && !lassoActive,
            onClick = onPenClick,
        )
        // 橡皮（选中态墨底反白）
        ToolButton(
            iconRes = R.drawable.ic_eraser,
            selected = eraserActive,
            onClick = onEraserClick,
        )
        // 套索（选中态墨底反白）
        ToolButton(
            iconRes = R.drawable.ic_lasso,
            selected = lassoActive,
            onClick = onLassoClick,
        )
        // 插入
        ToolButton(
            iconRes = R.drawable.ic_insert,
            selected = false,
            onClick = onInsertClick,
        )
        // 分隔线
        Spacer(Modifier.width(1.dp).height(20.dp).background(LineLight))
        Spacer(Modifier.width(3.dp))
        // 笔宽 + 色板（用主色圆点标识，点击展开参数面板）
        ToolButton(
            iconRes = R.drawable.ic_color_dot,
            selected = false,
            onClick = onStrokeClick,
        )
        Spacer(Modifier.width(3.dp))
        // 更多
        ToolButton(
            iconRes = R.drawable.ic_more,
            selected = false,
            onClick = onMoreClick,
        )
    }
}

/** 工具栏按钮。 */
@Composable
private fun ToolButton(
    iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) InkLight else Color.Transparent
    val tint = if (selected) Color.White else InkLight
    Icon(
        imageVector = ImageVector.vectorResource(iconRes),
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(bg)
            .clickable { onClick() }
            .padding(9.dp),
    )
}

/** 笔种类面板（覆盖式）。 */
@Composable
private fun PenPanel(
    selected: BrushType,
    onSelect: (BrushType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Color.White)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BrushType.entries.forEach { brush ->
            val isActive = brush == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(PaperLight)
                    .border(
                        width = if (isActive) 1.5.dp else 1.dp,
                        color = if (isActive) PrimaryLight else LineLight,
                        shape = RoundedCornerShape(14.dp),
                    )
                    .clickable { onSelect(brush) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 笔图标
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isActive) PrimaryLight else SurfaceLight),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = ImageVector.vectorResource(brush.resId),
                        contentDescription = brush.label,
                        tint = if (isActive) Color.White else InkLight,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    text = brush.label,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkLight,
                )
                Spacer(Modifier.weight(1f))
                if (isActive) {
                    Text(text = "✓", fontSize = 18.sp, color = PrimaryLight, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 橡皮面板（仅尺寸档位）。 */
@Composable
private fun EraserPanel(
    selectedSize: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sizes = listOf(16, 24, 34, 44, 56)
    val labels = listOf("细", "小", "标准", "大", "超大")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Color.White)
            .padding(20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        sizes.forEachIndexed { index, size ->
            val isActive = index == selectedSize
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(size.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isActive) Color.White else Color(0xFFF6F4EE))
                        .border(
                            width = 1.5.dp,
                            color = if (isActive) PrimaryLight else LineLight,
                            shape = RoundedCornerShape(6.dp),
                        )
                        .clickable { onSelect(index) },
                )
                Spacer(Modifier.height(8.dp))
                Text(text = labels[index], fontSize = 11.sp, color = MutedLight)
            }
        }
    }
}

/** 笔宽 + 色板参数面板（覆盖式）。 */
@Composable
private fun StrokePanel(
    selectedWidth: Int,
    selectedColor: Color,
    onWidthSelect: (Int) -> Unit,
    onColorSelect: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Color.White)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 笔宽（直径递增圆点）
        Column {
            Text("笔宽", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MutedLight)
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val dotSizes = listOf(8, 12, 16, 21, 26)
                STROKE_WIDTHS_MM.forEachIndexed { index, mm ->
                    val isActive = index == selectedWidth
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive) SurfaceLight else Color.Transparent)
                                .border(
                                    width = if (isActive) 1.5.dp else 0.dp,
                                    color = if (isActive) PrimaryLight else Color.Transparent,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable { onWidthSelect(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(dotSizes[index].dp)
                                    .clip(CircleShape)
                                    .background(selectedColor),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${mm}mm",
                            fontSize = 10.sp,
                            color = if (isActive) InkLight else MutedLight,
                            fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        // 分隔线
        Box(Modifier.fillMaxWidth().height(1.dp).background(LineLight))

        // 12 色板（圆形色盘）
        Column {
            Text("颜色", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MutedLight)
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                InkPaletteFull.take(6).forEach { color ->
                    ColorDot(
                        color = color,
                        selected = color == selectedColor,
                        onClick = { onColorSelect(color) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                InkPaletteFull.drop(6).forEach { color ->
                    ColorDot(
                        color = color,
                        selected = color == selectedColor,
                        onClick = { onColorSelect(color) },
                    )
                }
            }
        }
    }
}

/** 单个色点（圆形色盘，选中态描边 + 内环）。 */
@Composable
private fun ColorDot(
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) PrimaryLight else LineLight,
                shape = CircleShape,
            )
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(color)
                .then(
                    if (color == Color.White) {
                        Modifier.border(1.dp, LineLight, CircleShape)
                    } else {
                        Modifier
                    }
                ),
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (color == Color.White) PrimaryLight else Color.White),
            )
        }
    }
}

/** 悬浮图标按钮（撤销/翻页用）。 */
@Composable
private fun FloatingIconButton(
    iconRes: Int,
    tint: Color,
    size: Dp = 38.dp,
    onClick: () -> Unit = {},
) {
    Icon(
        imageVector = ImageVector.vectorResource(iconRes),
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(13.dp))
            .background(Color.White.copy(alpha = 0.9f))
            .border(1.dp, LineLight, RoundedCornerShape(13.dp))
            .clickable { onClick() }
            .padding(9.dp),
    )
}

/** 解析 #RRGGBBAA 颜色（与 InkCanvas.parseColor 语义一致）。 */
private fun parseHexColor(hex: String): Color? {
    val s = hex.removePrefix("#")
    if (s.length < 6) return null
    val r = s.substring(0, 2).toIntOrNull(16) ?: return null
    val g = s.substring(2, 4).toIntOrNull(16) ?: return null
    val b = s.substring(4, 6).toIntOrNull(16) ?: return null
    val a = if (s.length >= 8) s.substring(6, 8).toIntOrNull(16) ?: 255 else 255
    return Color(android.graphics.Color.argb(a, r, g, b))
}

/** Compose Color → #RRGGBBAA 字符串。 */
private fun toHexColor(color: Color): String {
    val argb = color.toArgb()
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    val a = (argb shr 24) and 0xFF
    return "#%02X%02X%02X%02X".format(r, g, b, a)
}
