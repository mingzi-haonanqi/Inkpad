// 砚 Inkpad · Eraser（Kotlin）
// 橡皮擦：命中索引与三级擦除（前端 6.5、7.3）。
//
// 命中判定（前端 6.5）：
//   - 页内网格索引，单元 256pt，单页约 2000 笔无需 R 树
//   - 橡皮擦命中距离 < max(橡皮半径, 笔画笔宽)
//
// 参数与 Python 参考实现（reference/canvas_core/eraser.py）及测试向量
// （contract-cases/canvas_core_cases.json）保持一致。

package com.inkpad.canvas

import kotlin.math.sqrt

// MARK: - 橡皮擦常量（前端 7.3）

/** 命中索引网格单元（前端 6.5）：256pt。 */
const val GRID_CELL_PT = 256

/** 橡皮大小档位（前端 7.3）：基准半径 pt。 */
val ERASER_RADII_PT = intArrayOf(4, 8, 12, 24, 48, 64)

/** 默认橡皮半径档位索引（12pt）。 */
const val DEFAULT_RADIUS_INDEX = 2

/** 橡皮半径连续调节范围（前端 7.3）：4–64pt。 */
const val ERASER_RADIUS_MIN_PT = 4.0
const val ERASER_RADIUS_MAX_PT = 64.0

/** 按档位索引取基准半径并乘缩放系数（前端 7.3）。 */
fun eraserRadiusPt(level: Int, scale: Double = 1.0): Double {
    val idx = level.coerceIn(0, ERASER_RADII_PT.size - 1)
    return ERASER_RADII_PT[idx] * scale
}

/** 细调滑杆连续值钳制到 4–64pt（前端 7.3）。 */
fun clampRadiusPt(radiusPt: Double): Double =
    radiusPt.coerceIn(ERASER_RADIUS_MIN_PT, ERASER_RADIUS_MAX_PT)

// MARK: - 笔画视图（命中索引依赖的轻量结构）

/**
 * 命中索引所需的笔画视图：只暴露命中判定需要的字段（bbox 与点序列），
 * 不依赖契约 StrokeDTO（避免算法层耦合传输 DTO）。
 */
data class StrokeHitView(
    val id: String,
    val baseWidthMm: Double,
    val points: List<CanvasPoint>,
) {
    /** 笔画包围盒 (x, y, w, h)，空笔画返回 (0,0,0,0)。 */
    val bbox: IntArray
        get() {
            if (points.isEmpty()) return intArrayOf(0, 0, 0, 0)
            var x0 = points[0].x; var y0 = points[0].y
            var x1 = points[0].x; var y1 = points[0].y
            for (p in points) {
                if (p.x < x0) x0 = p.x
                if (p.y < y0) y0 = p.y
                if (p.x > x1) x1 = p.x
                if (p.y > y1) y1 = p.y
            }
            return intArrayOf(x0, y0, x1 - x0, y1 - y0)
        }
}

// MARK: - 命中索引（网格）

/** 页内网格命中索引（前端 6.5）。 */
class StrokeIndex {
    private val cells = HashMap<Pair<Int, Int>, MutableList<StrokeHitView>>()

    private fun cell(x: Int, y: Int): Pair<Int, Int> = Pair(x / GRID_CELL_PT, y / GRID_CELL_PT)

    fun add(stroke: StrokeHitView) {
        val b = stroke.bbox
        val x0 = b[0]; val y0 = b[1]; val w = b[2]; val h = b[3]
        if (w == 0 && h == 0) {
            cells.getOrPut(cell(x0, y0)) { mutableListOf() }.add(stroke)
            return
        }
        val cx0 = x0 / GRID_CELL_PT; val cy0 = y0 / GRID_CELL_PT
        val cx1 = (x0 + w) / GRID_CELL_PT; val cy1 = (y0 + h) / GRID_CELL_PT
        for (cx in cx0..cx1) {
            for (cy in cy0..cy1) {
                cells.getOrPut(Pair(cx, cy)) { mutableListOf() }.add(stroke)
            }
        }
    }

    fun build(strokes: List<StrokeHitView>) {
        cells.clear()
        strokes.forEach { add(it) }
    }

