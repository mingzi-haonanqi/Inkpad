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

import com.inkpad.contract.PaperTemplate
import com.inkpad.render.ContentBounds
import com.inkpad.render.PageMetrics
import com.inkpad.render.PdfBackground
import com.inkpad.render.Viewport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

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

    // MARK: - M1-1 视口变换与无限画布

    /** 屏幕坐标 ↔ 页面坐标往返一致（偏差 ≤1/scale）。 */
    @Test
    fun viewportRoundtrip() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "viewport.roundtrip") continue
            val vp = Viewport(c.getDouble("scale"), c.getInt("offset_x"), c.getInt("offset_y"))
            val sps = c.getJSONArray("screen_points")
            for (j in 0 until sps.length()) {
                val sp = sps.getJSONObject(j)
                val (px, py) = vp.screenToPage(sp.getDouble("sx"), sp.getDouble("sy"))
                val (sx2, sy2) = vp.pageToScreen(px, py)
                val err = maxOf(
                    Math.abs(sx2 - sp.getDouble("sx")),
                    Math.abs(sy2 - sp.getDouble("sy")),
                )
                assertTrue("往返误差超阈值", err <= 1.0 / vp.scale + 1e-9)
            }
        }
    }

    /** 以锚点缩放后锚点页面坐标不变。 */
    @Test
    fun viewportZoomAnchor() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "viewport.zoom_anchor") continue
            val vp = Viewport(c.getDouble("scale"), c.getInt("offset_x"), c.getInt("offset_y"))
            val anchor = c.getJSONObject("anchor")
            val ax = anchor.getDouble("sx"); val ay = anchor.getDouble("sy")
            val (px0, py0) = vp.screenToPage(ax, ay)
            val vp2 = vp.zoom(c.getDouble("factor"), ax, ay)
            val (px1, py1) = vp2.screenToPage(ax, ay)
            assertEquals("锚点 x 漂移", px0, px1)
            assertEquals("锚点 y 漂移", py0, py1)
        }
    }

    /** 100 次往返平移后 offset 归零（无漂移）。 */
    @Test
    fun viewportTranslateRoundtrip() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "viewport.translate_roundtrip") continue
            var vp = Viewport(c.getDouble("scale"), 0, 0)
            val dx = c.getDouble("dx"); val dy = c.getDouble("dy")
            val times = c.getInt("times")
            repeat(times) { vp = vp.translate(dx, dy) }
            repeat(times) { vp = vp.translate(-dx, -dy) }
            assertEquals("offsetX 漂移", 0, vp.offsetX)
            assertEquals("offsetY 漂移", 0, vp.offsetY)
        }
    }

    /** 内容包围盒动态增长。 */
    @Test
    fun boundsGrowth() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "bounds.growth") continue
            val cb = ContentBounds()
            val pts = c.getJSONArray("points")
            for (j in 0 until pts.length()) {
                val p = pts.getJSONObject(j)
                cb.include(p.getInt("x"), p.getInt("y"))
            }
            val e = c.getJSONObject("expected")
            assertEquals(e.getInt("min_x"), cb.minX)
            assertEquals(e.getInt("min_y"), cb.minY)
            assertEquals(e.getInt("max_x"), cb.maxX)
            assertEquals(e.getInt("max_y"), cb.maxY)
            assertEquals(e.getInt("width"), cb.width)
            assertEquals(e.getInt("height"), cb.height)
        }
    }

    /** 导出裁切边界（内容包围盒+留白，不含空白）。 */
    @Test
    fun boundsExportCrop() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "bounds.export_crop") continue
            val b = c.getJSONObject("bounds")
            val cb = ContentBounds()
            cb.include(b.getInt("min_x"), b.getInt("min_y"))
            cb.include(b.getInt("max_x"), b.getInt("max_y"))
            val crop = cb.exportCrop(c.getInt("margin")) ?: throw AssertionError("导出裁切不应为 null")
            val e = c.getJSONObject("expected")
            assertEquals(e.getInt("x"), crop.x)
            assertEquals(e.getInt("y"), crop.y)
            assertEquals(e.getInt("w"), crop.w)
            assertEquals(e.getInt("h"), crop.h)
        }
    }

    /** A4 物理尺寸(mm) → 定点坐标。 */
    @Test
    fun metricsMmToPoints() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "metrics.mm_to_points") continue
            val m = PageMetrics(c.getDouble("width_mm"), c.getDouble("height_mm"))
            val e = c.getJSONObject("expected")
            assertEquals(e.getInt("width_points"), m.widthPoints)
            assertEquals(e.getInt("height_points"), m.heightPoints)
        }
    }

    // MARK: - M1-2 笔刷工具

    private fun toolOf(name: String): BrushTool = when (name) {
        "pen" -> BrushTool.PEN
        "pencil" -> BrushTool.PENCIL
        "highlighter" -> BrushTool.HIGHLIGHTER
        "laser" -> BrushTool.LASER
        "eraser" -> BrushTool.ERASER
        else -> throw AssertionError("未知笔型 $name")
    }

    /** 笔型质感参数与 Python 参考实现一致。 */
    @Test
    fun brushSpecConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "brush.spec") continue
            val spec = BrushSpecs.spec(toolOf(c.getString("tool")))
            val e = c.getJSONObject("expected")
            assertEquals("pressure_sensitive", e.getBoolean("pressure_sensitive"), spec.pressureSensitive)
            assertEquals("fixed_width", e.getBoolean("fixed_width"), spec.fixedWidth)
            assertEquals("edge", e.getString("edge"), spec.edge.name.lowercase())
            assertEquals("blend", e.getString("blend"), spec.blend.name.lowercase())
            if (e.has("grain_alpha")) assertEquals("grain_alpha", e.getDouble("grain_alpha"), spec.grainAlpha, 1e-9)
            if (e.has("glow_radius")) assertEquals("glow_radius", e.getDouble("glow_radius"), spec.glowRadius, 1e-9)
            if (e.has("wide_band")) assertEquals("wide_band", e.getDouble("wide_band"), spec.wideBand, 1e-9)
            assertEquals("inks", e.getBoolean("inks"), spec.inks)
            if (e.has("fade_out_ms")) assertEquals("fade_out_ms", e.getInt("fade_out_ms"), spec.fadeOutMs)
        }
    }

    /** 荧光笔按色值明暗选混合模式。 */
    @Test
    fun brushBlendModeConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "brush.blend_mode") continue
            val out = blendModeFor(toolOf(c.getString("tool")), c.getString("color"))
            assertEquals("blend_mode", c.getString("expected"), out.name.lowercase())
        }
    }

    /** 亮色判定（Rec.709 感知亮度 > 128）。 */
    @Test
    fun brushIsLightConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "brush.is_light") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("is_light ${sc.getString("color")}", sc.getBoolean("expected"),
                    isLightColor(sc.getString("color")))
            }
        }
    }

    /** 荧光笔/激光笔固定宽幅，逐点与参考实现一致。 */
    @Test
    fun brushStrokeWidthsConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "brush.stroke_widths") continue
            val pts = toPoints(c.getJSONArray("input_points"))
            val out = strokeWidths(toolOf(c.getString("tool")), c.getDouble("base"), pts)
            val exp = c.getJSONArray("expected_widths")
            assertEquals("点数不一致", exp.length(), out.size)
            for (j in 0 until exp.length()) {
                assertEquals("点[$j] 宽", exp.getDouble(j), out[j], 1e-9)
            }
        }
    }

    /** 激光笔淡出透明度曲线与参考实现一致。 */
    @Test
    fun laserAlphaConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "brush.laser_alpha") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("elapsed ${sc.getDouble("elapsed_ms")}", sc.getDouble("expected"),
                    laserAlpha(sc.getDouble("elapsed_ms")), 1e-9)
            }
        }
    }

    // MARK: - M1-3 橡皮擦

    private fun toStrokes(specs: JSONArray): List<StrokeHitView> {
        return (0 until specs.length()).map { i ->
            val s = specs.getJSONObject(i)
            StrokeHitView(
                id = s.getString("id"),
                baseWidthMm = s.getDouble("base_width_mm"),
                points = toPoints(s.getJSONArray("points")),
            )
        }
    }

    /** 橡皮半径档位与缩放系数，与参考实现一致。 */
    @Test
    fun eraserRadiusConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "eraser.radius") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = eraserRadiusPt(sc.getInt("level"), sc.optDouble("scale", 1.0))
                assertEquals("level ${sc.getInt("level")}", sc.getDouble("expected"), r, 1e-9)
            }
        }
    }

    /** 橡皮半径连续值钳制 4–64pt。 */
    @Test
    fun eraserRadiusClampConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "eraser.radius_clamp") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("radius ${sc.getDouble("radius")}", sc.getDouble("expected"),
                    clampRadiusPt(sc.getDouble("radius")), 1e-9)
            }
        }
    }

    /** 一级擦除：点选命中最近笔画。 */
    @Test
    fun eraserHitSingleConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "eraser.hit_single") continue
            val strokes = toStrokes(c.getJSONArray("strokes"))
            val out = hitSingle(c.getInt("x"), c.getInt("y"), strokes, c.getDouble("radius_pt"))
            if (c.isNull("expected")) {
                assertNull("应无命中", out)
            } else {
                assertNotNull("应命中", out)
                assertEquals("命中 id", c.getString("expected"), out!!.id)
            }
        }
    }

    /** 二级擦除：选区擦除命中。 */
    @Test
    fun eraserHitRegionConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "eraser.hit_region") continue
            val strokes = toStrokes(c.getJSONArray("strokes"))
            val region = c.getJSONArray("region")
            val r = intArrayOf(region.getInt(0), region.getInt(1), region.getInt(2), region.getInt(3))
            val out = hitRegion(r, strokes)
            val got = out.map { it.id }.sorted()
            val exp = (0 until c.getJSONArray("expected_ids").length())
                .map { c.getJSONArray("expected_ids").getString(it) }.sorted()
            assertEquals("选区命中", exp, got)
        }
    }

    /** 三级擦除：清页返回全部。 */
    @Test
    fun eraserHitAllConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "eraser.hit_all") continue
            val strokes = toStrokes(c.getJSONArray("strokes"))
            val out = hitAll(strokes)
            val got = out.map { it.id }.sorted()
            val exp = (0 until c.getJSONArray("expected_ids").length())
                .map { c.getJSONArray("expected_ids").getString(it) }.sorted()
            assertEquals("清页命中", exp, got)
        }
    }

    /** 网格索引：候选检索只返回相邻单元笔画。 */
    @Test
    fun eraserIndexConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "eraser.index") continue
            val strokes = toStrokes(c.getJSONArray("strokes"))
            val idx = StrokeIndex()
            idx.build(strokes)
            val out = idx.candidates(c.getInt("x"), c.getInt("y"), c.getDouble("radius_pt"))
            val got = out.map { it.id }.sorted()
            val exp = (0 until c.getJSONArray("expected_contains").length())
                .map { c.getJSONArray("expected_contains").getString(it) }.sorted()
            assertEquals("索引候选", exp, got)
        }
    }

    // MARK: - M1-4 笔粗细调节

    /** 笔宽档位与设备系数，与参考实现一致。 */
    @Test
    fun strokeWidthLevelConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "width.stroke_width_mm") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val w = StrokeWidth.strokeWidthMm(sc.getInt("level"), sc.optDouble("scale", 1.0))
                assertEquals("level ${sc.getInt("level")}", sc.getDouble("expected"), w, 1e-9)
            }
        }
    }

    /** 变换后笔宽按缩放比平方根调整。 */
    @Test
    fun strokeWidthTransformConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "width.transform_width") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val w = StrokeWidth.transformWidth(sc.getDouble("width"), sc.getDouble("scale_ratio"))
                assertEquals("ratio ${sc.getDouble("scale_ratio")}", sc.getDouble("expected"), w, 1e-9)
            }
        }
    }

    /** 无压感速度模拟压力，与参考实现一致。 */
    @Test
    fun simulatedPressureConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "width.simulated_pressure") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val p = Sampling.simulatedPressure(sc.getInt("dt_ms"))
                assertEquals("dt ${sc.getInt("dt_ms")}", sc.getDouble("expected"), p, 1e-9)
            }
        }
    }

    // MARK: - M1-5 撤销与重做

    private fun opKindOf(name: String): OpKind = when (name) {
        "add" -> OpKind.ADD
        "erase" -> OpKind.ERASE
        "transform" -> OpKind.TRANSFORM
        "pageOp" -> OpKind.PAGE_OP
        else -> throw AssertionError("未知操作类型 $name")
    }

    /** 撤销重做栈语义：记录→撤销→重做。 */
    @Test
    fun undoStackConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "undo.stack") continue
            val cluster = UndoRedoCluster()
            val ops = c.getJSONArray("ops")
            for (j in 0 until ops.length()) {
                val op = ops.getJSONObject(j)
                cluster.record(opKindOf(op.getString("kind")), op.getString("label"),
                    before = if (op.has("before")) strArray(op.getJSONArray("before")) else emptyList(),
                    after = if (op.has("after")) strArray(op.getJSONArray("after")) else emptyList())
            }
            val e = c.getJSONObject("expected")
            assertTrue("can_undo", cluster.canUndo == e.getBoolean("can_undo_after"))
            val op1 = cluster.undo()
            assertNotNull("undo 应非空", op1)
            assertEquals("undo 栈顶", e.getString("undo_top_label"), op1!!.label)
            assertTrue("can_redo", cluster.canRedo == e.getBoolean("can_redo_after_undo"))
            val op2 = cluster.redo()
            assertNotNull("redo 应非空", op2)
            assertEquals("redo 栈顶", e.getString("redo_top_label"), op2!!.label)
        }
    }

    /** 深度上限：每页 200 条，超出丢弃最旧。 */
    @Test
    fun undoDepthConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "undo.depth") continue
            val cluster = UndoRedoCluster()
            repeat(c.getInt("n")) { cluster.record(OpKind.ADD, "op$it") }
            val e = c.getJSONObject("expected")
            assertEquals("深度", e.getInt("depth_after"), cluster.depth)
            assertTrue("can_undo", cluster.canUndo == e.getBoolean("can_undo"))
            assertEquals("上限", UndoRedoCluster.MAX_OPS_PER_PAGE, cluster.depth)
        }
    }

    /** 新操作清空 redo 栈。 */
    @Test
    fun undoClearRedoConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "undo.clear_redo") continue
            val cluster = UndoRedoCluster()
            cluster.record(OpKind.ADD, "a")
            cluster.undo()
            assertTrue("undo 后应可 redo", cluster.canRedo)
            cluster.record(OpKind.ADD, "b")
            assertTrue("新操作后 redo 应清空",
                cluster.canRedo == c.getJSONObject("expected").getBoolean("can_redo_after_newop"))
        }
    }

    /** 手势判定：双指轻点撤销 / 三指轻点重做。 */
    @Test
    fun undoGestureConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "undo.gesture") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val u = isUndoTap(sc.getInt("finger_count"), sc.getDouble("interval_ms"), sc.getDouble("distance_pt"))
                val r = isRedoTap(sc.getInt("finger_count"), sc.getDouble("interval_ms"), sc.getDouble("distance_pt"))
                when (sc.getString("expected")) {
                    "undo" -> { assertTrue("应判 undo", u); assertTrue("不应判 redo", !r) }
                    "redo" -> { assertTrue("应判 redo", r); assertTrue("不应判 undo", !u) }
                    else -> { assertTrue("应判 none", !u); assertTrue("应判 none", !r) }
                }
            }
        }
    }

    @Test
    fun palmIsAreaConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "palm.is_palm_area") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = PalmRejection.isPalmArea(sc.getDouble("area_cm2"), sc.getBoolean("has_pressure"))
                assertEquals("area ${sc.getDouble("area_cm2")}", sc.getBoolean("expected"), r)
            }
        }
    }

    @Test
    fun palmTimingConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "palm.suspicious_timing") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = PalmRejection.suspiciousTiming(sc.getDouble("finger_t_ms"), sc.getDouble("pen_down_t_ms"))
                assertEquals("finger ${sc.getDouble("finger_t_ms")}", sc.getBoolean("expected"), r)
            }
        }
    }

    @Test
    fun palmHardwareConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "palm.hardware") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val rej = PalmRejection.PalmRejector(PalmRejection.PalmMode.ON)
                if (sc.getBoolean("pen_active")) rej.penDown(100.0)
                assertEquals("pen_active ${sc.getBoolean("pen_active")}",
                    sc.getBoolean("expected_accept_finger"), rej.acceptsFingerWhilePenActive())
            }
        }
    }

    @Test
    fun palmClassifyConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "palm.classify") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val rej = PalmRejection.PalmRejector(PalmRejection.PalmMode.ON)
                if (sc.getBoolean("pen_active")) rej.penDown(100.0)
                val t = PalmRejection.RawTouch(0.0, 0.0, 0.0, sc.getString("touch_type"),
                    areaCm2 = sc.optDouble("area_cm2", 0.0), hasPressure = sc.optBoolean("has_pressure", false))
                assertEquals("type ${sc.getString("touch_type")}",
                    sc.getString("expected"), rej.classify(t).name.lowercase())
            }
        }
    }

    @Test
    fun palmModeOffConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "palm.mode_off") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val mode = if (sc.getString("mode") == "off") PalmRejection.PalmMode.OFF else PalmRejection.PalmMode.ON
                val rej = PalmRejection.PalmRejector(mode)
                rej.penDown(sc.getDouble("pen_down_t_ms"))
                val t = PalmRejection.RawTouch(0.0, 0.0, sc.getDouble("finger_t_ms"), "finger")
                assertEquals("mode ${sc.getString("mode")}",
                    sc.getBoolean("expected_suspicious"), rej.isSuspiciousTiming(t))
            }
        }
    }

    @Test
    fun palmLongPressConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "palm.long_press") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val rej = PalmRejection.PalmRejector(PalmRejection.PalmMode.ON)
                rej.singleFingerDown(sc.getDouble("down_t_ms"))
                assertEquals("now ${sc.getDouble("now_t_ms")}",
                    sc.getBoolean("expected"), rej.shouldCleanMistouches(sc.getDouble("now_t_ms")))
            }
        }
    }

    @Test
    fun paperParseConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "paper.parse") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val t = PaperTemplate.parse(sc.getString("value"))
                assertEquals("value ${sc.getString("value")}", sc.getString("expected"), t.name)
            }
        }
    }

    @Test
    fun paperSpecConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "paper.spec") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val t = PaperTemplate.parse(sc.getString("template"))
                assertEquals("${sc.getString("template")} 竖线", sc.getBoolean("expected_draw_vertical"), Paper.isGrid(t))
                assertEquals("${sc.getString("template")} 点阵", sc.getBoolean("expected_dotted"), Paper.isDotted(t))
                assertEquals("${sc.getString("template")} 有线条", sc.getBoolean("expected_has_lines"), Paper.hasLines(t))
            }
        }
    }

    @Test
    fun paperSpacingConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "paper.spacing") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val t = PaperTemplate.parse(sc.getString("template"))
                assertEquals("${sc.getString("template")} 间距", sc.getDouble("expected_spacing"), Paper.spec(t).spacingMm, 1e-9)
            }
        }
    }

    @Test
    fun pdfbgResolutionConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "pdfbg.resolution") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val (w, h) = PdfBackground.renderResolution(sc.getDouble("w_pt"), sc.getDouble("h_pt"))
                assertEquals("${sc.getDouble("w_pt")}x${sc.getDouble("h_pt")} 宽", sc.getInt("expected_w"), w)
                assertEquals("${sc.getDouble("w_pt")}x${sc.getDouble("h_pt")} 高", sc.getInt("expected_h"), h)
            }
        }
    }

    @Test
    fun pdfbgNeedsHiResConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "pdfbg.needs_hi_res") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("scale ${sc.getDouble("scale")}", sc.getBoolean("expected"), PdfBackground.needsHiRes(sc.getDouble("scale")))
            }
        }
    }

    @Test
    fun pdfbgAlignConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "pdfbg.align") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val (nx, ny) = PdfBackground.alignPageOrigin(sc.getDouble("pdf_x"), sc.getDouble("pdf_y"), sc.getDouble("w"), sc.getDouble("h"))
                assertEquals("x", sc.getDouble("expected_x"), nx, 1e-9)
                assertEquals("y", sc.getDouble("expected_y"), ny, 1e-9)
            }
        }
    }

    @Test
    fun pdfbgHiResRegionConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "pdfbg.hi_res_region") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = PdfBackground.hiResRegion(
                    sc.getDouble("scale"), sc.getInt("page_w"), sc.getInt("page_h"),
                    sc.getInt("vp_x"), sc.getInt("vp_y"), sc.getInt("screen_w"), sc.getInt("screen_h"))
                if (sc.optString("expected") == "region") {
                    assertNotNull("scale ${sc.getDouble("scale")} 应返回区域", r)
                    assertEquals("宽", sc.getInt("expected_w"), r!!.w)
                    assertEquals("高", sc.getInt("expected_h"), r.h)
                } else {
                    assertNull("scale ${sc.getDouble("scale")} 应返回 null", r)
                }
            }
        }
    }

    @Test
    fun pdfbgCacheWindowConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "pdfbg.cache_window") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val cache = PdfBackground.BackgroundCache(sc.getInt("current"))
                val got = cache.windowPages(sc.getInt("total"))
                val exp = (0 until sc.getJSONArray("expected").length()).map { sc.getJSONArray("expected").getInt(it) }
                assertEquals("current ${sc.getInt("current")}", exp, got)
            }
        }
    }

    @Test
    fun insertFontSizeConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "insert.font_size") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("${sc.getDouble("font_size_mm")}mm", sc.getInt("expected"), Insert.fontSizeToPoints(sc.getDouble("font_size_mm")))
            }
        }
    }

    @Test
    fun insertRectConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "insert.text_block_rect") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = Insert.textBlockRect(sc.getInt("x"), sc.getInt("y"), sc.getString("text"), sc.getDouble("font_size_mm"))
                assertEquals("宽", sc.getInt("expected_w"), r.w)
                assertEquals("高", sc.getInt("expected_h"), r.h)
            }
        }
    }

    @Test
    fun insertAnchorConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "insert.screen_to_page_anchor") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val (px, py) = Insert.screenToPageAnchor(
                    sc.getDouble("sx"), sc.getDouble("sy"), sc.getDouble("scale"),
                    sc.getInt("offset_x"), sc.getInt("offset_y"))
                val exp = sc.getJSONArray("expected")
                assertEquals("x", exp.getInt(0), px)
                assertEquals("y", exp.getInt(1), py)
            }
        }
    }

    @Test
    fun insertBackgroundKindConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "insert.is_background_kind") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("kind ${sc.getString("kind")}", sc.getBoolean("expected"), Insert.isBackgroundKind(sc.getString("kind")))
            }
        }
    }

    @Test
    fun libraryReorderConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "library.reorder") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val ids = (0 until sc.getJSONArray("ordered_ids").length()).map { sc.getJSONArray("ordered_ids").getString(it) }
                val got = Library.reorderSortIndex(ids)
                val exp = (0 until sc.getJSONArray("expected").length()).map { sc.getJSONArray("expected").getInt(it) }
                assertEquals("重排 ${ids}", exp, got)
            }
        }
    }

    @Test
    fun libraryFallbackTitleConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "library.fallback_title") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("title ${sc.getString("title")}", sc.getString("expected"), Library.fallbackTitle(sc.getString("title")))
            }
        }
    }

    @Test
    fun librarySoftDeleteConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "library.soft_delete") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("days ${sc.getDouble("days")}", sc.getBoolean("expected"), Library.withinSoftDelete(sc.getDouble("days")))
            }
        }
    }

    @Test
    fun libraryThumbnailConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "library.thumbnail") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("elapsed ${sc.getDouble("elapsed_ms")}", sc.getBoolean("expected"), Library.shouldGenerateThumbnail(sc.getDouble("elapsed_ms")))
            }
        }
    }

    @Test
    fun libraryDragConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "library.drag") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("long_press ${sc.getDouble("long_press_ms")}", sc.getBoolean("expected"), Library.isDragSort(sc.getDouble("long_press_ms")))
            }
        }
    }

    // MARK: - M2-1 笔迹存储

    private fun toInkStrokes(specs: JSONArray): List<InkStroke> {
        return (0 until specs.length()).map { i ->
            val s = specs.getJSONObject(i)
            InkStroke(
                id = s.getString("id"),
                tool = s.getString("tool"),
                color = s.getString("color"),
                baseWidthMm = s.getDouble("base_width_mm"),
                points = toPoints(s.getJSONArray("points")),
                createdAt = s.optLong("created_at", 0L),
            )
        }
    }

    @Test
    fun storageChunkCountConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "storage.chunk_count") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("stroke_count ${sc.getInt("stroke_count")}",
                    sc.getInt("expected"), StrokeStorage.chunkCount(sc.getInt("stroke_count")))
            }
        }
    }

    @Test
    fun storageTransferChunkCountConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "storage.transfer_chunk_count") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("stroke_count ${sc.getInt("stroke_count")}",
                    sc.getInt("expected"), StrokeStorage.transferChunkCount(sc.getInt("stroke_count")))
            }
        }
    }

    @Test
    fun storageEtagAnchorConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "storage.etag_anchor") continue
            val strokes = toInkStrokes(c.getJSONArray("strokes"))
            val data = strokes.map { StrokeStorage.encodeStroke(it) }
                .fold(java.io.ByteArrayOutputStream()) { acc, b -> acc.write(b); acc }
                .toByteArray()
            val got = StrokeStorage.sha256Hex(data)
            assertEquals("etag 三端一致性", c.getString("expected_etag"), got)
            // 往返一致性
            for (s in strokes) {
                val rt = StrokeStorage.decodeStroke(StrokeStorage.encodeStroke(s))
                assertNotNull("解码不应为 null", rt)
                assertEquals("笔迹 ${s.id} id 往返", s.id, rt!!.id)
                assertEquals("笔迹 ${s.id} 点数往返", s.points.size, rt.points.size)
            }
        }
    }

    @Test
    fun storageBaseEtagConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "storage.base_etag") continue
            val etags = (0 until c.getJSONArray("etags").length()).map { c.getJSONArray("etags").getString(it) }
            assertEquals("base_etag", c.getString("expected"), StrokeStorage.baseEtag(etags))
        }
    }

    // MARK: - M2-2 备份包

    private fun policyOf(name: String): BackupPackage.ConflictPolicy = when (name) {
        "keepBoth" -> BackupPackage.ConflictPolicy.KEEP_BOTH
        "preferIncoming" -> BackupPackage.ConflictPolicy.PREFER_INCOMING
        "preferLocal" -> BackupPackage.ConflictPolicy.PREFER_LOCAL
        else -> throw AssertionError("未知策略 $name")
    }

    @Test
    fun backupDecisionConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "backup.decide_restore") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val d = BackupPackage.decideRestore(sc.getString("local_etag"),
                    sc.getString("incoming_etag"), policyOf(sc.getString("policy")))
                assertEquals("action ${sc.getString("policy")}", sc.getString("expected_action"), d.action)
                assertEquals("suffix ${sc.getString("policy")}", sc.getString("expected_suffix"), d.titleSuffix)
            }
        }
    }

    @Test
    fun backupFormatVersionConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "backup.check_format_version") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = BackupPackage.checkFormatVersion(sc.getInt("incoming"), sc.getInt("supported"))
                assertEquals("incoming ${sc.getInt("incoming")}", sc.getBoolean("expected_ok"), r.ok)
                if (!sc.getBoolean("expected_ok")) assertEquals("error", sc.getString("expected_error"), r.error)
            }
        }
    }

    @Test
    fun backupSha256Consistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "backup.check_sha256") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = BackupPackage.checkSha256(sc.getString("actual"), sc.getString("expected"))
                assertEquals("actual ${sc.getString("actual")}", sc.getBoolean("expected_ok"), r.ok)
                if (!sc.getBoolean("expected_ok")) assertEquals("error", sc.getString("expected_error"), r.error)
            }
        }
    }

    @Test
    fun backupContentCountConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "backup.check_content_count") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = BackupPackage.checkContentCount(sc.getInt("mp"), sc.getInt("ap"), sc.getInt("mc"), sc.getInt("ac"))
                assertEquals("content count", sc.getBoolean("expected_ok"), r.ok)
            }
        }
    }

    @Test
    fun backupSpaceConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "backup.check_space") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = BackupPackage.checkSpace(sc.getLong("estimated"), sc.getLong("available"))
                assertEquals("space", sc.getBoolean("expected_ok"), r.ok)
            }
        }
    }

    // MARK: - M2-3 检索

    @Test
    fun searchRecognizedScoreConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "search.recognized_score") continue
            val sub = c.getJSONArray("cases")
            val hi = SearchCore.recognizedScore(sub.getJSONObject(0).getDouble("bm25"), sub.getJSONObject(0).getDouble("confidence"))
            val lo = SearchCore.recognizedScore(sub.getJSONObject(1).getDouble("bm25"), sub.getJSONObject(1).getDouble("confidence"))
            assertTrue("高置信度评分应大于低置信度", hi > lo)
        }
    }

    @Test
    fun searchThresholdConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "search.below_threshold") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("conf ${sc.getDouble("confidence")}", sc.getBoolean("expected"),
                    SearchCore.belowThreshold(sc.getDouble("confidence")))
            }
        }
    }

    @Test
    fun searchLowConfConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "search.is_low_confidence") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("conf ${sc.getDouble("confidence")}", sc.getBoolean("expected"),
                    SearchCore.isLowConfidence(sc.getDouble("confidence")))
            }
        }
    }

    // MARK: - M2-4 导出

    @Test
    fun exportMmToPointsConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "export.mm_to_points") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("mm ${sc.getDouble("mm")}", sc.getDouble("expected"),
                    ExportCore.mmToPoints(sc.getDouble("mm")), 1e-9)
            }
        }
    }

    @Test
    fun exportPixelSizeConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "export.pixel_size") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val (w, h) = ExportCore.exportPixelSize(sc.getDouble("width_mm"), sc.getDouble("height_mm"), sc.getDouble("dpi"))
                assertEquals("宽", sc.getInt("expected_w"), w)
                assertEquals("高", sc.getInt("expected_h"), h)
            }
        }
    }

    @Test
    fun exportShareSizeConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "export.share_size") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val (w, h) = ExportCore.sharePixelSize(sc.getInt("screen_w"), sc.getInt("screen_h"), sc.getDouble("scale"))
                assertEquals("宽", sc.getInt("expected_w"), w)
                assertEquals("高", sc.getInt("expected_h"), h)
            }
        }
    }

    private fun strArray(arr: JSONArray): List<String> =
        (0 until arr.length()).map { arr.getString(it) }

    // MARK: - M3 智能能力

    private fun toInkStroke(s: JSONObject): InkStroke {
        val pts = toPoints(s.getJSONArray("points"))
        return InkStroke(
            id = s.getString("id"),
            tool = s.optString("tool", "pen"),
            color = s.optString("color", "#000000FF"),
            baseWidthMm = s.optDouble("base_width_mm", 1.0),
            points = pts,
            createdAt = s.optLong("created_at", 0L),
        )
    }

    private fun toScope(s: String): Convert.Scope = when (s) {
        "text" -> Convert.Scope.TEXT
        "formula" -> Convert.Scope.FORMULA
        "shape" -> Convert.Scope.SHAPE
        "scribble" -> Convert.Scope.SCRIBBLE
        else -> Convert.Scope.TEXT
    }

    @Test
    fun layoutClusterConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "layout.cluster") continue
            val strokes = (0 until c.getJSONArray("strokes").length())
                .map { toInkStroke(c.getJSONArray("strokes").getJSONObject(it)) }
            val r = Layout.layoutSelection(strokes, band = c.getDouble("band"))
            assertEquals("行数", c.getInt("expected_line_count"), r.lines.size)
        }
    }

    @Test
    fun layoutReorderConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "layout.reorder") continue
            val strokes = (0 until c.getJSONArray("strokes").length())
                .map { toInkStroke(c.getJSONArray("strokes").getJSONObject(it)) }
            val r = Layout.layoutSelection(strokes, band = c.getDouble("band"), indentFirst = c.getBoolean("indent_first"))
            val exp = c.getJSONObject("expected")
            assertEquals("笔迹 id 集合", exp.keySet().toSet(), r.mapping.keys)
            for (sid in exp.keys()) {
                val epts = exp.getJSONArray(sid)
                val got = r.mapping[sid]!!
                assertEquals("$sid 点数", epts.length(), got.size)
                for (k in 0 until epts.length()) {
                    val e = epts.getJSONArray(k)
                    assertEquals("$sid[$k].x", e.getInt(0), got[k].x)
                    assertEquals("$sid[$k].y", e.getInt(1), got[k].y)
                }
            }
        }
    }

    @Test
    fun convertLowConfidenceConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "convert.low_confidence") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("conf=${sc.getDouble("confidence")}", sc.getBoolean("expected"),
                    Convert.isLowConfidence(sc.getDouble("confidence")))
            }
        }
    }

    @Test
    fun convertScopeConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "convert.scope") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val rec = Convert.StrokeRecognition("x", "", sc.getDouble("confidence"), toScope(sc.getString("scope")))
                assertEquals("scope=${sc.getString("scope")}", sc.getBoolean("expected_participate"),
                    Convert.shouldParticipate(rec))
            }
        }
    }

    @Test
    fun convertDecideConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "convert.decide") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val recs = (0 until sc.getJSONArray("recognitions").length()).map {
                    val r = sc.getJSONArray("recognitions").getJSONObject(it)
                    Convert.StrokeRecognition(r.getString("id"), "", r.getDouble("confidence"), toScope(r.getString("scope")))
                }
                val d = Convert.decideConvert(recs)
                assertEquals("convertible", sc.getBoolean("expected_convertible"), d.convertible)
                assertEquals("hint", sc.getString("expected_hint"), d.hint)
            }
        }
    }

    @Test
    fun graphEvaluateConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "graph.evaluate") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val r = Graph.parseExpression(sc.getString("expression"))
                assertTrue("解析失败: ${r.error}", r.ok)
                assertEquals("${sc.getString("expression")} @ ${sc.getDouble("x")}",
                    sc.getDouble("expected"), Graph.evaluate(r.root!!, sc.getDouble("x")), 1e-9)
            }
        }
    }

    @Test
    fun graphSampleConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "graph.sample") continue
            val r = Graph.parseExpression(c.getString("expression"))
            assertTrue("解析失败", r.ok)
            val g = Graph.sampleFunction(r.root!!, c.getDouble("x_min"), c.getDouble("x_max"), c.getInt("samples"))
            val exp = c.getJSONArray("expected_ys")
            assertEquals("采样点数", exp.length(), g.ys.size)
            for (k in 0 until exp.length()) {
                assertEquals("ys[$k]", exp.getDouble(k), g.ys[k], 1e-9)
            }
        }
    }

    @Test
    fun graphDetectGenerateConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val alg = c.getString("algorithm")
            if (alg == "graph.detect") {
                val sub = c.getJSONArray("cases")
                for (j in 0 until sub.length()) {
                    val sc = sub.getJSONObject(j)
                    assertEquals("detect conf=${sc.getDouble("confidence")}",
                        sc.getBoolean("expected_is_function"), Graph.detectOnly(sc.getDouble("confidence")).isFunction)
                }
            } else if (alg == "graph.generate") {
                val sub = c.getJSONArray("cases")
                for (j in 0 until sub.length()) {
                    val sc = sub.getJSONObject(j)
                    val g = Graph.detectAndGenerate(sc.getString("expression"), sc.getDouble("confidence"))
                    assertEquals("generate ok", sc.getBoolean("expected_ok"), g.ok)
                    if (sc.getBoolean("expected_ok")) {
                        assertEquals("采样数", sc.getInt("expected_samples"), g.xs.size)
                    }
                }
            }
        }
    }

    @Test
    fun shapeClassifyConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "shape.classify") continue
            val points: List<CanvasPoint> = when {
                c.has("points") && !c.isNull("points") -> toPoints(c.getJSONArray("points"))
                c.has("circle_spec") -> {
                    val sp = c.getJSONObject("circle_spec")
                    val n = sp.getInt("n")
                    val cx = sp.getDouble("cx"); val cy = sp.getDouble("cy"); val rr = sp.getDouble("r")
                    (0..n).map { t ->
                        val ang = t * 2.0 * Math.PI / n
                        CanvasPoint(
                            (cx + rr * Math.cos(ang)).roundToInt(),
                            (cy + rr * Math.sin(ang)).roundToInt(), 255, 8)
                    }
                }
                c.has("parabola_spec") -> {
                    val sp = c.getJSONObject("parabola_spec")
                    val a = sp.getDouble("a")
                    val x0 = sp.getInt("x_min"); val x1 = sp.getInt("x_max")
                    (x0..x1).map { x -> CanvasPoint(x, (a * x * x).roundToInt(), 255, 8) }
                }
                else -> emptyList()
            }
            val r = Shape.classifyShape(points)
            assertTrue("应识别成功", r.ok)
            assertEquals("kind", c.getString("expected_kind"), r.params!!.kind.name.lowercase())
        }
    }

    @Test
    fun shapeGenerateConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "shape.generate") continue
            val pts = listOf(CanvasPoint(0, 0, 255, 8), CanvasPoint(10, 10, 255, 8), CanvasPoint(20, 0, 255, 8))
            val r = Shape.generateShape(pts, c.getDouble("confidence"))
            assertEquals("ok", c.getBoolean("expected_ok"), r.ok)
        }
    }

    @Test
    fun toolbarIconSizeConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "toolbar.icon_size") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("size=${sc.getString("size")}",
                    sc.getDouble("expected"), Toolbar.toolbarIconSize(sc.getString("size")), 1e-9)
            }
        }
    }

    @Test
    fun toolbarContinuousScaleConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "toolbar.continuous_scale") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("scale=${sc.getDouble("scale")}",
                    sc.getDouble("expected"), Toolbar.continuousScale(sc.getDouble("scale")), 1e-9)
            }
        }
    }

    @Test
    fun toolbarAutoHideConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "toolbar.autohide") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val tc = sub.getJSONObject(j)
                val steps = tc.getJSONArray("steps")
                var s = Toolbar.resetToolbar()
                for (k in 0 until steps.length()) {
                    val st = steps.getJSONObject(k)
                    s = Toolbar.stepToolbar(s, st.getDouble("dt"),
                        panelOpen = st.optBoolean("panel", false),
                        penDown = st.optBoolean("pen", false))
                }
                val last = steps.getJSONObject(steps.length() - 1)
                if (last.has("expected_phase")) {
                    assertEquals("phase", last.getString("expected_phase"), s.phase.name.lowercase())
                }
            }
        }
    }

    @Test
    fun toolbarAutoHideEdgeConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "toolbar.autohide_edge") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val s = Toolbar.stepToolbar(Toolbar.resetToolbar(), 8000.0,
                    panelOpen = sc.getBoolean("panel"), penDown = false,
                    autoHide = sc.optBoolean("auto_hide", true))
                assertEquals("phase", sc.getString("expected_phase"), s.phase.name.lowercase())
                assertEquals("opacity", sc.getDouble("expected_opacity"), s.opacity, 1e-9)
            }
        }
    }

    @Test
    fun adaptDetectConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "adapt.detect") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("w=${sc.getDouble("w")},h=${sc.getDouble("h")}",
                    sc.getString("expected"),
                    Adapt.detectForm(sc.getDouble("w"), sc.getDouble("h")).name.lowercase())
            }
        }
    }

    @Test
    fun adaptSpecConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "adapt.spec") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val sp = Adapt.adaptSpec(sc.getDouble("w"), sc.getDouble("h"))
                assertEquals("dock", sc.getString("expected_dock"), sp.toolbarDock.name.lowercase())
                assertEquals("drawer", sc.getString("expected_drawer"), sp.drawer.name.lowercase())
                assertEquals("strip", sc.getBoolean("expected_strip"), sp.thumbnailStrip)
                assertEquals("ratio", sc.getDouble("expected_ratio"), sp.panelHeightRatio, 1e-9)
            }
        }
    }

    @Test
    fun adaptPanelHeightConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "adapt.panel_height") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val form = if (sc.getString("form") == "phone")
                    Adapt.FormFactor.PHONE else Adapt.FormFactor.TABLET
                assertEquals("h=${sc.getDouble("h")}",
                    sc.getDouble("expected"), Adapt.panelHeightLimit(sc.getDouble("h"), form), 1e-9)
            }
        }
    }

    @Test
    fun designSystemContrastConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "designsystem.contrast") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val got = when (sc.getString("check")) {
                    "ink" -> DesignSystem.inkContrastOk(sc.getString("fg"), sc.getString("bg"))
                    "tool" -> DesignSystem.toolContrastOk(sc.getString("fg"), sc.getString("bg"))
                    else -> DesignSystem.accentContrastOk(sc.getString("fg"), sc.getString("bg"))
                }
                assertEquals("${sc.getString("fg")}/${sc.getString("bg")}",
                    sc.getBoolean("expected"), got)
            }
        }
    }

    @Test
    fun designSystemContrastValueConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "designsystem.contrast_value") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("${sc.getString("fg")}/${sc.getString("bg")}",
                    sc.getDouble("expected"),
                    DesignSystem.contrastRatio(sc.getString("fg"), sc.getString("bg")), 0.001)
            }
        }
    }

    @Test
    fun designSystemPaletteConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "designsystem.palette") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                assertEquals("default", sc.getInt("expected_default"), DesignSystem.DEFAULT_PALETTE.size)
                assertEquals("full", sc.getInt("expected_full"), DesignSystem.FULL_PALETTE.size)
            }
        }
    }

    @Test
    fun settingsStatusConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "settings.status") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val kind = Settings.StatusKind.valueOf(sc.getString("kind").uppercase())
                val m = Settings.statusMessage(kind,
                    pendingPages = sc.optInt("pending", 0), daysAgo = sc.optInt("days", 0))
                assertEquals("kind=${sc.getString("kind")}",
                    sc.getString("expected_text"), m.text)
            }
        }
    }

    @Test
    fun settingsModalConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "settings.modal") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val kind = Settings.StatusKind.valueOf(sc.getString("kind").uppercase())
                assertEquals("kind=${sc.getString("kind")}",
                    sc.getBoolean("expected"), Settings.isModal(kind))
            }
        }
    }

    @Test
    fun settingsUndoBarConsistency() {
        val cases = loadCases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("algorithm") != "settings.undo_bar") continue
            val sub = c.getJSONArray("cases")
            for (j in 0 until sub.length()) {
                val sc = sub.getJSONObject(j)
                val bar = Settings.newUndoBar().tick(sc.getInt("dt"))
                assertEquals("remaining", sc.getInt("expected_remaining"), bar.remainingMs)
                assertEquals("active", sc.getBoolean("expected_active"), Settings.undoBarActive(bar))
            }
        }
    }
}
