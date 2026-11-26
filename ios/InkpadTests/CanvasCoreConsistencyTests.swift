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
}
