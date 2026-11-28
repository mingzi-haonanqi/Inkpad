// 砚 Inkpad · 渲染层（Android）—— 手势判定状态机（M1-1b）
// 对应前端设计文档 5.4 手势判定，5.2 输入事件分类，5.3 三层防误触。
//
// 核心约束：
//   - 所有导航手势均为双指或以上起步，单指不分配给任何导航行为
//   - 书写与手势互斥，笔优先
//
// 与 Python 参考实现 reference/canvas_core/gesture.py、Swift 实现保持一致。

package com.inkpad.canvas

import kotlin.math.abs
import kotlin.math.sqrt

// MARK: - 输入触点类型

enum class TouchType { PEN, FINGER, PALM, HOVER }

// MARK: - 手势类型

enum class Gesture {
    NONE, DRAW, PAN, ZOOM, UNDO, REDO, OPEN_LIBRARY, NEW_PAGE,
    OVERVIEW, INSERT_MENU, RESET_100,
}

// MARK: - 触点采样

data class TouchPoint(
    val x: Double,
    val y: Double,
    val tMs: Double,
    val touchType: TouchType = TouchType.FINGER,
)

// MARK: - 阈值常量（前端 5.4）

object GestureThresholds {
    const val PAN_DISTANCE_PT = 8.0
    const val ZOOM_RATIO_CHANGE = 0.03
    const val TAP_INTERVAL_MS = 250.0
    const val TAP_DISTANCE_PT = 10.0
    const val DOUBLE_TAP_MS = 300.0
    const val LIBRARY_TOP_RATIO = 0.15
    const val LIBRARY_DISTANCE_PT = 60.0
    const val NEW_PAGE_DISTANCE_PT = 80.0
    const val NEW_PAGE_VELOCITY = 300.0
    const val OVERVIEW_SCALE = 0.6
    const val LONG_PRESS_MS = 600.0
    const val LONG_PRESS_DISTANCE_PT = 8.0
    const val PALM_AREA_CM2 = 1.2
}

// MARK: - 无状态判定函数

object GestureClassifier {

    /** 输入事件分类（前端 5.2 / 5.3 面积压力层）。手指面积>1.2cm² 且无压感 → 手掌。 */
    fun classify(t: TouchType, areaCm2: Double = 0.0, hasPressure: Boolean = false): TouchType {
        return when {
            t == TouchType.PEN -> TouchType.PEN
            t == TouchType.HOVER -> TouchType.HOVER
            t == TouchType.FINGER && areaCm2 > GestureThresholds.PALM_AREA_CM2 && !hasPressure -> TouchType.PALM
            else -> t
        }
    }

    /** 单指落下：笔 → 书写；手指单指不产生书写也不产生导航。 */
    fun isDraw(t: TouchType): Boolean = t == TouchType.PEN

    /** 双指落下并同向移动，中心位移 > 8pt → 平移。 */
    fun isPan(fingerCount: Int, centerDx: Double, centerDy: Double): Boolean {
        if (fingerCount < 2) return false
        return sqrt(centerDx * centerDx + centerDy * centerDy) > GestureThresholds.PAN_DISTANCE_PT
    }

    /** 双指间距比例变化 > 3% → 缩放。 */
    fun isZoom(spanRatio: Double): Boolean =
        abs(spanRatio - 1.0) > GestureThresholds.ZOOM_RATIO_CHANGE

    /** 松手时比例 < 0.6 → 页面总览。 */
    fun isOverview(scale: Double): Boolean = scale < GestureThresholds.OVERVIEW_SCALE

    /** 双击空白，间隔 < 300ms → 复位 100%。 */
    fun isResetDoubleTap(intervalMs: Double): Boolean = intervalMs < GestureThresholds.DOUBLE_TAP_MS

    /** 双指中心点。 */
    fun twoFingerCenter(points: List<TouchPoint>): Pair<Double, Double> {
        if (points.size < 2) return 0.0 to 0.0
        return ((points[0].x + points[1].x) / 2.0) to ((points[0].y + points[1].y) / 2.0)
    }

    /** 双指间距（pt）。 */
    fun twoFingerSpan(points: List<TouchPoint>): Double {
        if (points.size < 2) return 0.0
        val dx = points[0].x - points[1].x
        val dy = points[0].y - points[1].y
        return sqrt(dx * dx + dy * dy)
    }
}

// MARK: - 有状态手势识别器

class GestureRecognizer {

    private val activePoints = ArrayList<TouchPoint>()
    var gesture: Gesture = Gesture.NONE
        private set

    private var initialSpan = 0.0
    private var initialCenter = 0.0 to 0.0
    private var lastTapMs = 0.0
    private var tapPending = false

    /** 触点落下。 */
    fun begin(p: TouchPoint): Gesture? {
        activePoints.add(p)
        if (gesture == Gesture.NONE && activePoints.size == 1) {
            if (p.touchType == TouchType.PEN) {
                gesture = Gesture.DRAW
                return Gesture.DRAW
            }
            return null
        }
        if (activePoints.size == 2 && gesture == Gesture.NONE) {
            initialSpan = GestureClassifier.twoFingerSpan(activePoints)
            initialCenter = GestureClassifier.twoFingerCenter(activePoints)
        }
        return null
    }

    /** 触点移动。 */
    fun update(points: List<TouchPoint>): Gesture? {
        if (points.isEmpty()) return null
        activePoints.clear()
        activePoints.addAll(points)
        if (gesture == Gesture.DRAW) return null

        if (activePoints.size >= 2) {
            val span = GestureClassifier.twoFingerSpan(activePoints)
            if (initialSpan > 0) {
                val ratio = span / initialSpan
                if (GestureClassifier.isZoom(ratio)) {
                    if (gesture != Gesture.ZOOM) {
                        gesture = Gesture.ZOOM
                        return Gesture.ZOOM
                    }
                    return null
                }
            }
            val (cx, cy) = GestureClassifier.twoFingerCenter(activePoints)
            val dx = cx - initialCenter.first
            val dy = cy - initialCenter.second
            if (GestureClassifier.isPan(2, dx, dy) && (gesture == Gesture.NONE || gesture == Gesture.PAN)) {
                if (gesture != Gesture.PAN) {
                    gesture = Gesture.PAN
                    return Gesture.PAN
                }
            }
        }
        return null
    }

    /** 触点抬起，输出终态手势。 */
    fun end(p: TouchPoint, scale: Double = 1.0): Gesture? {
        activePoints.remove(p)
        val g = gesture
        if (g == Gesture.ZOOM && GestureClassifier.isOverview(scale)) {
            reset()
            return Gesture.OVERVIEW
        }
        if (activePoints.isEmpty()) reset()
        return null
    }

    /** 单击（用于双击复位）。间隔 < 300ms 判为双击复位。 */
    fun tap(tMs: Double): Gesture? {
        if (tapPending && GestureClassifier.isResetDoubleTap(tMs - lastTapMs)) {
            tapPending = false
            return Gesture.RESET_100
        }
        tapPending = true
        lastTapMs = tMs
        return null
    }

    private fun reset() {
        gesture = Gesture.NONE
        initialSpan = 0.0
        initialCenter = 0.0 to 0.0
    }
}
