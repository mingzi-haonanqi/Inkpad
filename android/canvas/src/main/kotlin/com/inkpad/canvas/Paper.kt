package com.inkpad.canvas

import com.inkpad.contract.PaperTemplate

/**
 * 纸张模板参数表（前端 7.8，R18）。
 *
 * 纸张作为页面背景渲染（背景层直接采样，见渲染管线 4.5）。
 * 切换纸张仅改变背景模板，不改动已有笔迹坐标与页面尺寸。
 *
 * 每种模板定义渲染参数（线间距 mm、线宽 mm、线颜色、方格/点阵布局），
 * 供背景层采样；不含 UI 绘制代码，不参与笔迹导出（可选保留）。
 */
object Paper {
    /** 单个纸张模板的渲染参数。 */
    data class PaperSpec(
        val spacingMm: Double,
        val lineWidthMm: Double,
        val color: String,
        val drawVertical: Boolean = false,
        val dotted: Boolean = false,
    )

    private val specs = mapOf(
        PaperTemplate.BLANK to PaperSpec(0.0, 0.0, "#00000000"),
        PaperTemplate.LINED to PaperSpec(8.0, 0.3, "#335C81BF"),
        PaperTemplate.GRID to PaperSpec(5.0, 0.2, "#B8C4D04D", drawVertical = true),
        PaperTemplate.DRAFT to PaperSpec(8.0, 0.15, "#9AA5B14D"),
        PaperTemplate.DOTS to PaperSpec(5.0, 0.0, "#8892A04D", dotted = true),
    )

    /** 返回模板渲染参数。 */
    fun spec(template: PaperTemplate): PaperSpec = specs[template] ?: specs[PaperTemplate.BLANK]!!

    /** 该模板是否有可见线条（blank 无）。 */
    fun hasLines(template: PaperTemplate): Boolean = template != PaperTemplate.BLANK

    /** 是否点阵。 */
    fun isDotted(template: PaperTemplate): Boolean = spec(template).dotted

    /** 是否方格（含竖线）。 */
    fun isGrid(template: PaperTemplate): Boolean = spec(template).drawVertical
}
