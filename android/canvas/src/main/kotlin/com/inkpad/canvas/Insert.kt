package com.inkpad.canvas

import com.inkpad.contract.RectI
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 插入内容（前端 7.x，R9 手势-按钮等价）。
 *
 * 插入三类内容：图片、PDF、文本。核心算法：
 *   - 文本块定位：屏幕坐标 → 页面定点坐标，fontSizeMm → 定点字号
 *   - 插入内容不破坏已有笔迹坐标（独立内容层，坐标体系 0–32767 不变）
 *   - 图片/PDF 作为背景资源（BackgroundDTO.kind=image/pdf），缩放/分屏位置不变
 *
 * 契约 TextBlockDTO：id / rect: RectI / text / fontSizeMm / color。
 */
object Insert {
    const val MM_TO_PX_300DPI = 300.0 / 25.4

    /** 字号 mm → 定点坐标高度（0–32767）。 */
    fun fontSizeToPoints(fontSizeMm: Double, dpi: Double = 300.0): Int =
        (fontSizeMm * (dpi / 25.4)).roundToInt().coerceIn(0, 32767)

    /** 由插入锚点 + 文本 + 字号估算文本块包围盒（页面定点坐标）。 */
    fun textBlockRect(x: Int, y: Int, text: String, fontSizeMm: Double, dpi: Double = 300.0): RectI {
        val fontPt = fontSizeToPoints(fontSizeMm, dpi)
        val charW = max(1, (fontPt * 0.6).roundToInt())
        val w = charW * max(1, text.length)
        val h = max(1, (fontPt * 1.2).roundToInt())
        return RectI(
            x = x.coerceIn(0, 32767),
            y = y.coerceIn(0, 32767),
            w = w.coerceIn(0, 32767),
            h = h.coerceIn(0, 32767),
        )
    }

    /** 插入锚点（屏幕坐标）→ 页面定点坐标。 */
    fun screenToPageAnchor(sx: Double, sy: Double, scale: Double, offsetX: Int, offsetY: Int): Pair<Int, Int> {
        val px = offsetX + sx / scale
        val py = offsetY + sy / scale
        return px.roundToInt().coerceIn(0, 32767) to py.roundToInt().coerceIn(0, 32767)
    }

    /** 是否背景类内容（image/pdf），而非独立文本层。 */
    fun isBackgroundKind(kind: String): Boolean = kind == "image" || kind == "pdf"
}
