package com.inkpad.canvas

import kotlin.math.roundToInt

/**
 * 智能排版（R11，M3-1）：套索选区笔迹的整行/整段重排。
 *
 * 纯计算层：输入选区笔迹，输出重排后的坐标映射与逆映射。
 * 不改动笔迹本身，由调用方决定是否落笔、是否入撤销栈。
 *
 * 对应设计 3.4「R11 智能排版」：仅选区生效、可预览、可撤销。
 */
object Layout {
    /** 行距 = 行高 × 1.6。 */
    const val LINE_GAP_RATIO = 1.6

    /** 段首缩进 = 2 × 行高。 */
    const val INDENT_FACTOR = 2.0

    /** 最小行高（防零散点异常）。 */
    const val MIN_LINE_HEIGHT = 24.0

    /** 一行：基线 y、行内点、x 范围与行高。 */
    class LineBox(
        var y: Double,
        val points: MutableList<CanvasPoint> = mutableListOf(),
    ) {
        var xMin: Double = 0.0
        var xMax: Double = 0.0
        var yMin: Double = 0.0
        var yMax: Double = 0.0

        val height: Double
            get() = maxOf(MIN_LINE_HEIGHT, yMax - yMin)
    }

    /** 排版结果：笔迹 id → 新坐标列表。 */
    class LayoutResult {
        val mapping: MutableMap<String, List<CanvasPoint>> = mutableMapOf()
        val lines: MutableList<LineBox> = mutableListOf()
        var lineHeight: Double = MIN_LINE_HEIGHT
        var changed: Boolean = false
    }

    /** 行聚类：按 y 排序后，相邻点 y 差超过 band 断行。 */
    private fun clusterLines(points: List<CanvasPoint>, band: Double): List<LineBox> {
        if (points.isEmpty()) return emptyList()
        val ordered = points.sortedWith(compareBy({ it.y }, { it.x }))
        val lines = mutableListOf<LineBox>()
        for (p in ordered) {
            var placed = false
            for (line in lines) {
                if (kotlin.math.abs(p.y - line.y) <= band) {
                    line.points.add(p)
                    line.y = (line.y * (line.points.size - 1) + p.y) / line.points.size
                    placed = true
                    break
                }
            }
            if (!placed) {
                lines.add(LineBox(p.y.toDouble()).also { it.points.add(p) })
            }
        }
        for (line in lines) {
            val xs = line.points.map { it.x.toDouble() }
            val ys = line.points.map { it.y.toDouble() }
            line.xMin = xs.minOrNull() ?: 0.0
            line.xMax = xs.maxOrNull() ?: 0.0
            line.yMin = ys.minOrNull() ?: 0.0
            line.yMax = ys.maxOrNull() ?: 0.0
        }
        lines.sortBy { it.y }
        return lines
    }

    /** 估算行高：各行「字高」的中位数。 */
    private fun lineHeightOf(lines: List<LineBox>): Double {
        if (lines.isEmpty()) return MIN_LINE_HEIGHT
        val heights = lines.map { it.height }.sorted()
        return heights[heights.size / 2]
    }

    private fun clamp(v: Double): Int = v.roundToInt().coerceIn(0, 32767)

    /**
     * 对选区笔迹做智能排版，返回新坐标映射。
     * @param band 行聚类 y 容差
     * @param indentFirst 是否段首缩进
     */
    fun layoutSelection(
        strokes: List<InkStroke>,
        band: Double = 24.0,
        indentFirst: Boolean = true,
    ): LayoutResult {
        val result = LayoutResult()
        if (strokes.isEmpty()) return result

        val points = strokes.flatMap { it.points }
        val lines = clusterLines(points, band)
        if (lines.isEmpty()) return result

        val lineHeight = lineHeightOf(lines)
        result.lineHeight = lineHeight
        result.lines.addAll(lines)

        val leftAnchor = lines.minOf { it.xMin }
        val targetGap = lineHeight * LINE_GAP_RATIO
        val firstY = lines[0].y

        val yShift = DoubleArray(lines.size)
        for (i in lines.indices) {
            val targetY = firstY + i * targetGap
            yShift[i] = targetY - lines[i].y
        }

        fun assignLine(p: CanvasPoint): Int {
            var best = 0
            var bestD = kotlin.math.abs(p.y - lines[0].y)
            for (i in lines.indices) {
                val d = kotlin.math.abs(p.y - lines[i].y)
                if (d < bestD) { bestD = d; best = i }
            }
            return best
        }

        for (s in strokes) {
            val newPts = mutableListOf<CanvasPoint>()
            for (p in s.points) {
                val li = assignLine(p)
                val line = lines[li]
                var newX = p.x - line.xMin + leftAnchor
                val newY = p.y + yShift[li]
                if (indentFirst && li == 0) {
                    newX += lineHeight * INDENT_FACTOR
                }
                val nx = clamp(newX)
                val ny = clamp(newY)
                newPts.add(CanvasPoint(nx, ny, p.pressure, p.dtMs))
                if (nx != p.x || ny != p.y) result.changed = true
            }
            result.mapping[s.id] = newPts
        }
        return result
    }

    /** 还原映射：{id: 原始 points}，供撤销栈还原原稿。 */
    fun layoutUndoTarget(strokes: List<InkStroke>): Map<String, List<CanvasPoint>> =
        strokes.associate { it.id to it.points.toList() }
}