    /** 返回命中点邻近网格单元内的候选笔画（去重）。 */
    fun candidates(x: Int, y: Int, radiusPt: Double = 0.0): List<StrokeHitView> {
        val r = maxOf(0.0, radiusPt)
        val span = (r / GRID_CELL_PT).toInt() + 1
        val cx = x / GRID_CELL_PT; val cy = y / GRID_CELL_PT
        val seen = HashSet<Int>()
        val result = ArrayList<StrokeHitView>()
        for (dx in -span..span) {
            for (dy in -span..span) {
                val bucket = cells[Pair(cx + dx, cy + dy)] ?: continue
                for (s in bucket) {
                    if (seen.add(s.hashCode())) result.add(s)
                }
            }
        }
        return result
    }
}

// MARK: - 命中判定

/** 点到线段 AB 的最短距离。 */
private fun pointSegmentDistance(px: Int, py: Int, ax: Int, ay: Int, bx: Int, by: Int): Double {
    val dx = (bx - ax).toDouble()
    val dy = (by - ay).toDouble()
    if (dx == 0.0 && dy == 0.0) {
        return sqrt(((px - ax) * (px - ax) + (py - ay) * (py - ay)).toDouble())
    }
    var t = ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)
    t = t.coerceIn(0.0, 1.0)
    val cx = ax + t * dx
    val cy = ay + t * dy
    return sqrt(((px - cx) * (px - cx) + (py - cy) * (py - cy)).toDouble())
}

/** 点到笔画的最短距离（页面坐标，定点）。 */
private fun distanceToStroke(x: Int, y: Int, stroke: StrokeHitView): Double {
    val pts = stroke.points
    if (pts.isEmpty()) return Double.POSITIVE_INFINITY
    if (pts.size == 1) {
        val p = pts[0]
        return sqrt(((x - p.x) * (x - p.x) + (y - p.y) * (y - p.y)).toDouble())
    }
    var best = Double.POSITIVE_INFINITY
    for (i in 0 until pts.size - 1) {
        val a = pts[i]; val b = pts[i + 1]
        val d = pointSegmentDistance(x, y, a.x, a.y, b.x, b.y)
        if (d < best) best = d
    }
    return best
}

/** 笔画笔宽（pt）。baseWidthMm 换算为 pt（1mm = 72/25.4 ≈ 2.8346pt）。 */
private fun strokeWidthPt(stroke: StrokeHitView): Double =
    stroke.baseWidthMm * (72.0 / 25.4)

/** 一级擦除：点选命中单笔。命中判定距离 < max(橡皮半径, 笔画笔宽)。 */
fun hitSingle(x: Int, y: Int, strokes: List<StrokeHitView>, radiusPt: Double): StrokeHitView? {
    val index = StrokeIndex()
    index.build(strokes)
    var best: StrokeHitView? = null
    var bestDist = Double.POSITIVE_INFINITY
    for (s in index.candidates(x, y, radiusPt)) {
        val d = distanceToStroke(x, y, s)
        val threshold = maxOf(radiusPt, strokeWidthPt(s))
        if (d < threshold && d < bestDist) {
            bestDist = d
            best = s
        }
    }
    return best
}

/** 二级擦除：选区擦除，返回与选区包围盒相交/包含的笔画。 */
fun hitRegion(region: IntArray, strokes: List<StrokeHitView>): List<StrokeHitView> {
    val rx = region[0]; val ry = region[1]; val rw = region[2]; val rh = region[3]
    val rx1 = rx + rw; val ry1 = ry + rh
    val result = ArrayList<StrokeHitView>()
    for (s in strokes) {
        val b = s.bbox
        val sx = b[0]; val sy = b[1]; val sw = b[2]; val sh = b[3]
        val sx1 = sx + sw; val sy1 = sy + sh
        if (sx1 < rx || rx1 < sx || sy1 < ry || ry1 < sy) continue
        result.add(s)
    }
    return result
}

/** 三级擦除：清页，返回全部笔画。 */
fun hitAll(strokes: List<StrokeHitView>): List<StrokeHitView> = strokes.toList()
