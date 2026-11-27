package com.inkpad.canvas

/**
 * 手掌防误触（前端 5.2、5.3，R15）。
 *
 * 三层防误触 + 兜底清理，开关为「灵敏度调节」而非「安全开关」。
 *
 * 三层：
 *   1. 硬件：优先采信系统触点类型；有笔输入时不接受手指落笔
 *   2. 时序：笔尖落下前 150ms 内产生的手指触点标记可疑，整段丢弃
 *   3. 面积压力：接触面积 > 1.2cm² 且无压感 → 降级为手势候选（基础判据，不可关闭）
 *
 * 兜底：单指长按 0.5s 触发「清理最近 3s 误触」。
 *
 * 开关语义（R15）：
 *   - 开启（默认）：保留三层自动防误触
 *   - 关闭：仅保留「面积压力」基础判据，放宽「时序」与额外行为检测
 *   - 开启增强：额外检测落笔姿态，动态收紧阈值
 *
 * 判定原则：宁可漏判（可撤销），不可错杀（丢笔迹不可恢复）。
 */
object PalmRejection {
    const val PALM_AREA_CM2 = 1.2
    const val PEN_PRECEDE_MS = 150.0
    const val LONG_PRESS_MS = 500.0
    const val MIS_CLEAN_WINDOW_MS = 3000.0

    /** 防误触灵敏度档位（R15）。 */
    enum class PalmMode { OFF, ON, ENHANCED }

    /** 原始触点采样（含面积与压感信息）。 */
    data class RawTouch(
        val x: Double,
        val y: Double,
        val tMs: Double,
        val touchType: String,       // "pen" / "finger" / "palm" / "hover"
        val areaCm2: Double = 0.0,
        val hasPressure: Boolean = false,
    )

    /** 综合判定结果。 */
    enum class Decision { ACCEPT, REJECT, GESTURE }

    /** 有状态防误触判定器。 */
    class PalmRejector(var mode: PalmMode = PalmMode.ON) {
        var penActive: Boolean = false
            private set
        var penDownTMs: Double = 0.0
            private set

        // 兜底长按跟踪
        private var singleFingerDownTMs: Double = 0.0

        // MARK: - 硬件层

        fun penDown(tMs: Double) {
            penActive = true
            penDownTMs = tMs
        }

        fun penUp() {
            penActive = false
        }

        fun acceptsFingerWhilePenActive(): Boolean = !penActive

        // MARK: - 时序层

        fun isSuspiciousTiming(touch: RawTouch): Boolean {
            if (mode == PalmMode.OFF) return false
            if (touch.touchType != "finger") return false
            val d = penDownTMs - touch.tMs
            return d > 0.0 && d <= PEN_PRECEDE_MS
        }

        // MARK: - 面积压力层（基础判据，不可关闭）

        fun isPalmArea(touch: RawTouch): Boolean =
            touch.areaCm2 > PALM_AREA_CM2 && !touch.hasPressure

        // MARK: - 主判定

        fun classify(touch: RawTouch): Decision {
            return when (touch.touchType) {
                "hover" -> Decision.GESTURE
                "pen" -> Decision.ACCEPT
                "palm" -> Decision.REJECT
                "finger" -> {
                    if (penActive) return Decision.REJECT          // 硬件层
                    if (isSuspiciousTiming(touch)) return Decision.REJECT  // 时序层
                    if (isPalmArea(touch)) return Decision.GESTURE // 面积压力层
                    Decision.GESTURE                               // 手指单指不书写
                }
                else -> Decision.GESTURE
            }
        }

        // MARK: - 兜底：单指长按清理

        fun singleFingerDown(tMs: Double) {
            singleFingerDownTMs = tMs
        }

        fun shouldCleanMistouches(tMs: Double): Boolean =
            (tMs - singleFingerDownTMs) >= LONG_PRESS_MS

        fun cleanWindowMs(): Double = MIS_CLEAN_WINDOW_MS
    }

    // MARK: - 无状态判定函数

    /** 面积压力基础判据：面积 > 阈值 且 无压感。 */
    fun isPalmArea(areaCm2: Double, hasPressure: Boolean, thresholdCm2: Double = PALM_AREA_CM2): Boolean =
        areaCm2 > thresholdCm2 && !hasPressure

    /** 时序判据：手指触点位于笔尖落下前 windowMs 内。 */
    fun suspiciousTiming(fingerTMs: Double, penDownTMs: Double, windowMs: Double = PEN_PRECEDE_MS): Boolean {
        val d = penDownTMs - fingerTMs
        return d > 0.0 && d <= windowMs
    }
}
