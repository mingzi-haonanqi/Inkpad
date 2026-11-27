// 砚 Inkpad · CanvasCore（Swift）
// 算法层：笔画模型、采样预测、平滑、简化、笔宽映射。
// 纯计算，无 IO、无 UI、不 import Feature 模块（前端设计文档 2、3）。
//
// 参数与 Python 参考实现（reference/canvas_core）及测试向量
// （contract-cases/canvas_core_cases.json）保持一致。

import Foundation

// MARK: - 采样点

public struct CanvasPoint: Equatable, Sendable {
    public var x: Int32      // 0–32767 定点
    public var y: Int32
    public var pressure: UInt8   // 0–255
    public var dtMs: UInt8       // 距上一点毫秒，超 255 截断

    public init(x: Int32, y: Int32, pressure: UInt8, dtMs: UInt8) {
        self.x = x
        self.y = y
        self.pressure = pressure
        self.dtMs = dtMs
    }
}

// MARK: - 采样预测

public enum Sampling {
    /// 用最近 3 点速度外推 1 帧，返回预测点；点数不足 3 返回 nil。
    /// 预测点只用于立即上屏降低延迟，真实点到达后 1 帧内替换。
    public static func predictNext(_ points: [CanvasPoint], frames: Int = 1) -> CanvasPoint? {
        guard points.count >= 3 else { return nil }
        let p1 = points[points.count - 3]
        let p2 = points[points.count - 2]
        let p3 = points[points.count - 1]

        func vel(_ a: CanvasPoint, _ b: CanvasPoint) -> (Double, Double) {
            let dt = max(Int(b.dtMs), 1)
            return (Double(b.x - a.x) / Double(dt), Double(b.y - a.y) / Double(dt))
        }
        let (vx1, vy1) = vel(p1, p2)
        let (vx2, vy2) = vel(p2, p3)
        let vx = (vx1 + vx2) / 2.0
        let vy = (vy1 + vy2) / 2.0

        let step = p3.dtMs > 0 ? Double(p3.dtMs) : (1000.0 / 120.0)
        let nx = clampCoord(roundCoord(Double(p3.x) + vx * step * Double(frames)))
        let ny = clampCoord(roundCoord(Double(p3.y) + vy * step * Double(frames)))
        return CanvasPoint(x: nx, y: ny, pressure: p3.pressure, dtMs: p3.dtMs)
    }

    static func clampCoord(_ v: Int32) -> Int32 {
        max(0, min(32767, v))
    }

    /// 定点坐标统一舍入：远离零（与 Python round_coord、Kotlin roundToInt 一致）。
    /// 消除三端浮点→定点转换漂移（M0-3 一致性基线）。
    static func roundCoord(_ v: Double) -> Int32 {
        Int32(v.rounded(.awayFromZero))
    }

    /// 无压感设备：以速度模拟压力（前端 6.4）。
    /// 速度越快（dt 越小）笔越细，返回 0.45–1.0；以 20ms 为「慢」参考。
    public static func simulatedPressure(dtMs: Int) -> Double {
        if dtMs <= 0 { return 0.45 }
        let slow = 20.0
        let ratio = min(Double(dtMs), slow) / slow
        return 0.45 + (1.0 - 0.45) * ratio
    }
}

// MARK: - 平滑（One Euro Filter）

public enum Smoothing {
    public static let minCutoff = 1.0
    public static let beta = 0.007
    public static let dCutoff = 1.0

    static func alpha(_ cutoff: Double, dtSec: Double) -> Double {
        if dtSec <= 0 { return 1.0 }
        let tau = 1.0 / (2.0 * Double.pi * cutoff)
        return 1.0 / (1.0 + tau / dtSec)
    }

    /// One Euro 平滑；首末点原样保留；转角 >90° 降低滤波强度。
    public static func smooth(_ points: [CanvasPoint]) -> [CanvasPoint] {
        let n = points.count
        guard n > 2 else { return points }
        var result: [CanvasPoint] = [points[0]]
        var prevFx = Double(points[0].x)
        var prevFy = Double(points[0].y)
        var prevDx = 0.0
        var prevDy = 0.0

        for i in 1..<(n - 1) {
            let cur = points[i]
            let prev = points[i - 1]
            let dtSec = Double(max(Int(cur.dtMs), 1)) / 1000.0
            let dx = Double(cur.x - prev.x) / dtSec
            let dy = Double(cur.y - prev.y) / dtSec

            let mag = (dx * dx + dy * dy).squareRoot()
            let pmag = (prevDx * prevDx + prevDy * prevDy).squareRoot()
            var angleReset = false
            if mag > 1e-6 && pmag > 1e-6 {
                let cosA = max(-1.0, min(1.0, (dx * prevDx + dy * prevDy) / (mag * pmag)))
                if cosA < 0.0 { angleReset = true }
            }

            let aD = alpha(dCutoff, dtSec: dtSec)
            let fdx = aD * dx + (1 - aD) * prevDx
            let fdy = aD * dy + (1 - aD) * prevDy

            let speed = (fdx * fdx + fdy * fdy).squareRoot()
            var cutoff = minCutoff + beta * speed
            if angleReset { cutoff = minCutoff }

            let a = alpha(cutoff, dtSec: dtSec)
            let fx = a * Double(cur.x) + (1 - a) * prevFx
            let fy = a * Double(cur.y) + (1 - a) * prevFy

            result.append(CanvasPoint(
                x: Int32(fx.rounded(.awayFromZero)), y: Int32(fy.rounded(.awayFromZero)),
                pressure: cur.pressure, dtMs: cur.dtMs
            ))
            prevFx = fx; prevFy = fy
            prevDx = fdx; prevDy = fdy
        }
        result.append(points[n - 1])
        return result
    }
}

