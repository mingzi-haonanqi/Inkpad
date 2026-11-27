// 砚 Inkpad · CanvasCore（Kotlin）
// 算法层：笔画模型、采样预测、平滑、简化、笔宽映射。
// 纯计算，无 IO、无 UI、不依赖 Feature 模块（前端设计文档 2、3）。
//
// 参数与 Python 参考实现（reference/canvas_core）及测试向量
// （contract-cases/canvas_core_cases.json）保持一致。

package com.inkpad.canvas

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

// MARK: - 采样点

data class CanvasPoint(
    val x: Int,       // 0–32767 定点
    val y: Int,
    val pressure: Int, // 0–255
    val dtMs: Int,     // 距上一点毫秒，超 255 截断
)

private const val COORD_MAX = 32767

private fun clampCoord(v: Int): Int = max(0, min(COORD_MAX, v))

/** 定点坐标统一舍入：远离零（与 Python round_coord、Swift .rounded(.awayFromZero) 一致）。
 *  消除三端浮点→定点转换漂移（M0-3 一致性基线）。 */
private fun roundCoord(v: Double): Int = v.roundToInt()

// MARK: - 采样预测

object Sampling {
    /** 用最近 3 点速度外推 1 帧，返回预测点；点数不足 3 返回 null。 */
    fun predictNext(points: List<CanvasPoint>, frames: Int = 1): CanvasPoint? {
        if (points.size < 3) return null
        val p1 = points[points.size - 3]
        val p2 = points[points.size - 2]
        val p3 = points[points.size - 1]

        fun vel(a: CanvasPoint, b: CanvasPoint): Pair<Double, Double> {
            val dt = max(b.dtMs, 1).toDouble()
            return ((b.x - a.x) / dt) to ((b.y - a.y) / dt)
        }
        val (vx1, vy1) = vel(p1, p2)
        val (vx2, vy2) = vel(p2, p3)
        val vx = (vx1 + vx2) / 2.0
        val vy = (vy1 + vy2) / 2.0

        val step = if (p3.dtMs > 0) p3.dtMs.toDouble() else (1000.0 / 120.0)
        val nx = clampCoord(roundCoord(p3.x + vx * step * frames))
        val ny = clampCoord(roundCoord(p3.y + vy * step * frames))
        return CanvasPoint(nx, ny, p3.pressure, p3.dtMs)
    }

    /** 无压感设备：以速度模拟压力（前端 6.4）。
     *  速度越快（dt 越小）笔越细，返回 0.45–1.0；以 20ms 为「慢」参考。 */
    fun simulatedPressure(dtMs: Int): Double {
        if (dtMs <= 0) return 0.45
        val slow = 20.0
        val ratio = min(dtMs.toDouble(), slow) / slow
        return 0.45 + (1.0 - 0.45) * ratio
    }
}

// MARK: - 平滑（One Euro Filter）

object Smoothing {
    private const val MIN_CUTOFF = 1.0
    private const val BETA = 0.007
    private const val D_CUTOFF = 1.0

    private fun alpha(cutoff: Double, dtSec: Double): Double {
        if (dtSec <= 0.0) return 1.0
        val tau = 1.0 / (2.0 * Math.PI * cutoff)
        return 1.0 / (1.0 + tau / dtSec)
    }

    /** One Euro 平滑；首末点原样保留；转角 >90° 降低滤波强度。 */
    fun smooth(points: List<CanvasPoint>): List<CanvasPoint> {
        val n = points.size
        if (n <= 2) return points
        val result = ArrayList<CanvasPoint>(n)
        result.add(points[0])
        var prevFx = points[0].x.toDouble()
        var prevFy = points[0].y.toDouble()
        var prevDx = 0.0
        var prevDy = 0.0

        for (i in 1 until n - 1) {
            val cur = points[i]
            val prev = points[i - 1]
            val dtSec = max(cur.dtMs, 1) / 1000.0
            val dx = (cur.x - prev.x) / dtSec
            val dy = (cur.y - prev.y) / dtSec

            val mag = sqrt(dx * dx + dy * dy)
            val pmag = sqrt(prevDx * prevDx + prevDy * prevDy)
            var angleReset = false
            if (mag > 1e-6 && pmag > 1e-6) {
                val cosA = (dx * prevDx + dy * prevDy) / (mag * pmag)
                if (cosA < 0.0) angleReset = true
            }

            val aD = alpha(D_CUTOFF, dtSec)
            val fdx = aD * dx + (1 - aD) * prevDx
            val fdy = aD * dy + (1 - aD) * prevDy

            val speed = sqrt(fdx * fdx + fdy * fdy)
            var cutoff = MIN_CUTOFF + BETA * speed
            if (angleReset) cutoff = MIN_CUTOFF

            val a = alpha(cutoff, dtSec)
            val fx = a * cur.x + (1 - a) * prevFx
            val fy = a * cur.y + (1 - a) * prevFy

            result.add(CanvasPoint(roundCoord(fx), roundCoord(fy), cur.pressure, cur.dtMs))
            prevFx = fx; prevFy = fy
            prevDx = fdx; prevDy = fdy
        }
        result.add(points[n - 1])
        return result
    }
}

