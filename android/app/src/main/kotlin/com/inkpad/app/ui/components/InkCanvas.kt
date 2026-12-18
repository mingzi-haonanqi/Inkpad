// 砚 Inkpad · 手写画布渲染组件（Compose）
//
// 把「加载已有笔迹 → 绘制 → 采集输入 → 实时画 overlay → 抬笔落库」闭环打通。
// 附加：橡皮擦除（对象橡皮）、荧光笔虚化半透明、激光笔渐变。

package com.inkpad.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import com.inkpad.app.InkpadViewModel
import com.inkpad.canvas.BrushTool
import com.inkpad.canvas.CanvasPoint
import com.inkpad.canvas.Smoothing
import com.inkpad.canvas.strokeWidths
import com.inkpad.contract.PointBuffer
import com.inkpad.contract.RectI
import com.inkpad.contract.StrokeDTO
import com.inkpad.contract.StrokeTool
import kotlin.math.hypot
import kotlin.math.roundToInt

/** 当前书写参数（由书写页工具栏下发）。 */
data class InkCanvasConfig(
    val tool: StrokeTool = StrokeTool.PEN,
    val color: Color = Color(0xFF16181D),
    val baseWidthMm: Double = 1.0,
    val eraserSizeLevel: Int = 2,
)

/** 橡皮擦除半径（按档位，像素，供命中检测）。 */
private val ERASER_RADII = listOf(8f, 14f, 22f, 32f, 44f)

/**
 * 手写画布：负责已有笔迹的绘制 + 当前笔画的实时 overlay + 抬笔落库 + 橡皮擦除 + 画布平移。
 *
 * 手势约定：
 *  - 单指：书写（或橡皮擦除）
 *  - 双指：拖动平移画布（无限画布）
 *
 * @param viewModel 数据源（loadStrokes / saveStrokes / deleteStrokes）
 * @param config 当前笔型/颜色/笔宽（变化时即时生效）
 */
@Composable
fun InkCanvas(
    viewModel: InkpadViewModel,
    config: InkCanvasConfig,
    modifier: Modifier = Modifier,
) {
    // 已落库笔迹（页面加载时读入）
    val committedStrokes = remember { mutableStateListOf<StrokeDTO>() }
    // 当前正在书写的笔画（overlay，未落库）
    val activePoints = remember { mutableStateListOf<CanvasPoint>() }
    // 画布平移偏移（无限画布：双指拖动累积）
    val panOffset = remember { mutableStateOf(Offset.Zero) }

    // 页面切换时重新加载笔迹
    val pageId = viewModel.currentPageId
    LaunchedEffect(pageId) {
        committedStrokes.clear()
        activePoints.clear()
        panOffset.value = Offset.Zero
        val strokes = viewModel.loadStrokes()
        committedStrokes.addAll(strokes)
    }

    Canvas(
        modifier = modifier.pointerInput(pageId, config) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()

                // 判断是否为多指：第二根手指落下即进入平移模式
                var isPanning = false
                var panning = false

                if (config.tool == StrokeTool.ERASER) {
                    // 橡皮：单指拖动擦除
                    eraseAt(committedStrokes, viewModel, down.position, config, size.width.toInt(), size.height.toInt())
                } else {
                    val p = toCanvasPoint(down.position, size.width.toInt(), size.height.toInt(), panOffset.value)
                    activePoints.add(p)
                }

                while (true) {
                    val event = awaitPointerEvent()
                    val pointers = event.changes.filter { it.pressed }
                    val count = pointers.size

                    if (count >= 2) {
                        // 双指平移画布
                        if (!panning) {
                            panning = true
                            isPanning = true
                            // 进入平移前，放弃当前正在写的这笔（避免与平移混淆）
                            if (config.tool != StrokeTool.ERASER) {
                                activePoints.clear()
                            }
                        }
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        panOffset.value += pan
                        // 缩放暂不做（保持 100%），只做平移
                        event.changes.forEach { it.consume() }
                    } else if (count == 1) {
                        if (panning) {
                            // 双指平移结束回到单指：重置，等待新的书写
                            panning = false
                            isPanning = false
                        }
                        val change = event.changes.first()
                        if (change.positionChanged()) {
                            if (config.tool == StrokeTool.ERASER) {
                                eraseAt(committedStrokes, viewModel, change.position, config, size.width.toInt(), size.height.toInt())
                            } else {
                                val p = toCanvasPoint(change.position, size.width.toInt(), size.height.toInt(), panOffset.value)
                                if (p != activePoints.lastOrNull()) {
                                    activePoints.add(p)
                                }
                            }
                        }
                        change.consume()
                    } else {
                        // 所有手指抬起
                        if (config.tool != StrokeTool.ERASER && activePoints.isNotEmpty()) {
                            val committed = commitActiveStroke(viewModel, config, activePoints.toList())
                            if (committed != null) {
                                committedStrokes.add(committed)
                            }
                        }
                        activePoints.clear()
                        break
                    }
                }
            }
        },
    ) {
        // 1) 已落库笔迹（带平移偏移）
        committedStrokes.forEach { stroke ->
            drawStroke(stroke, panOffset.value)
        }

        // 2) 当前 overlay 笔画（带平移偏移）
        if (activePoints.size > 1) {
            drawActiveStroke(config, activePoints.toList(), panOffset.value)
        }
    }
}

