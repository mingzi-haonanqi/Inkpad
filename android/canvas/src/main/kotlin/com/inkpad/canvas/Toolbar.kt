// 砚 Inkpad · 工具栏缩放与自动隐藏（M4-1 界面体验纯计算部分）。
//
// 缩放档位 小/标准/大 → 28/36/44pt；连续缩放 0.8–1.3（步进 0.1）。
// 自动隐藏退场时序（前端设计文档 7.2）。

package com.inkpad.canvas

object Toolbar {
    const val IDLE_DIM_MS = 2000L
    const val IDLE_HIDE_MS = 5000L
    const val PEN_DOWN_FADE_MS = 160L
    const val PEN_UP_RESTORE_MS = 400L
    const val FADE_DIM_MS = 220L
    const val DIM_OPACITY = 0.32
    const val CONTINUOUS_MIN_SCALE = 0.8
    const val CONTINUOUS_MAX_SCALE = 1.3
    const val CONTINUOUS_STEP = 0.1
    const val DEFAULT_TOOLBAR_SIZE = "standard"

    enum class ToolbarPhase { VISIBLE, DIM, HIDDEN }

    data class ToolbarState(
        val phase: ToolbarPhase = ToolbarPhase.VISIBLE,
        val opacity: Double = 1.0,
        val idleMs: Double = 0.0,
        val panelOpen: Boolean = false,
        val penDown: Boolean = false,
    )

    private val iconBase = mapOf(
        "small" to 28.0,
        "standard" to 36.0,
        "large" to 44.0,
    )

    /** 缩放档位 → 图标基准尺寸。非法值回退标准档。 */
    fun toolbarIconSize(size: String): Double =
        iconBase[size] ?: iconBase.getValue(DEFAULT_TOOLBAR_SIZE)

    /** 连续缩放：夹紧到 [0.8, 1.3] 并量化到 0.1 步进。 */
    fun continuousScale(scale: Double): Double {
        if (scale <= CONTINUOUS_MIN_SCALE) return CONTINUOUS_MIN_SCALE
        if (scale >= CONTINUOUS_MAX_SCALE) return CONTINUOUS_MAX_SCALE
        val steps = kotlin.math.round((scale - CONTINUOUS_MIN_SCALE) / CONTINUOUS_STEP)
        return CONTINUOUS_MIN_SCALE + steps * CONTINUOUS_STEP
    }

    /** 工具栏显示倍率（相对标准档）。连续缩放与档位互斥。 */
    fun toolbarScaleFactor(size: String, continuous: Double? = null): Double {
        if (continuous != null) return continuousScale(continuous)
        return toolbarIconSize(size) / iconBase.getValue(DEFAULT_TOOLBAR_SIZE)
    }

    /** 推进退场状态机一步（纯函数，返回新状态）。 */
    fun stepToolbar(
        state: ToolbarState,
        dtMs: Double,
        panelOpen: Boolean,
        penDown: Boolean,
        autoHide: Boolean = true,
    ): ToolbarState {
        var idle = state.idleMs

        if (!autoHide) return ToolbarState(ToolbarPhase.VISIBLE, 1.0, 0.0, panelOpen, penDown)
        if (panelOpen) return ToolbarState(ToolbarPhase.VISIBLE, 1.0, 0.0, true, penDown)

        // 笔尖触纸边沿
        if (penDown && !state.penDown) {
            return ToolbarState(ToolbarPhase.HIDDEN, 0.0, 0.0, false, true)
        }
        // 抬笔边沿
        if (!penDown && state.penDown) {
            return ToolbarState(ToolbarPhase.HIDDEN, 0.0, -PEN_UP_RESTORE_MS.toDouble(), false, false)
        }
        // 抬笔后恢复等待（idle 为负）
        if (idle < 0 && !penDown) {
            idle += dtMs
            if (idle >= 0) {
                return ToolbarState(ToolbarPhase.VISIBLE, 1.0, 0.0, false, false)
            }
            return ToolbarState(ToolbarPhase.HIDDEN, 0.0, idle, false, false)
        }
        // 书写持续
        if (penDown) {
            return ToolbarState(ToolbarPhase.HIDDEN, 0.0, 0.0, false, true)
        }
        // 静止累计
        idle += dtMs
        val phase: ToolbarPhase
        val opacity: Double
        when {
            idle >= IDLE_HIDE_MS -> { phase = ToolbarPhase.HIDDEN; opacity = 0.0 }
            idle >= IDLE_DIM_MS -> { phase = ToolbarPhase.DIM; opacity = DIM_OPACITY }
            else -> { phase = ToolbarPhase.VISIBLE; opacity = 1.0 }
        }
        return ToolbarState(phase, opacity, idle, false, false)
    }

    fun resetToolbar(): ToolbarState = ToolbarState()
}
