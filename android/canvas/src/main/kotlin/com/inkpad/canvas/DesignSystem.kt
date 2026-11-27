// 砚 Inkpad · 视觉阶梯与交互细节（M4-3 界面体验纯计算部分）。
//
// 三级对比度：墨 ≥ 12:1；中性工具 ≤ 3:1；功能强调色 ≥ 3:1（可辨识）。
// 缓动 cubic-bezier(.32,.72,0,1)，动效 220ms。色板默认 5 色 → 展开 12 色。

package com.inkpad.canvas

import kotlin.math.pow

object DesignSystem {
    const val INK_MIN_CONTRAST = 12.0
    const val TOOL_MAX_CONTRAST = 3.0
    const val ACCENT_MIN_CONTRAST = 3.0
    const val PAPER_MIN_AREA = 0.70
    const val MOTION_DURATION_MS = 220

    const val PAPER_LIGHT = "#FDFDFB"
    const val PAPER_DARK = "#1B1D21"
    const val INK_LIGHT = "#16181D"
    const val INK_DARK = "#EDEFF2"
    const val SURFACE_LIGHT = "#F5F5F3"
    const val SURFACE_DARK = "#232529"
    const val PRIMARY_LIGHT = "#2F6BFF"
    const val PRIMARY_DARK = "#5B8CFF"
    const val DANGER_LIGHT = "#E5484D"
    const val DANGER_DARK = "#FF6B6E"

    const val EASE_OUT = "cubic-bezier(.32,.72,0,1)"
    const val RADIUS_CAPSULE = 999.0
    const val RADIUS_CONTROL = 10.0
    const val RADIUS_CARD = 14.0
    const val RADIUS_DRAWER = 20.0

    val DEFAULT_PALETTE = listOf("#16181D", "#2F6BFF", "#E5484D", "#2FBF71", "#F5A623")
    val FULL_PALETTE = listOf(
        "#16181D", "#5A5A66", "#2F6BFF", "#00A6A6", "#2FBF71", "#F5A623",
        "#E5484D", "#E8457A", "#9B5DE5", "#F15BB5", "#8B5A2B", "#FFFFFF",
    )

    data class ContrastVerdict(
        val inkOk: Boolean,
        val toolOk: Boolean,
        val accentOk: Boolean,
        val paperOk: Boolean,
    ) {
        val allOk: Boolean get() = inkOk && toolOk && accentOk && paperOk
    }

    private fun srgbLinear(c: Double): Double {
        val v = c / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(r: Int, g: Int, b: Int): Double =
        0.2126 * srgbLinear(r.toDouble()) + 0.7152 * srgbLinear(g.toDouble()) +
            0.0722 * srgbLinear(b.toDouble())

    private fun hexToRgb(color: String): Triple<Int, Int, Int> {
        val c = color.removePrefix("#")
        if (c.length != 6) return Triple(0, 0, 0)
        return try {
            Triple(c.substring(0, 2).toInt(16), c.substring(2, 4).toInt(16), c.substring(4, 6).toInt(16))
        } catch (e: NumberFormatException) {
            Triple(0, 0, 0)
        }
    }

    /** WCAG 对比度（1–21）。 */
    fun contrastRatio(fg: String, bg: String): Double {
        val (r1, g1, b1) = hexToRgb(fg)
        val (r2, g2, b2) = hexToRgb(bg)
        val l1 = relativeLuminance(r1, g1, b1)
        val l2 = relativeLuminance(r2, g2, b2)
        val lo = minOf(l1, l2)
        val hi = maxOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    fun inkContrastOk(ink: String, paper: String): Boolean =
        contrastRatio(ink, paper) >= INK_MIN_CONTRAST

    fun toolContrastOk(tool: String, paper: String): Boolean =
        contrastRatio(tool, paper) <= TOOL_MAX_CONTRAST

    fun accentContrastOk(accent: String, paper: String): Boolean =
        contrastRatio(accent, paper) >= ACCENT_MIN_CONTRAST

    fun paperAreaOk(paperAreaRatio: Double): Boolean = paperAreaRatio >= PAPER_MIN_AREA

    fun validateContrast(
        ink: String,
        tool: String,
        accent: String,
        paper: String,
        paperAreaRatio: Double,
    ): ContrastVerdict = ContrastVerdict(
        inkOk = inkContrastOk(ink, paper),
        toolOk = toolContrastOk(tool, paper),
        accentOk = accentContrastOk(accent, paper),
        paperOk = paperAreaOk(paperAreaRatio),
    )

    fun themeColors(dark: Boolean): Map<String, String> =
        if (dark) mapOf(
            "paper" to PAPER_DARK, "ink" to INK_DARK, "surface" to SURFACE_DARK,
            "primary" to PRIMARY_DARK, "danger" to DANGER_DARK,
        ) else mapOf(
            "paper" to PAPER_LIGHT, "ink" to INK_LIGHT, "surface" to SURFACE_LIGHT,
            "primary" to PRIMARY_LIGHT, "danger" to DANGER_LIGHT,
        )
}