// MARK: - 点简化（RDP）

public enum Simplify {
    public static let epsilon = 0.6
    static let pressureJump: UInt8 = 80

    static func perpDist(_ p: CanvasPoint, _ a: CanvasPoint, _ b: CanvasPoint) -> Double {
        let dx = Double(b.x - a.x)
        let dy = Double(b.y - a.y)
        if dx == 0 && dy == 0 {
            return (Double(p.x - a.x) * Double(p.x - a.x) + Double(p.y - a.y) * Double(p.y - a.y)).squareRoot()
        }
        let cross = abs(dx * Double(a.y - p.y) - Double(a.x - p.x) * dy)
        return cross / (dx * dx + dy * dy).squareRoot()
    }

    /// RDP 简化；首末点与压力突变点强制保留。
    public static func simplify(_ points: [CanvasPoint], epsilon: Double = Simplify.epsilon) -> [CanvasPoint] {
        let n = points.count
        guard n > 2 else { return points }
        var keep: Set<Int> = [0, n - 1]
        for i in 1..<n {
            if abs(Int32(points[i].pressure) - Int32(points[i - 1].pressure)) > Int32(pressureJump) {
                keep.insert(i); keep.insert(i - 1)
            }
        }
        var marked = [Bool](repeating: false, count: n)
        marked[0] = true; marked[n - 1] = true
        for k in keep { marked[k] = true }

        func rdp(_ first: Int, _ last: Int) {
            guard last > first + 1 else { return }
            var maxDist = -1.0
            var index = -1
            for i in (first + 1)..<last where !marked[i] {
                let d = perpDist(points[i], points[first], points[last])
                if d > maxDist { maxDist = d; index = i }
            }
            if maxDist > epsilon && index != -1 {
                marked[index] = true
                rdp(first, index)
                rdp(index, last)
            }
        }

        let sortedKeep = keep.sorted()
        for i in 0..<(sortedKeep.count - 1) {
            rdp(sortedKeep[i], sortedKeep[i + 1])
        }
        return points.enumerated().filter { marked[$0.offset] }.map { $0.element }
    }
}

// MARK: - 笔宽映射

public enum StrokeWidth {
    public static let gamma = 0.7

    /// 笔宽档位（前端 7.3）：基准宽度 mm，随 widthScale 设备系数缩放。
    public static let strokeWidthsMm: [Double] = [0.5, 1.0, 1.8, 3.0, 5.0]

    /// 默认笔宽档位索引（1.0mm）。
    public static let defaultWidthIndex = 1

    /// 按档位索引取基准笔宽（mm）并乘设备系数（前端 7.3）。
    public static func strokeWidthMm(level: Int, scale: Double = 1.0) -> Double {
        let idx = max(0, min(strokeWidthsMm.count - 1, level))
        return strokeWidthsMm[idx] * scale
    }

    /// 变换后笔宽按缩放比平方根调整（前端 6.4），避免缩放后粗细失真。
    public static func transformWidth(_ width: Double, scaleRatio: Double) -> Double {
        if scaleRatio <= 0 { return width }
        return width * sqrt(scaleRatio)
    }

    public static func widthAt(base: Double, pressure01: Double, gamma: Double = StrokeWidth.gamma) -> Double {
        let p = max(0.0, min(1.0, pressure01))
        return base * (0.3 + 0.7 * pow(p, gamma))
    }

    /// 整条笔画每点宽度；起笔 50% 渐入、收笔 30% 衰减。
    public static func widths(for points: [CanvasPoint], base: Double, fixedWidth: Bool = false) -> [Double] {
        let n = points.count
        if n == 0 { return [] }
        if fixedWidth { return [Double](repeating: base, count: n) }
        var out: [Double] = []
        for (i, p) in points.enumerated() {
            var w = widthAt(base: base, pressure01: Double(p.pressure) / 255.0)
            if i < 2 { w *= (0.5 + 0.25 * Double(i)) }
            if i >= n - 3 {
                let k = n - 1 - i
                let fade = k == 2 ? 1.0 : (k == 1 ? 0.65 : 0.30)
                w *= fade
            }
            out.append(w)
        }
        return out
    }
}