/** 橡皮擦除：命中当前屏幕位置的笔迹，按擦除轨迹切分笔迹点，只删除被扫过的局部片段。 */
private fun eraseAt(
    committed: MutableList<StrokeDTO>,
    viewModel: InkpadViewModel,
    pos: Offset,
    config: InkCanvasConfig,
    canvasW: Int,
    canvasH: Int,
) {
    val radius = ERASER_RADII[config.eraserSizeLevel.coerceIn(0, ERASER_RADII.size - 1)]

    // 找被橡皮扫到的笔迹：点到轨迹距离 < 半径
    val hitIndex = committed.indexOfFirst { stroke ->
        val pts = com.inkpad.canvas.StrokeStorage.unpackPointBuffer(stroke.points.bytes)
        if (pts.size < 2) return@indexOfFirst false
        pts.zipWithNext().any { (a, b) ->
            val asx = a.x / 32767.0f * canvasW
            val asy = a.y / 32767.0f * canvasH
            val bsx = b.x / 32767.0f * canvasW
            val bsy = b.y / 32767.0f * canvasH
            distanceToSegment(pos, asx, asy, bsx, bsy) < radius
        }
    }
    if (hitIndex < 0) return
    val stroke = committed[hitIndex]

    // 标记每个点是否被橡皮扫到
    val pts = com.inkpad.canvas.StrokeStorage.unpackPointBuffer(stroke.points.bytes)
    val removed = BooleanArray(pts.size)
    for (i in pts.indices) {
        val px = pts[i].x / 32767.0f * canvasW
        val py = pts[i].y / 32767.0f * canvasH
        if (hypot(px - pos.x, py - pos.y) < radius) removed[i] = true
    }

    // 未被擦除的点若完全为空，则整笔删除
    val keepCount = removed.count { !it }
    if (keepCount == 0) {
        committed.removeAt(hitIndex)
        viewModel.deleteStrokes(listOf(stroke.id))
        return
    }

    // 把所有未擦除的点作为「残留笔迹」重新构造（只保留长度 ≥ 2 的连续片段）
    val keepPoints = pts.filterIndexed { i, _ -> !removed[i] }
    if (keepPoints.size < 2) {
        // 只剩孤立点，整笔删除
        committed.removeAt(hitIndex)
        viewModel.deleteStrokes(listOf(stroke.id))
        return
    }

    val newStroke = stroke.copy(
        points = PointBuffer(com.inkpad.canvas.StrokeStorage.packPointBuffer(keepPoints)),
    )
    committed[hitIndex] = newStroke
    viewModel.replaceStroke(stroke.id, newStroke)
}

