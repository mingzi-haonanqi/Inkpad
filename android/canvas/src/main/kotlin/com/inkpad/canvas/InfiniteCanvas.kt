// 砚 Inkpad · 渲染层（Android）—— 视口变换 + 无限画布（M1-1）
// 对应前端设计文档 6.1 坐标系与 7.8 无限画布（R16）：
//   - 页面坐标 0–32767 定点整数，原点页面左上，坐标独立于屏幕比例
//   - 缩放与平移只改变视图矩阵（采样矩阵），不触发 tile 重新烘焙
//   - 内容包围盒动态增长；导出以包围盒为裁切边界
// 与 Python 参考实现 reference/canvas_core/{viewport,bounds}.py 保持一致。

package com.inkpad.canvas

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val COORD_MAX = 32767

private fun Int.clampCoord(): Int = max(0, min(COORD_MAX, this))

/** 定点坐标统一舍入：远离零（与 Python round_coord、Swift 一致）。 */
private fun Double.roundCoord(): Int = roundToInt()

// MARK: - 页面物理尺寸

/** 页面物理尺寸（mm）与定点坐标换算。A4 @300dpi 下 1mm ≈ 11.81px。 */
data class PageMetrics(
    val widthMm: Double,
    val heightMm: Double,
    val dpi: Double = 300.0,
) {
    companion object {
        const val MM_TO_PX_300DPI = 300.0 / 25.4
    }

    /** 页面宽度对应的定点坐标（0–32767）。 */
    val widthPoints: Int get() = (widthMm * MM_TO_PX_300DPI).roundCoord().clampCoord()

    val heightPoints: Int get() = (heightMm * MM_TO_PX_300DPI).roundCoord().clampCoord()
}

// MARK: - 视口变换

/** 视口：当前可见区域在页面坐标中的位置与缩放。 */
data class Viewport(
    val scale: Double = 1.0,
    val offsetX: Int = 0,
    val offsetY: Int = 0,
) {
    companion object {
        const val SCALE_MIN = 0.1
        const val SCALE_MAX = 10.0
    }

    /** 屏幕坐标 → 页面坐标（定点，远离零舍入）。 */
    fun screenToPage(sx: Double, sy: Double): Pair<Int, Int> {
        val px = offsetX + sx / scale
        val py = offsetY + sy / scale
        return px.roundCoord().clampCoord() to py.roundCoord().clampCoord()
    }

    /** 页面坐标 → 屏幕坐标（浮点，仅显示用）。 */
    fun pageToScreen(px: Int, py: Int): Pair<Double, Double> =
        ((px - offsetX) * scale) to ((py - offsetY) * scale)

    /** 平移：屏幕位移 → 页面位移（定点舍入，避免累积漂移）。 */
    fun translate(dxScreen: Double, dyScreen: Double): Viewport {
        val dpx = (dxScreen / scale).roundCoord()
        val dpy = (dyScreen / scale).roundCoord()
        return Viewport(scale, offsetX - dpx, offsetY - dpy)
    }

    /** 以屏幕锚点为中心缩放（锚点下页面坐标不变）。 */
    fun zoom(by: Double, anchorSx: Double, anchorSy: Double): Viewport {
        val newScale = scale * by
        val anchorPx = offsetX + anchorSx / scale
        val anchorPy = offsetY + anchorSy / scale
        val newOffX = (anchorPx - anchorSx / newScale).roundCoord().clampCoord()
        val newOffY = (anchorPy - anchorSy / newScale).roundCoord().clampCoord()
        val clamped = newScale.coerceIn(SCALE_MIN, SCALE_MAX)
        return Viewport(clamped, newOffX, newOffY)
    }
}

// MARK: - 内容包围盒（无限画布扩写）

/** 内容包围盒（页面坐标定点整数），动态增长表达无限画布可写区域。 */
class ContentBounds {
    var minX = 0; private set
    var minY = 0; private set
    var maxX = 0; private set
    var maxY = 0; private set
    var hasContent = false; private set

    fun include(x: Int, y: Int) {
        if (!hasContent) {
            minX = x; maxX = x; minY = y; maxY = y
            hasContent = true
            return
        }
        minX = min(minX, x); minY = min(minY, y)
        maxX = max(maxX, x); maxY = max(maxY, y)
    }

    val width: Int get() = if (hasContent) maxX - minX + 1 else 0
    val height: Int get() = if (hasContent) maxY - minY + 1 else 0

    /** 判断书写点是否接近视口边缘（需要扩写提示）。 */
    fun shouldExpand(px: Int, py: Int, viewport: Viewport, screenW: Double, screenH: Double): Boolean {
        val (sx, sy) = viewport.pageToScreen(px, py)
        val left = screenW * EDGE_EXPAND_RATIO
        val right = screenW * (1.0 - EDGE_EXPAND_RATIO)
        val top = screenH * EDGE_EXPAND_RATIO
        val bottom = screenH * (1.0 - EDGE_EXPAND_RATIO)
        return sx < left || sx > right || sy < top || sy > bottom
    }

    /** 导出裁切边界（内容包围盒 + 留白，不含空白）。 */
    fun exportCrop(margin: Int = 16): CropRect? {
        if (!hasContent) return null
        val x = (minX - margin).clampCoord()
        val y = (minY - margin).clampCoord()
        val w = (width + 2 * margin).clampCoord()
        val h = (height + 2 * margin).clampCoord()
        return CropRect(x, y, w, h)
    }

    data class CropRect(val x: Int, val y: Int, val w: Int, val h: Int)

    companion object {
        const val EDGE_EXPAND_RATIO = 0.12
    }
}
