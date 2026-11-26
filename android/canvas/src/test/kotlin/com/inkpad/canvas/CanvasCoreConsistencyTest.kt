// 砚 Inkpad · M0-3 双端一致性基线测试（JUnit）
//
// 读取 contract-cases/canvas_core_cases.json（与 iOS XCTest、Python 参考实现
// 共享同一份测试向量，单一副本），断言双端算法输出一致：
//   1. 平滑输出坐标逐点偏差 ≤1 定点单位
//   2. 预测点坐标偏差 ≤1
//   3. 整条笔画笔宽偏差 ≤2%
//   4. 简化后点数完全相同
//
// 运行方式：gradlew test（本地 JVM 单测，不依赖 Android 设备/UI Framework）。

package com.inkpad.canvas

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CanvasCoreConsistencyTest {

    /** 从测试向量 JSON 读取用例（与 Python/Swift 共享同一文件）。 */
    private fun loadCases(): JSONArray {
        // 测试向量位于仓库根 contract-cases/canvas_core_cases.json。
        // 通过系统属性 contract.cases.path 注入绝对路径；未注入时回落相对路径。
        val path = System.getProperty("contract.cases.path")
            ?: "../contract-cases/canvas_core_cases.json"
        val text = File(path).readText(Charsets.UTF_8)
        return JSONObject(text).getJSONArray("cases")
    }

    private fun toPoints(specs: JSONArray): List<CanvasPoint> {
        return (0 until specs.length()).map { i ->
            val s = specs.getJSONObject(i)
            CanvasPoint(
                x = s.getInt("x"),
                y = s.getInt("y"),
                pressure = s.optInt("pressure", 100),
                dtMs = s.optInt("dt_ms", 8),
            )
        }
    }

    /** 一致性断言一：平滑完整输出序列，逐点坐标偏差 ≤ tolerance。 */
    @Test
    fun smoothingConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "smoothing.smooth_full") continue
            val pts = toPoints(c.getJSONArray("input_points"))
            val out = Smoothing.smooth(pts)
            val exp = c.getJSONArray("expected_points")
            val tol = c.optInt("tolerance", 1)
            assertEquals("平滑点数不一致", exp.length(), out.size)
            for (j in 0 until exp.length()) {
                val e = exp.getJSONObject(j)
                assertTrue("点[$j] x 偏差超阈值", Math.abs(out[j].x - e.getInt("x")) <= tol)
                assertTrue("点[$j] y 偏差超阈值", Math.abs(out[j].y - e.getInt("y")) <= tol)
            }
        }
    }

    /** 一致性断言二：预测点坐标偏差 ≤ tolerance。 */
    @Test
    fun predictionConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "sampling.predict_next") continue
            val pts = toPoints(c.getJSONArray("input_points"))
            val out = Sampling.predictNext(pts, c.optInt("frames", 1))
                ?: throw AssertionError("预测点不应为 null")
            val exp = c.getJSONObject("expected")
            val tol = c.optInt("tolerance", 0)
            assertTrue("预测 x 偏差超阈值", Math.abs(out.x - exp.getInt("x")) <= tol)
            assertTrue("预测 y 偏差超阈值", Math.abs(out.y - exp.getInt("y")) <= tol)
        }
    }

    /** 一致性断言三：整条笔画逐点笔宽偏差 ≤2%。 */
    @Test
    fun widthConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "width.widths_for_stroke") continue
            val pts = toPoints(c.getJSONArray("input_points"))
            val base = c.getDouble("base")
            val out = StrokeWidth.widths(pts, base)
            val exp = c.getJSONArray("expected_widths")
            val tolPct = c.optDouble("tolerance_pct", 2.0)
            assertEquals("笔宽点数不一致", exp.length(), out.size)
            for (j in 0 until exp.length()) {
                val dev = Math.abs(out[j] - exp.getDouble(j)) / base * 100.0
                assertTrue("点[$j] 笔宽偏差 $dev% 超阈值", dev <= tolPct)
            }
        }
    }

    /** 一致性断言四：简化后点数完全相同。 */
    @Test
    fun simplifyConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "simplify.simplify") continue
            val pts = toPoints(c.getJSONArray("input_points"))
            val out = Simplify.simplify(pts, c.getDouble("epsilon"))
            val expKept = c.getJSONArray("expected_kept_indices")
            val kept = out.map { p -> pts.indexOf(p) }
            assertEquals("简化保留点索引不一致", expKept.length(), kept.size)
            for (j in 0 until expKept.length()) {
                assertEquals("简化保留点[$j] 不一致", expKept.getInt(j), kept[j])
            }
        }
    }
}
