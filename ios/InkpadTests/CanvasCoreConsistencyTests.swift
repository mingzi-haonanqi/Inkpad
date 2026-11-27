// 砚 Inkpad · M0-3 双端一致性基线测试（XCTest）
//
// 读取 contract-cases/canvas_core_cases.json（与 Android JUnit、Python 参考实现
// 共享同一份测试向量，单一副本），断言双端算法输出一致：
//   1. 平滑输出坐标逐点偏差 ≤1 定点单位
//   2. 预测点坐标偏差 ≤1
//   3. 整条笔画笔宽偏差 ≤2%
//   4. 简化后点数完全相同
//
// 运行方式：Xcode 中作为 InkpadTests target 执行；本文件不依赖 UI Framework，
// 只 import CanvasCore，可在无模拟器/真机的环境下做纯算法断言。

import XCTest
@testable import Inkpad

final class CanvasCoreConsistencyTests: XCTestCase {

    /// 从测试向量 JSON 读取用例（与 Python/Kotlin 共享同一文件）。
    private func loadCases() -> [[String: Any]] {
        // 测试向量位于仓库根 contract-cases/canvas_core_cases.json。
        // XCTest 运行时，通过环境变量 CONTRACT_CASES_PATH 注入绝对路径；
        // 未注入时退回相对当前源码目录的路径（供本地手动执行）。
        let path = ProcessInfo.processInfo.environment["CONTRACT_CASES_PATH"]
            ?? #filePath.replacingOccurrences(
                of: "/ios/InkpadTests/CanvasCoreConsistencyTests.swift",
                with: "/contract-cases/canvas_core_cases.json")
        let url = URL(fileURLWithPath: path)
        let data = try! Data(contentsOf: url)
        let obj = try! JSONSerialization.jsonObject(with: data) as! [String: Any]
        return obj["cases"] as! [[String: Any]]
    }

    private func toPoints(_ specs: [[String: Any]]) -> [CanvasPoint] {
        specs.map { s in
            CanvasPoint(
                x: Int32(s["x"] as! Int),
                y: Int32(s["y"] as! Int),
                pressure: UInt8(s["pressure"] as? Int ?? 100),
                dtMs: UInt8(s["dt_ms"] as? Int ?? 8)
            )
        }
    }

    /// 一致性断言一：平滑完整输出序列，逐点坐标偏差 ≤ tolerance。
    func testSmoothingConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "smoothing.smooth_full" {
            let pts = toPoints(c["input_points"] as! [[String: Any]])
            let out = Smoothing.smooth(pts)
            let exp = c["expected_points"] as! [[String: Any]]
            let tol = c["tolerance"] as? Int ?? 1
            XCTAssertEqual(out.count, exp.count, "平滑点数不一致")
            for (i, e) in exp.enumerated() {
                XCTAssertLessThanOrEqual(abs(Int(out[i].x) - (e["x"] as! Int)), tol,
                    "点[\(i)] x 偏差超阈值")
                XCTAssertLessThanOrEqual(abs(Int(out[i].y) - (e["y"] as! Int)), tol,
                    "点[\(i)] y 偏差超阈值")
            }
        }
    }

    /// 一致性断言二：预测点坐标偏差 ≤ tolerance。
    func testPredictionConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "sampling.predict_next" {
            let pts = toPoints(c["input_points"] as! [[String: Any]])
            guard let out = Sampling.predictNext(pts, frames: c["frames"] as? Int ?? 1) else {
                XCTFail("预测点不应为 nil"); continue
            }
            let exp = c["expected"] as! [String: Any]
            let tol = c["tolerance"] as? Int ?? 0
            XCTAssertLessThanOrEqual(abs(Int(out.x) - (exp["x"] as! Int)), tol, "预测 x 偏差超阈值")
            XCTAssertLessThanOrEqual(abs(Int(out.y) - (exp["y"] as! Int)), tol, "预测 y 偏差超阈值")
        }
    }

    /// 一致性断言三：整条笔画逐点笔宽偏差 ≤2%。
    func testWidthConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "width.widths_for_stroke" {
            let pts = toPoints(c["input_points"] as! [[String: Any]])
            let base = c["base"] as! Double
            let out = StrokeWidth.widths(for: pts, base: base)
            let exp = c["expected_widths"] as! [Double]
            let tolPct = c["tolerance_pct"] as? Double ?? 2.0
            XCTAssertEqual(out.count, exp.count, "笔宽点数不一致")
            for (i, e) in exp.enumerated() {
                let dev = abs(out[i] - e) / base * 100.0
                XCTAssertLessThanOrEqual(dev, tolPct, "点[\(i)] 笔宽偏差 \(dev)% 超阈值")
            }
        }
    }

    /// 一致性断言四：简化后点数完全相同。
    func testSimplifyConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "simplify.simplify" {
            let pts = toPoints(c["input_points"] as! [[String: Any]])
            let out = Simplify.simplify(pts, epsilon: c["epsilon"] as! Double)
            let expKept = c["expected_kept_indices"] as! [Int]
            let kept = out.map { p in pts.firstIndex(where: { $0 == p })! }
            XCTAssertEqual(kept, expKept, "简化保留点索引不一致")
        }
    }

    // MARK: - M1-1 视口变换与无限画布

    /// 屏幕坐标 ↔ 页面坐标往返一致（偏差 ≤1/scale）。
    func testViewportRoundtrip() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "viewport.roundtrip" {
            let vp = Viewport(scale: c["scale"] as! Double,
                              offsetX: Int32(c["offset_x"] as! Int),
                              offsetY: Int32(c["offset_y"] as! Int))
            for sp in c["screen_points"] as! [[String: Any]] {
                let (px, py) = vp.screenToPage(sp["sx"] as! Double, sp["sy"] as! Double)
                let (sx2, sy2) = vp.pageToScreen(px, py)
                let err = max(abs(sx2 - (sp["sx"] as! Double)), abs(sy2 - (sp["sy"] as! Double)))
                XCTAssertLessThanOrEqual(err, 1.0 / vp.scale + 1e-9, "往返误差超阈值")
            }
        }
    }

    /// 以锚点缩放后锚点页面坐标不变。
    func testViewportZoomAnchor() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "viewport.zoom_anchor" {
            let vp = Viewport(scale: c["scale"] as! Double,
                              offsetX: Int32(c["offset_x"] as! Int),
                              offsetY: Int32(c["offset_y"] as! Int))
            let ax = (c["anchor"] as! [String: Any])["sx"] as! Double
            let ay = (c["anchor"] as! [String: Any])["sy"] as! Double
            let (px0, py0) = vp.screenToPage(ax, ay)
            let vp2 = vp.zoom(by: c["factor"] as! Double, anchorSx: ax, anchorSy: ay)
            let (px1, py1) = vp2.screenToPage(ax, ay)
            XCTAssertEqual(px0, px1, "锚点 x 漂移")
            XCTAssertEqual(py0, py1, "锚点 y 漂移")
        }
    }

    /// 100 次往返平移后 offset 归零（无漂移）。
    func testViewportTranslateRoundtrip() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "viewport.translate_roundtrip" {
            var vp = Viewport(scale: c["scale"] as! Double, offsetX: 0, offsetY: 0)
            let dx = c["dx"] as! Double, dy = c["dy"] as! Double
            let times = c["times"] as! Int
            for _ in 0..<times { vp = vp.translate(dxScreen: dx, dyScreen: dy) }
            for _ in 0..<times { vp = vp.translate(dxScreen: -dx, dyScreen: -dy) }
            XCTAssertEqual(vp.offsetX, 0, "offsetX 漂移")
            XCTAssertEqual(vp.offsetY, 0, "offsetY 漂移")
        }
    }

    /// 内容包围盒动态增长。
    func testBoundsGrowth() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "bounds.growth" {
            var cb = ContentBounds()
            for p in c["points"] as! [[String: Any]] {
                cb.include(Int32(p["x"] as! Int), Int32(p["y"] as! Int))
            }
            let e = c["expected"] as! [String: Any]
            XCTAssertEqual(cb.minX, Int32(e["min_x"] as! Int))
            XCTAssertEqual(cb.minY, Int32(e["min_y"] as! Int))
            XCTAssertEqual(cb.maxX, Int32(e["max_x"] as! Int))
            XCTAssertEqual(cb.maxY, Int32(e["max_y"] as! Int))
            XCTAssertEqual(cb.width, Int32(e["width"] as! Int))
            XCTAssertEqual(cb.height, Int32(e["height"] as! Int))
        }
    }

    /// 导出裁切边界（内容包围盒+留白，不含空白）。
    func testBoundsExportCrop() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "bounds.export_crop" {
            let b = c["bounds"] as! [String: Any]
            var cb = ContentBounds()
            cb.include(Int32(b["min_x"] as! Int), Int32(b["min_y"] as! Int))
            cb.include(Int32(b["max_x"] as! Int), Int32(b["max_y"] as! Int))
            guard let crop = cb.exportCrop(margin: Int32(c["margin"] as! Int)) else {
                XCTFail("导出裁切不应为 nil"); continue
            }
            let e = c["expected"] as! [String: Any]
            XCTAssertEqual(crop.x, Int32(e["x"] as! Int))
            XCTAssertEqual(crop.y, Int32(e["y"] as! Int))
            XCTAssertEqual(crop.w, Int32(e["w"] as! Int))
            XCTAssertEqual(crop.h, Int32(e["h"] as! Int))
        }
    }

    /// A4 物理尺寸(mm) → 定点坐标。
    func testMetricsMmToPoints() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "metrics.mm_to_points" {
            let m = PageMetrics(widthMm: c["width_mm"] as! Double,
                                heightMm: c["height_mm"] as! Double)
            let e = c["expected"] as! [String: Any]
            XCTAssertEqual(m.widthPoints, Int32(e["width_points"] as! Int))
            XCTAssertEqual(m.heightPoints, Int32(e["height_points"] as! Int))
        }
    }

    // MARK: - M2-1 笔迹存储

    private func toInkStrokes(_ specs: [[String: Any]]) -> [InkStroke] {
        specs.map { s in
            InkStroke(
                id: s["id"] as! String,
                tool: StrokeTool(rawValue: s["tool"] as! String)!,
                color: s["color"] as! String,
                baseWidthMm: s["base_width_mm"] as! Double,
                points: toPoints(s["points"] as! [[String: Any]]),
                createdAt: Int64(s["created_at"] as? Int ?? 0)
            )
        }
    }

    func testStorageChunkCountConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "storage.chunk_count" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                XCTAssertEqual(StrokeStorage.chunkCount(strokeCount: sc["stroke_count"] as! Int),
                               sc["expected"] as! Int)
            }
        }
    }

    func testStorageTransferChunkCountConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "storage.transfer_chunk_count" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                XCTAssertEqual(StrokeStorage.transferChunkCount(strokeCount: sc["stroke_count"] as! Int),
                               sc["expected"] as! Int)
            }
        }
    }

    func testStorageEtagAnchorConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "storage.etag_anchor" {
            let strokes = toInkStrokes(c["strokes"] as! [[String: Any]])
            var data = Data()
            for s in strokes { data.append(StrokeStorage.encodeStroke(s)) }
            XCTAssertEqual(StrokeStorage.sha256Hex(data), c["expected_etag"] as! String)
        }
    }

    func testStorageBaseEtagConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "storage.base_etag" {
            let etags = c["etags"] as! [String]
            XCTAssertEqual(StrokeStorage.baseEtag(etags), c["expected"] as! String)
        }
    }

    // MARK: - M2-2 备份包

    private func policyOf(_ name: String) -> BackupPackage.ConflictPolicy {
        switch name {
        case "keepBoth": return .keepBoth
        case "preferIncoming": return .preferIncoming
        case "preferLocal": return .preferLocal
        default: return .keepBoth
        }
    }

    func testBackupDecisionConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "backup.decide_restore" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                let d = BackupPackage.decideRestore(
                    localBaseEtag: sc["local_etag"] as! String,
                    incomingBaseEtag: sc["incoming_etag"] as! String,
                    policy: policyOf(sc["policy"] as! String))
                XCTAssertEqual(d.action, sc["expected_action"] as! String)
                XCTAssertEqual(d.titleSuffix, sc["expected_suffix"] as! String)
            }
        }
    }

    func testBackupFormatVersionConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "backup.check_format_version" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                let r = BackupPackage.checkFormatVersion(sc["incoming"] as! Int, supported: sc["supported"] as! Int)
                XCTAssertEqual(r.ok, sc["expected_ok"] as! Bool)
            }
        }
    }

    func testBackupSha256Consistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "backup.check_sha256" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                let r = BackupPackage.checkSha256(sc["actual"] as! String, expected: sc["expected"] as! String)
                XCTAssertEqual(r.ok, sc["expected_ok"] as! Bool)
            }
        }
    }

    func testBackupContentCountConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "backup.check_content_count" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                let r = BackupPackage.checkContentCount(manifestPages: sc["mp"] as! Int, actualPages: sc["ap"] as! Int,
                                                        manifestChunks: sc["mc"] as! Int, actualChunks: sc["ac"] as! Int)
                XCTAssertEqual(r.ok, sc["expected_ok"] as! Bool)
            }
        }
    }

    func testBackupSpaceConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "backup.check_space" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                let r = BackupPackage.checkSpace(estimatedBytes: sc["estimated"] as! Int64,
                                                 availableBytes: sc["available"] as! Int64)
                XCTAssertEqual(r.ok, sc["expected_ok"] as! Bool)
            }
        }
    }

    // MARK: - M2-3 检索

    func testSearchRecognizedScoreConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "search.recognized_score" {
            let sub = c["cases"] as! [[String: Any]]
            let hi = SearchCore.recognizedScore(bm25: sub[0]["bm25"] as! Double, confidence: sub[0]["confidence"] as! Double)
            let lo = SearchCore.recognizedScore(bm25: sub[1]["bm25"] as! Double, confidence: sub[1]["confidence"] as! Double)
            XCTAssertGreaterThan(hi, lo)
        }
    }

    func testSearchThresholdConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "search.below_threshold" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                XCTAssertEqual(SearchCore.belowThreshold(sc["confidence"] as! Double), sc["expected"] as! Bool)
            }
        }
    }

    func testSearchLowConfConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "search.is_low_confidence" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                XCTAssertEqual(SearchCore.isLowConfidence(sc["confidence"] as! Double), sc["expected"] as! Bool)
            }
        }
    }

    // MARK: - M2-4 导出

    func testExportMmToPointsConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "export.mm_to_points" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                XCTAssertEqual(ExportCore.mmToPoints(sc["mm"] as! Double), sc["expected"] as! Double, accuracy: 1e-9)
            }
        }
    }

    func testExportPixelSizeConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "export.pixel_size" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                let (w, h) = ExportCore.exportPixelSize(widthMm: sc["width_mm"] as! Double,
                                                        heightMm: sc["height_mm"] as! Double,
                                                        dpi: sc["dpi"] as! Double)
                XCTAssertEqual(w, sc["expected_w"] as! Int)
                XCTAssertEqual(h, sc["expected_h"] as! Int)
            }
        }
    }

    func testExportShareSizeConsistency() {
        let cases = loadCases()
        for c in cases where (c["algorithm"] as? String) == "export.share_size" {
            let sub = c["cases"] as! [[String: Any]]
            for sc in sub {
                let (w, h) = ExportCore.sharePixelSize(screenW: sc["screen_w"] as! Int,
                                                       screenH: sc["screen_h"] as! Int,
                                                       scale: sc["scale"] as! Double)
                XCTAssertEqual(w, sc["expected_w"] as! Int)
                XCTAssertEqual(h, sc["expected_h"] as! Int)
            }
        }
    }

    // MARK: - M3 智能能力

    private func toInkStroke(_ s: [String: Any]) -> InkStroke {
        let pts = toPoints(s["points"] as! [[String: Any]])
        return InkStroke(
            id: s["id"] as! String,
            tool: .pen,
            color: (s["color"] as? String) ?? "#000000FF",
            baseWidthMm: (s["base_width_mm"] as? Double) ?? 1.0,
            points: pts,
            createdAt: (s["created_at"] as? Int64) ?? 0
        )
    }

    private func toScope(_ s: String) -> ConvertCore.Scope {
        switch s {
        case "text": return .text
        case "formula": return .formula
        case "shape": return .shape
        case "scribble": return .scribble
        default: return .text
        }
    }

    func testLayoutConsistency() {
        let cases = loadCases()
        for c in cases {
            let alg = c["algorithm"] as? String ?? ""
            if alg == "layout.cluster" || alg == "layout.reorder" {
                let strokes = (c["strokes"] as! [[String: Any]]).map { toInkStroke($0) }
                let band = c["band"] as! Double
                let indent = (c["indent_first"] as? Bool) ?? true
                let r = LayoutCore.layoutSelection(strokes: strokes, band: band, indentFirst: indent)
                if alg == "layout.cluster" {
                    XCTAssertEqual(r.lines.count, c["expected_line_count"] as! Int)
                } else {
                    let exp = c["expected"] as! [String: [[Int]]]
                    XCTAssertEqual(Set(r.mapping.keys), Set(exp.keys))
                    for (sid, epts) in exp {
                        let got = r.mapping[sid]!
                        XCTAssertEqual(got.count, epts.count)
                        for (k, e) in epts.enumerated() {
                            XCTAssertEqual(got[k].x, Int32(e[0]))
                            XCTAssertEqual(got[k].y, Int32(e[1]))
                        }
                    }
                }
            }
        }
    }

    func testConvertConsistency() {
        let cases = loadCases()
        for c in cases {
            let alg = c["algorithm"] as? String ?? ""
            if alg == "convert.low_confidence" {
                for sc in c["cases"] as! [[String: Any]] {
                    XCTAssertEqual(ConvertCore.isLowConfidence(sc["confidence"] as! Double), sc["expected"] as! Bool)
                }
            } else if alg == "convert.scope" {
                for sc in c["cases"] as! [[String: Any]] {
                    let rec = ConvertCore.StrokeRecognition(strokeId: "x", confidence: sc["confidence"] as! Double, scope: toScope(sc["scope"] as! String))
                    XCTAssertEqual(ConvertCore.shouldParticipate(rec), sc["expected_participate"] as! Bool)
                }
            } else if alg == "convert.decide" {
                for sc in c["cases"] as! [[String: Any]] {
                    let recs = (sc["recognitions"] as! [[String: Any]]).map {
                        ConvertCore.StrokeRecognition(strokeId: $0["id"] as! String, confidence: $0["confidence"] as! Double, scope: toScope($0["scope"] as! String))
                    }
                    let d = ConvertCore.decideConvert(recs)
                    XCTAssertEqual(d.convertible, sc["expected_convertible"] as! Bool)
                    XCTAssertEqual(d.hint, sc["expected_hint"] as! String)
                }
            }
        }
    }

    func testGraphConsistency() {
        let cases = loadCases()
        for c in cases {
            let alg = c["algorithm"] as? String ?? ""
            if alg == "graph.evaluate" {
                for sc in c["cases"] as! [[String: Any]] {
                    let r = GraphCore.parseExpression(sc["expression"] as! String)
                    XCTAssertTrue(r.ok)
                    let v = GraphCore.evaluate(r.root!, x: sc["x"] as! Double)
                    XCTAssertEqual(v, sc["expected"] as! Double, accuracy: 1e-9)
                }
            } else if alg == "graph.sample" {
                let r = GraphCore.parseExpression(c["expression"] as! String)
                XCTAssertTrue(r.ok)
                let g = GraphCore.sampleFunction(r.root!, xMin: c["x_min"] as! Double, xMax: c["x_max"] as! Double, samples: c["samples"] as! Int)
                let exp = c["expected_ys"] as! [Double]
                XCTAssertEqual(g.ys.count, exp.count)
                for (k, e) in exp.enumerated() {
                    XCTAssertEqual(g.ys[k], e, accuracy: 1e-9)
                }
            } else if alg == "graph.detect" {
                for sc in c["cases"] as! [[String: Any]] {
                    XCTAssertEqual(GraphCore.detectOnly(sc["confidence"] as! Double).isFunction, sc["expected_is_function"] as! Bool)
                }
            } else if alg == "graph.generate" {
                for sc in c["cases"] as! [[String: Any]] {
                    let g = GraphCore.detectAndGenerate(sc["expression"] as! String, confidence: sc["confidence"] as! Double)
                    XCTAssertEqual(g.ok, sc["expected_ok"] as! Bool)
                    if sc["expected_ok"] as! Bool {
                        XCTAssertEqual(g.xs.count, sc["expected_samples"] as! Int)
                    }
                }
            }
        }
    }

    func testShapeConsistency() {
        let cases = loadCases()
        for c in cases {
            let alg = c["algorithm"] as? String ?? ""
            if alg == "shape.classify" {
                var points: [CanvasPoint] = []
                if let pts = c["points"] as? [[String: Any]] {
                    points = toPoints(pts)
                } else if let sp = c["circle_spec"] as? [String: Any] {
                    let n = sp["n"] as! Int
                    let cx = sp["cx"] as! Double
                    let cy = sp["cy"] as! Double
                    let rr = sp["r"] as! Double
                    points = (0...n).map { t in
                        let ang = Double(t) * 2.0 * Double.pi / Double(n)
                        return CanvasPoint(x: Int32((cx + rr * cos(ang)).rounded(.awayFromZero)),
                                           y: Int32((cy + rr * sin(ang)).rounded(.awayFromZero)),
                                           pressure: 255, dtMs: 8)
                    }
                } else if let sp = c["parabola_spec"] as? [String: Any] {
                    let a = sp["a"] as! Double
                    let x0 = sp["x_min"] as! Int
                    let x1 = sp["x_max"] as! Int
                    points = (x0...x1).map { x in
                        CanvasPoint(x: Int32(x), y: Int32((a * Double(x * x)).rounded(.awayFromZero)), pressure: 255, dtMs: 8)
                    }
                }
                let r = ShapeCore.classifyShape(points)
                XCTAssertTrue(r.ok)
                XCTAssertEqual(r.params!.kind.rawValue, c["expected_kind"] as! String)
            } else if alg == "shape.generate" {
                let pts = [CanvasPoint(x: 0, y: 0, pressure: 255, dtMs: 8),
                           CanvasPoint(x: 10, y: 10, pressure: 255, dtMs: 8),
                           CanvasPoint(x: 20, y: 0, pressure: 255, dtMs: 8)]
                let r = ShapeCore.generateShape(pts, confidence: c["confidence"] as! Double)
                XCTAssertEqual(r.ok, c["expected_ok"] as! Bool)
            } else if alg == "toolbar.icon_size" {
                for sc in c["cases"] as! [[String: Any]] {
                    XCTAssertEqual(ToolbarCore.toolbarIconSize(sc["size"] as! String),
                                   sc["expected"] as! Double)
                }
            } else if alg == "toolbar.continuous_scale" {
                for sc in c["cases"] as! [[String: Any]] {
                    XCTAssertEqual(ToolbarCore.continuousScale(sc["scale"] as! Double),
                                   sc["expected"] as! Double, accuracy: 1e-9)
                }
            } else if alg == "toolbar.autohide" {
                for tc in c["cases"] as! [[String: Any]] {
                    var s = ToolbarCore.resetToolbar()
                    for st in tc["steps"] as! [[String: Any]] {
                        s = ToolbarCore.stepToolbar(s, dtMs: st["dt"] as! Double,
                                                   panelOpen: st["panel"] as? Bool ?? false,
                                                   penDown: st["pen"] as? Bool ?? false)
                    }
                    let last = (tc["steps"] as! [[String: Any]]).last!
                    if let ep = last["expected_phase"] as? String {
                        XCTAssertEqual(s.phase.rawValue, ep)
                    }
                }
            } else if alg == "adapt.detect" {
                for sc in c["cases"] as! [[String: Any]] {
                    XCTAssertEqual(AdaptCore.detectForm(widthPt: sc["w"] as! Double,
                                                        heightPt: sc["h"] as! Double).rawValue,
                                   sc["expected"] as! String)
                }
            } else if alg == "adapt.spec" {
                for sc in c["cases"] as! [[String: Any]] {
                    let sp = AdaptCore.adaptSpec(widthPt: sc["w"] as! Double,
                                                 heightPt: sc["h"] as! Double)
                    XCTAssertEqual(sp.toolbarDock.rawValue, sc["expected_dock"] as! String)
                    XCTAssertEqual(sp.drawer.rawValue, sc["expected_drawer"] as! String)
                    XCTAssertEqual(sp.thumbnailStrip, sc["expected_strip"] as! Bool)
                    XCTAssertEqual(sp.panelHeightRatio, sc["expected_ratio"] as! Double, accuracy: 1e-9)
                }
            } else if alg == "adapt.panel_height" {
                for sc in c["cases"] as! [[String: Any]] {
                    let form = (sc["form"] as! String) == "phone"
                        ? AdaptCore.FormFactor.phone : AdaptCore.FormFactor.tablet
                    XCTAssertEqual(AdaptCore.panelHeightLimit(heightPt: sc["h"] as! Double, form: form),
                                   sc["expected"] as! Double, accuracy: 1e-9)
                }
            } else if alg == "designsystem.contrast" {
                for sc in c["cases"] as! [[String: Any]] {
                    let check = sc["check"] as! String
                    let got: Bool
                    if check == "ink" {
                        got = DesignSystemCore.inkContrastOk(sc["fg"] as! String, sc["bg"] as! String)
                    } else if check == "tool" {
                        got = DesignSystemCore.toolContrastOk(sc["fg"] as! String, sc["bg"] as! String)
                    } else {
                        got = DesignSystemCore.accentContrastOk(sc["fg"] as! String, sc["bg"] as! String)
                    }
                    XCTAssertEqual(got, sc["expected"] as! Bool)
                }
            } else if alg == "designsystem.contrast_value" {
                for sc in c["cases"] as! [[String: Any]] {
                    XCTAssertEqual(DesignSystemCore.contrastRatio(sc["fg"] as! String, sc["bg"] as! String),
                                   sc["expected"] as! Double, accuracy: 0.001)
                }
            } else if alg == "designsystem.palette" {
                for sc in c["cases"] as! [[String: Any]] {
                    XCTAssertEqual(DesignSystemCore.defaultPalette.count, sc["expected_default"] as! Int)
                    XCTAssertEqual(DesignSystemCore.fullPalette.count, sc["expected_full"] as! Int)
                }
            } else if alg == "settings.status" {
                for sc in c["cases"] as! [[String: Any]] {
                    let kind = SettingsCore.StatusKind(rawValue: sc["kind"] as! String)!
                    let m = SettingsCore.statusMessage(kind,
                                                       pendingPages: sc["pending"] as? Int ?? 0,
                                                       daysAgo: sc["days"] as? Int ?? 0)
                    XCTAssertEqual(m.text, sc["expected_text"] as! String)
                }
            } else if alg == "settings.modal" {
                for sc in c["cases"] as! [[String: Any]] {
                    let kind = SettingsCore.StatusKind(rawValue: sc["kind"] as! String)!
                    XCTAssertEqual(SettingsCore.isModal(kind), sc["expected"] as! Bool)
                }
            } else if alg == "settings.undo_bar" {
                for sc in c["cases"] as! [[String: Any]] {
                    let bar = SettingsCore.newUndoBar().tick(sc["dt"] as! Int)
                    XCTAssertEqual(bar.remainingMs, sc["expected_remaining"] as! Int)
                    XCTAssertEqual(SettingsCore.undoBarActive(bar), sc["expected_active"] as! Bool)
                }
            }
        }
    }
}