/** 点到线段的最短距离（屏幕像素坐标）。 */
private fun distanceToSegment(p: Offset, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val len2 = dx * dx + dy * dy
    if (len2 == 0f) return hypot(p.x - ax, p.y - ay)
    var t = ((p.x - ax) * dx + (p.y - ay) * dy) / len2
    t = t.coerceIn(0f, 1f)
    return hypot(p.x - (ax + t * dx), p.y - (ay + t * dy))
}

/** 把屏幕坐标转为定点 CanvasPoint（0–32767，pressure 用速度模拟，dtMs 简化）。
 *  panOffset 为画布平移量，书写时从屏幕坐标减去平移得到页面坐标。 */
private fun toCanvasPoint(offset: Offset, width: Int, height: Int, panOffset: Offset): CanvasPoint {
    val x = ((offset.x - panOffset.x) / width * 32767.0).roundToInt().coerceIn(0, 32767)
    val y = ((offset.y - panOffset.y) / height * 32767.0).roundToInt().coerceIn(0, 32767)
    return CanvasPoint(x, y, pressure = 200, dtMs = 8)  // 压力暂用固定值，dt 约 120Hz
}

/** 抬笔落库。返回构造好的 StrokeDTO（用于本地即时渲染），激光笔/过短笔画返回 null。 */
private fun commitActiveStroke(
    viewModel: InkpadViewModel,
    config: InkCanvasConfig,
    points: List<CanvasPoint>,
): StrokeDTO? {
    if (points.size < 2) return null
    // 激光笔不落墨
    if (config.tool == StrokeTool.LASER) return null
    val smoothed = Smoothing.smooth(points)
    val dto = StrokeDTO(
        id = java.util.UUID.randomUUID().toString(),
        tool = config.tool,
        color = toContractColor(config.color),
        baseWidthMm = config.baseWidthMm,
        bbox = RectI(0, 0, 0, 0),
        points = PointBuffer(com.inkpad.canvas.StrokeStorage.packPointBuffer(smoothed)),
        createdAt = System.currentTimeMillis(),
    )
    viewModel.saveStrokes(listOf(dto))
    return dto
}

/** Compose Color → 契约 #RRGGBBAA 字符串（alpha 放末尾，与契约 StrokeDTO.color 对齐）。 */
private fun toContractColor(color: Color): String {
    val argb = color.toArgb()
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    val a = (argb shr 24) and 0xFF
    return "#%02X%02X%02X%02X".format(r, g, b, a)
}

/** 绘制一条已落库笔迹（按 tool 分派宽度/颜色），带画布平移偏移。 */
private fun DrawScope.drawStroke(stroke: StrokeDTO, panOffset: Offset) {
    val color = parseColor(stroke.color)
    val tool = stroke.tool
    val points = com.inkpad.canvas.StrokeStorage.unpackPointBuffer(stroke.points.bytes)
    if (points.size < 2) return
    val widths = strokeWidths(toBrushTool(tool), stroke.baseWidthMm, points)
    drawPolyline(points, widths, color, tool, panOffset)
}

/** 绘制当前 overlay 笔画，带画布平移偏移。 */
private fun DrawScope.drawActiveStroke(
    config: InkCanvasConfig,
    points: List<CanvasPoint>,
    panOffset: Offset,
) {
    val widths = strokeWidths(toBrushTool(config.tool), config.baseWidthMm, points)
    val color = if (config.tool == StrokeTool.LASER) {
        Color(0xFFFF3B30)
    } else {
        config.color
    }
    drawPolyline(points, widths, color, config.tool, panOffset)
}

/** contract.StrokeTool → canvas.BrushTool（同名映射）。 */
private fun toBrushTool(tool: StrokeTool): BrushTool = when (tool) {
    StrokeTool.PEN -> BrushTool.PEN
    StrokeTool.PENCIL -> BrushTool.PENCIL
    StrokeTool.HIGHLIGHTER -> BrushTool.HIGHLIGHTER
    StrokeTool.LASER -> BrushTool.LASER
    StrokeTool.ERASER -> BrushTool.ERASER
}

