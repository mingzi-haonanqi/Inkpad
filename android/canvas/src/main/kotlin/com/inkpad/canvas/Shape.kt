package com.inkpad.canvas

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 手绘图形规整（R20，M3-4）：草图识别为规则几何图形。
 *
 * 纯计算层：手绘点集 → 几何特征（周长/面积/包围盒/弓高）→ 分类（圆/椭圆/
 * 矩形/直线/抛物线/三角形）→ 规整参数。低置信度静默不生成。
 */
object Shape {
    const val SHAPE_CONFIDENCE_THRESHOLD = 0.55

    enum class Kind { CIRCLE, ELLIPSE, RECTANGLE, LINE, PARABOLA, TRIANGLE }

    data class ShapeParams(
        val kind: Kind,
        val confidence: Double,
        val values: List<Double>,
    )

    data class ShapeResult(val ok: Boolean, val params: ShapeParams? = null)

    private fun bbox(points: List<CanvasPoint>): DoubleArray {
        val xs = points.map { it.x.toDouble() }
        val ys = points.map { it.y.toDouble() }
        return doubleArrayOf(xs.minOrNull()!!, ys.minOrNull()!!, xs.maxOrNull()!!, ys.maxOrNull()!!)
    }

    private fun centroid(points: List<CanvasPoint>): Pair<Double, Double> {
        if (points.isEmpty()) return 0.0 to 0.0
        return (points.sumOf { it.x.toDouble() } / points.size) to
               (points.sumOf { it.y.toDouble() } / points.size)
    }

    private fun polylineLength(points: List<CanvasPoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += hypot((points[i].x - points[i - 1].x).toDouble(),
                           (points[i].y - points[i - 1].y).toDouble())
        }
        return total
    }

    private fun polygonArea(points: List<CanvasPoint>): Double {
        val n = points.size
        if (n < 3) return 0.0
        var s = 0.0
        for (i in 0 until n) {
            val j = (i + 1) % n
            s += points[i].x.toDouble() * points[j].y - points[j].x.toDouble() * points[i].y
        }
        return abs(s) / 2.0
    }

    private fun isClosed(points: List<CanvasPoint>, closeRatio: Double = 0.2): Boolean {
        if (points.size < 3) return false
        val (minX, minY, maxX, maxY) = bbox(points)
        val diag = hypot(maxX - minX, maxY - minY)
        if (diag == 0.0) return false
        val d = hypot((points[0].x - points[points.size - 1].x).toDouble(),
                      (points[0].y - points[points.size - 1].y).toDouble())
        return d < diag * closeRatio
    }

    fun classifyShape(points: List<CanvasPoint>): ShapeResult {
        val n = points.size
        if (n < 2) return ShapeResult(false)

        val (minX, minY, maxX, maxY) = bbox(points)
        val w = maxX - minX
        val h = maxY - minY
        if (w == 0.0 && h == 0.0) return ShapeResult(false)
        val diag = hypot(w, h)
        if (diag == 0.0) return ShapeResult(false)

        polylineLength(points) // 触发计算（长度用于后续特征，此处保留一致性）
        val closed = isClosed(points)
        val (cx, cy) = centroid(points)
        val aspect = if (h != 0.0) w / h else Double.POSITIVE_INFINITY

        if (closed) {
            val area = polygonArea(points)
            val bboxArea = w * h
            val roundness = if (bboxArea > 0.0) area / bboxArea else 0.0

            // 圆/椭圆：长宽比接近 1 且圆度高
            if (aspect in 0.75..(1.0 / 0.75)) {
                val r = (w + h) / 4.0
                if (abs(w - h) / max(w, h) < 0.2) {
                    val conf = min(1.0, roundness / 0.785)
                    if (conf >= SHAPE_CONFIDENCE_THRESHOLD) {
                        return ShapeResult(true, ShapeParams(Kind.CIRCLE, conf, listOf(cx, cy, r)))
                    }
                }
                val conf = min(1.0, roundness / 0.785)
                if (conf >= SHAPE_CONFIDENCE_THRESHOLD) {
                    return ShapeResult(true, ShapeParams(Kind.ELLIPSE, conf, listOf(cx, cy, w / 2, h / 2)))
                }
            }

            // 矩形
            if (roundness > 0.6 && !(aspect in 0.85..(1.0 / 0.85))) {
                val conf = min(1.0, roundness)
                if (conf >= SHAPE_CONFIDENCE_THRESHOLD) {
                    return ShapeResult(true, ShapeParams(Kind.RECTANGLE, conf, listOf(minX, minY, w, h)))
                }
            }

            // 三角形
            if (roundness in 0.3..0.6) {
                val conf = min(1.0, 0.5 / max(roundness, 1e-6))
                if (conf >= SHAPE_CONFIDENCE_THRESHOLD) {
                    val a = points[0]
                    val b = points[n / 2]
                    val c = points[n - 1]
                    return ShapeResult(true, ShapeParams(
                        Kind.TRIANGLE, conf,
                        listOf(a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(),
                               c.x.toDouble(), c.y.toDouble())))
                }
            }
            return ShapeResult(false)
        }

        // 开放曲线：直线 vs 抛物线（弓高判定）
        val x0 = points[0].x.toDouble(); val y0 = points[0].y.toDouble()
        val x1 = points[n - 1].x.toDouble(); val y1 = points[n - 1].y.toDouble()
        val chordDx = x1 - x0; val chordDy = y1 - y0
        val chordLen = hypot(chordDx, chordDy)
        if (chordLen == 0.0) return ShapeResult(false)

        var maxSag = 0.0
        var vertexIdx = 0
        for ((i, p) in points.withIndex()) {
            val d = abs((chordDy * (p.x - x0) - chordDx * (p.y - y0)) / chordLen)
            if (d > maxSag) { maxSag = d; vertexIdx = i }
        }
        val sagRatio = maxSag / chordLen

        // 直线：弓高 < 2.5% 弦长
        val lineSagRatio = 0.025
        if (sagRatio < lineSagRatio) {
            val straightness = 1.0 - sagRatio / lineSagRatio
            return ShapeResult(true, ShapeParams(
                Kind.LINE, straightness, listOf(x0, y0, x1, y1)))
        }

        // 抛物线
        val vx = points[vertexIdx].x.toDouble()
        val vy = points[vertexIdx].y.toDouble()
        if (vx !in min(x0, x1)..max(x0, x1)) return ShapeResult(false)
        val conf = min(1.0, sagRatio / 0.25)
        if (conf >= SHAPE_CONFIDENCE_THRESHOLD) {
            val denom = (x0 - vx) * (x0 - vx)
            val a = if (denom != 0.0) (y0 - vy) / denom else 0.0
            return ShapeResult(true, ShapeParams(Kind.PARABOLA, conf, listOf(vx, vy, a)))
        }
        return ShapeResult(false)
    }

    fun generateShape(points: List<CanvasPoint>, confidence: Double): ShapeResult {
        if (confidence < SHAPE_CONFIDENCE_THRESHOLD) return ShapeResult(false)
        return classifyShape(points)
    }

    fun shapeKindName(kind: Kind): String = kind.name.lowercase()
}
