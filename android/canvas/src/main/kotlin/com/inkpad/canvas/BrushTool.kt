// 砚 Inkpad · BrushTool（Kotlin）
// 笔刷工具（前端 6.4a）：多种画笔的质感参数与行为。
//
// 笔型只影响「正在书写」的笔迹质感，切换笔型不改变已写笔迹。
// 激光笔为临时轨迹，约 1.5s 后淡出，不落墨、不进撤销栈、不导出。
//
// 参数与 Python 参考实现（reference/canvas_core/brush.py）及测试向量
// （contract-cases/canvas_core_cases.json）保持一致。

package com.inkpad.canvas

// MARK: - 笔型枚举（契约 3.1 StrokeDTO.tool）

enum class BrushTool {
    PEN, PENCIL, HIGHLIGHTER, LASER, ERASER,
}

// MARK: - 混合模式 / 边缘质感

enum class BlendMode { NORMAL, MULTIPLY, SCREEN, ADDITIVE }

enum class EdgeStyle { HARD, SOFT }

// MARK: - 笔型质感参数

/** 单种笔型的质感参数（前端 6.4a）。 */
data class BrushSpec(
    val pressureSensitive: Boolean,   // 是否随压力调制笔宽
    val fixedWidth: Boolean,          // 是否固定宽度（无起收笔渐入衰减）
    val edge: EdgeStyle,              // 硬边/软边
    val blend: BlendMode,             // 混合模式
    val grainAlpha: Double = 0.0,     // 颗粒半透明度（铅笔软边颗粒）
    val glowRadius: Double = 0.0,     // 发光光晕半径（激光笔）
    val wideBand: Double = 0.0,       // 荧光笔固定宽幅（毫米）
    val inks: Boolean = true,         // 是否落墨（进入存储与撤销栈）
    val fadeOutMs: Int = 0,           // 抬笔后淡出时长（毫秒）
)

object BrushSpecs {
    /** 激光笔淡出时长（前端 6.4a：约 1.5s）。 */
    const val LASER_FADE_MS = 1500

    private val specs: Map<BrushTool, BrushSpec> = mapOf(
        BrushTool.PEN to BrushSpec(
            pressureSensitive = false, fixedWidth = false, edge = EdgeStyle.HARD,
            blend = BlendMode.NORMAL,
        ),
        BrushTool.PENCIL to BrushSpec(
            pressureSensitive = true, fixedWidth = false, edge = EdgeStyle.SOFT,
            blend = BlendMode.NORMAL, grainAlpha = 0.35,
        ),
        BrushTool.HIGHLIGHTER to BrushSpec(
            pressureSensitive = false, fixedWidth = true, edge = EdgeStyle.HARD,
            blend = BlendMode.MULTIPLY, wideBand = 2.0,
        ),
        BrushTool.LASER to BrushSpec(
            pressureSensitive = false, fixedWidth = true, edge = EdgeStyle.SOFT,
            blend = BlendMode.ADDITIVE, glowRadius = 1.5, inks = false, fadeOutMs = LASER_FADE_MS,
        ),
        BrushTool.ERASER to BrushSpec(
            pressureSensitive = false, fixedWidth = true, edge = EdgeStyle.HARD,
            blend = BlendMode.NORMAL, inks = false,
        ),
    )

    /** 查询笔型质感参数。未知笔型回落钢笔。 */
    fun spec(tool: BrushTool): BrushSpec = specs[tool] ?: specs.getValue(BrushTool.PEN)
}

// MARK: - 笔型行为判定（纯函数，可独立单测）

/** 荧光笔按色值明暗选混合模式：亮色 multiply、暗色 screen（前端 6.4a）。 */
fun blendModeFor(tool: BrushTool, color: String): BlendMode {
    if (tool == BrushTool.HIGHLIGHTER) {
        return if (isLightColor(color)) BlendMode.MULTIPLY else BlendMode.SCREEN
    }
    return BrushSpecs.spec(tool).blend
}

/** 判断 #RRGGBB 颜色是否为「亮色」（Rec.709 感知亮度 > 128）。 */
fun isLightColor(color: String): Boolean {
    val hex = color.removePrefix("#")
    if (hex.length < 6) return true
    val r = hex.substring(0, 2).toIntOrNull(16) ?: return true
    val g = hex.substring(2, 4).toIntOrNull(16) ?: return true
    val b = hex.substring(4, 6).toIntOrNull(16) ?: return true
    val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
    return luminance > 128.0
}

/** 按笔型计算整条笔画每点宽度。
 *
 *  - 钢笔/铅笔：压感调制 + 起笔 50% 渐入 + 收笔 30% 衰减
 *  - 荧光笔/激光笔：固定宽幅（无压感、无起收笔渐入衰减）
 *  - 荧光笔固定宽幅覆盖：base 取 wide_band（毫米）
 */
fun strokeWidths(tool: BrushTool, base: Double, points: List<CanvasPoint>): List<Double> {
    val spec = BrushSpecs.spec(tool)
    var effBase = base
    if (tool == BrushTool.HIGHLIGHTER && spec.wideBand > 0) effBase = spec.wideBand
    return StrokeWidth.widths(points, effBase, fixedWidth = spec.fixedWidth)
}

/** 是否落墨：激光笔不落墨、不进撤销栈、不导出（前端 6.4a）。 */
fun isInk(tool: BrushTool): Boolean = BrushSpecs.spec(tool).inks

/** 抬笔后淡出时长（毫秒）；激光笔约 1.5s，其余 0（不淡出）。 */
fun fadeOutMs(tool: BrushTool): Int = BrushSpecs.spec(tool).fadeOutMs

/** 激光笔淡出透明度曲线：线性淡出，t=0 满高亮，t=1500ms 归零。 */
fun laserAlpha(elapsedMs: Double): Double {
    if (elapsedMs <= 0.0) return 1.0
    if (elapsedMs >= BrushSpecs.LASER_FADE_MS.toDouble()) return 0.0
    return 1.0 - elapsedMs / BrushSpecs.LASER_FADE_MS.toDouble()
}