/** 逐段绘制多段线，每点带宽度（用短线段 + 圆头笔帽模拟压感笔画），带平移偏移。 */
private fun DrawScope.drawPolyline(
    points: List<CanvasPoint>,
    widths: List<Double>,
    color: Color,
    tool: StrokeTool,
    panOffset: Offset,
) {
    val n = points.size
    if (n < 2) return
    val w = size.width
    val h = size.height
    fun toOffset(p: CanvasPoint) = Offset(
        (p.x / 32767.0 * w).toFloat() + panOffset.x,
        (p.y / 32767.0 * h).toFloat() + panOffset.y,
    )

    when (tool) {
        StrokeTool.HIGHLIGHTER -> drawHighlighter(points, color) { p -> toOffset(p) }
        StrokeTool.LASER -> drawLaser(points, color) { p -> toOffset(p) }
        else -> {
            // 钢笔/铅笔：普通圆头线段
            for (i in 0 until n - 1) {
                val a = toOffset(points[i])
                val b = toOffset(points[i + 1])
                val radius = mmToPx(widths[i])
                if (radius <= 0f) continue
                drawLine(
                    color = color,
                    start = a,
                    end = b,
                    strokeWidth = radius * 2f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** 把点序列连成一条 Path（用于荧光笔/激光笔的连续宽笔触，避免圆点节点）。 */
private fun buildPath(points: List<CanvasPoint>, toOffset: (CanvasPoint) -> Offset): Path {
    val path = Path()
    val first = toOffset(points[0])
    path.moveTo(first.x, first.y)
    for (i in 1 until points.size) {
        val p = toOffset(points[i])
        path.lineTo(p.x, p.y)
    }
    return path
}

/** 荧光笔：虚化半透明、连续无圆点的宽色带，起标记重点作用（不遮挡下层笔迹）。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHighlighter(
    points: List<CanvasPoint>,
    color: Color,
    toOffset: (CanvasPoint) -> Offset,
) {
    val n = points.size
    if (n < 2) return
    val ink = color.copy(alpha = 0.28f)
    val band = size.width / 210f * 7f  // 约 7mm 宽幅
    val path = buildPath(points, toOffset)
    drawPath(
        path = path,
        color = ink,
        style = Stroke(width = band, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/** 激光笔：从笔迹外向里渐变加深（多层叠画，中心最亮），连续无圆点。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLaser(
    points: List<CanvasPoint>,
    color: Color,
    toOffset: (CanvasPoint) -> Offset,
) {
    val n = points.size
    if (n < 2) return
    val path = buildPath(points, toOffset)
    // 外层：宽、淡（近似发光晕）
    drawPath(
        path = path,
        color = color.copy(alpha = 0.15f),
        style = Stroke(width = size.width / 210f * 9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    // 中层：中等宽度、中等亮度
    drawPath(
        path = path,
        color = color.copy(alpha = 0.45f),
        style = Stroke(width = size.width / 210f * 5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    // 内层：细、最亮（核心光点）
    drawPath(
        path = path,
        color = color.copy(alpha = 0.95f),
        style = Stroke(width = size.width / 210f * 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/**
 * 笔宽(mm) → 像素半径。
 * 页面 A4 宽 210mm 映射到画布宽 size.width，故 1mm = size.width / 210 px。
 * 返回的是「半径」，故再除以 2。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.mmToPx(mm: Double): Float =
    (mm * size.width / 210.0).toFloat() / 2f

/** 解析 #RRGGBBAA 颜色。 */
private fun parseColor(hex: String): Color {
    val s = hex.removePrefix("#")
    if (s.length < 6) return Color(0xFF16181D)
    val r = s.substring(0, 2).toIntOrNull(16) ?: return Color(0xFF16181D)
    val g = s.substring(2, 4).toIntOrNull(16) ?: return Color(0xFF16181D)
    val b = s.substring(4, 6).toIntOrNull(16) ?: return Color(0xFF16181D)
    val a = if (s.length >= 8) s.substring(6, 8).toIntOrNull(16) ?: 255 else 255
    return Color(android.graphics.Color.argb(a, r, g, b))
}
