// 砚 Inkpad · 页面导出（M2-4 前端导出渲染纯计算部分）。
//
// PDF 300dpi 等效、PNG tile 合成、分享图 2x。无限画布裁切复用 bounds.exportCrop。

package com.inkpad.canvas

import kotlin.math.roundToInt

object ExportCore {
    const val PT_PER_INCH = 72.0
    const val MM_PER_INCH = 25.4
    const val PDF_DPI = 300.0
    const val SHARE_SCALE = 2.0

    enum class ExportFormat { PDF, PNG, IMAGE }

    fun mmToPoints(mm: Double): Double = mm / MM_PER_INCH * PT_PER_INCH

    fun pointsToMm(pt: Double): Double = pt / PT_PER_INCH * MM_PER_INCH

    /** 页面物理尺寸（mm）→ 导出像素（按 dpi）。300dpi A4 → 2480×3508。 */
    fun exportPixelSize(widthMm: Double, heightMm: Double, dpi: Double = PDF_DPI): Pair<Int, Int> {
        val w = (widthMm / MM_PER_INCH * dpi).roundToInt()
        val h = (heightMm / MM_PER_INCH * dpi).roundToInt()
        return w to h
    }

    /** 分享图：视口截图按 2x。 */
    fun sharePixelSize(screenW: Int, screenH: Int, scale: Double = SHARE_SCALE): Pair<Int, Int> =
        (screenW * scale).roundToInt() to (screenH * scale).roundToInt()

    fun isVectorFormat(fmt: ExportFormat): Boolean = fmt == ExportFormat.PDF

    fun supportsTransparentBackground(fmt: ExportFormat): Boolean = fmt == ExportFormat.PNG
}