// MARK: - 点简化（RDP）

object Simplify {
    const val EPSILON = 0.6
    private const val PRESSURE_JUMP = 80

    private fun perpDist(p: CanvasPoint, a: CanvasPoint, b: CanvasPoint): Double {
        val dx = (b.x - a.x).toDouble()
        val dy = (b.y - a.y).toDouble()
        if (dx == 0.0 && dy == 0.0) {
            return sqrt((p.x - a.x).toDouble().pow(2) + (p.y - a.y).toDouble().pow(2))
        }
        val cross = abs(dx * (a.y - p.y) - (a.x - p.x) * dy)
        return cross / sqrt(dx * dx + dy * dy)
    }

    /** RDP 简化；首末点与压力突变点强制保留。 */
    fun simplify(points: List<CanvasPoint>, epsilon: Double = EPSILON): List<CanvasPoint> {
        val n = points.size
        if (n <= 2) return points
        val keep = sortedSetOf(0, n - 1)
        for (i in 1 until n) {
            if (abs(points[i].pressure - points[i - 1].pressure) > PRESSURE_JUMP) {
                keep.add(i); keep.add(i - 1)
            }
        }
        val marked = BooleanArray(n)
        marked[0] = true; marked[n - 1] = true
        for (k in keep) marked[k] = true

        fun rdp(first: Int, last: Int) {
            if (last <= first + 1) return
            var maxDist = -1.0
            var index = -1
            for (i in first + 1 until last) {
                if (marked[i]) continue
                val d = perpDist(points[i], points[first], points[last])
                if (d > maxDist) { maxDist = d; index = i }
            }
            if (maxDist > epsilon && index != -1) {
                marked[index] = true
                rdp(first, index)
                rdp(index, last)
            }
        }

        val sortedKeep = keep.toList()
        for (i in 0 until sortedKeep.size - 1) {
            rdp(sortedKeep[i], sortedKeep[i + 1])
        }
        return points.filterIndexed { idx, _ -> marked[idx] }
    }
}

// MARK: - 笔宽映射

object StrokeWidth {
    const val GAMMA = 0.7

    /** 笔宽档位（前端 7.3）：基准宽度 mm，随 widthScale 设备系数缩放。 */
    val STROKE_WIDTHS_MM = doubleArrayOf(0.5, 1.0, 1.8, 3.0, 5.0)

    /** 默认笔宽档位索引（1.0mm）。 */
    const val DEFAULT_WIDTH_INDEX = 1

    /** 按档位索引取基准笔宽（mm）并乘设备系数（前端 7.3）。 */
    fun strokeWidthMm(level: Int, scale: Double = 1.0): Double {
        val idx = level.coerceIn(0, STROKE_WIDTHS_MM.size - 1)
        return STROKE_WIDTHS_MM[idx] * scale
    }

    /** 变换后笔宽按缩放比平方根调整（前端 6.4），避免缩放后粗细失真。 */
    fun transformWidth(width: Double, scaleRatio: Double): Double {
        if (scaleRatio <= 0.0) return width
        return width * kotlin.math.sqrt(scaleRatio)
    }

    fun widthAt(base: Double, pressure01: Double, gamma: Double = GAMMA): Double {
        val p = pressure01.coerceIn(0.0, 1.0)
        return base * (0.3 + 0.7 * p.pow(gamma))
    }

    /** 整条笔画每点宽度；起笔 50% 渐入、收笔 30% 衰减。 */
    fun widths(points: List<CanvasPoint>, base: Double, fixedWidth: Boolean = false): List<Double> {
        val n = points.size
        if (n == 0) return emptyList()
        if (fixedWidth) return List(n) { base }
        val out = ArrayList<Double>(n)
        for ((i, p) in points.withIndex()) {
            var w = widthAt(base, p.pressure / 255.0)
            if (i < 2) w *= (0.5 + 0.25 * i)
            if (i >= n - 3) {
                val k = n - 1 - i
                val fade = when (k) { 2 -> 1.0; 1 -> 0.65; else -> 0.30 }
                w *= fade
            }
            out.add(w)
        }
        return out
    }
}
