import Foundation

// 砚 Inkpad · 手绘图形规整（R20，M3-4）：草图识别为规则几何图形。
//
// 纯计算层：手绘点集 → 几何特征（周长/面积/包围盒/弓高）→ 分类（圆/椭圆/
// 矩形/直线/抛物线/三角形）→ 规整参数。低置信度静默不生成。

public enum ShapeCore {
    public static let shapeConfidenceThreshold = 0.55

    public enum Kind: String, Sendable {
        case circle, ellipse, rectangle, line, parabola, triangle
    }

    public struct ShapeParams {
        public var kind: Kind
        public var confidence: Double
        public var values: [Double]
    }

    public struct ShapeResult {
        public var ok: Bool
        public var params: ShapeParams?
    }

    static func bbox(_ points: [CanvasPoint]) -> (Double, Double, Double, Double) {
        let xs = points.map { Double($0.x) }
        let ys = points.map { Double($0.y) }
        return (xs.min() ?? 0, ys.min() ?? 0, xs.max() ?? 0, ys.max() ?? 0)
    }

    static func centroid(_ points: [CanvasPoint]) -> (Double, Double) {
        guard !points.isEmpty else { return (0, 0) }
        let cx = points.reduce(0.0) { $0 + Double($1.x) } / Double(points.count)
        let cy = points.reduce(0.0) { $0 + Double($1.y) } / Double(points.count)
        return (cx, cy)
    }

    static func polylineLength(_ points: [CanvasPoint]) -> Double {
        var total = 0.0
        for i in 1..<points.count {
            total += hypot(Double(points[i].x - points[i - 1].x), Double(points[i].y - points[i - 1].y))
        }
        return total
    }

    static func polygonArea(_ points: [CanvasPoint]) -> Double {
        let n = points.count
        guard n >= 3 else { return 0.0 }
        var s = 0.0
        for i in 0..<n {
            let j = (i + 1) % n
            s += Double(points[i].x) * Double(points[j].y) - Double(points[j].x) * Double(points[i].y)
        }
        return abs(s) / 2.0
    }

    static func isClosed(_ points: [CanvasPoint], closeRatio: Double = 0.2) -> Bool {
        guard points.count >= 3 else { return false }
        let (minX, minY, maxX, maxY) = bbox(points)
        let diag = hypot(maxX - minX, maxY - minY)
        if diag == 0 { return false }
        let d = hypot(Double(points[0].x - points[points.count - 1].x),
                      Double(points[0].y - points[points.count - 1].y))
        return d < diag * closeRatio
    }

    public static func classifyShape(_ points: [CanvasPoint]) -> ShapeResult {
        let n = points.count
        guard n >= 2 else { return ShapeResult(ok: false, params: nil) }

        let (minX, minY, maxX, maxY) = bbox(points)
        let w = maxX - minX
        let h = maxY - minY
        if w == 0 && h == 0 { return ShapeResult(ok: false, params: nil) }
        let diag = hypot(w, h)
        if diag == 0 { return ShapeResult(ok: false, params: nil) }

        _ = polylineLength(points)
        let closed = isClosed(points)
        let (cx, cy) = centroid(points)
        let aspect = h != 0 ? w / h : Double.infinity

        if closed {
            let area = polygonArea(points)
            let bboxArea = w * h
            let roundness = bboxArea > 0 ? area / bboxArea : 0.0

            if aspect >= 0.75 && aspect <= (1.0 / 0.75) {
                let r = (w + h) / 4.0
                if abs(w - h) / max(w, h) < 0.2 {
                    let conf = min(1.0, roundness / 0.785)
                    if conf >= shapeConfidenceThreshold {
                        return ShapeResult(ok: true, params: ShapeParams(kind: .circle, confidence: conf, values: [cx, cy, r]))
                    }
                }
                let conf = min(1.0, roundness / 0.785)
                if conf >= shapeConfidenceThreshold {
                    return ShapeResult(ok: true, params: ShapeParams(kind: .ellipse, confidence: conf, values: [cx, cy, w / 2, h / 2]))
                }
            }

            if roundness > 0.6 && !(aspect >= 0.85 && aspect <= (1.0 / 0.85)) {
                let conf = min(1.0, roundness)
                if conf >= shapeConfidenceThreshold {
                    return ShapeResult(ok: true, params: ShapeParams(kind: .rectangle, confidence: conf, values: [minX, minY, w, h]))
                }
            }

            if roundness >= 0.3 && roundness <= 0.6 {
                let conf = min(1.0, 0.5 / max(roundness, 1e-6))
                if conf >= shapeConfidenceThreshold {
                    let a = points[0]
                    let b = points[n / 2]
                    let c = points[n - 1]
                    return ShapeResult(ok: true, params: ShapeParams(
                        kind: .triangle, confidence: conf,
                        values: [Double(a.x), Double(a.y), Double(b.x), Double(b.y), Double(c.x), Double(c.y)]))
                }
            }
            return ShapeResult(ok: false, params: nil)
        }

        // 开放曲线：直线 vs 抛物线（弓高判定）
        let x0 = Double(points[0].x); let y0 = Double(points[0].y)
        let x1 = Double(points[n - 1].x); let y1 = Double(points[n - 1].y)
        let chordDx = x1 - x0; let chordDy = y1 - y0
        let chordLen = hypot(chordDx, chordDy)
        if chordLen == 0 { return ShapeResult(ok: false, params: nil) }

        var maxSag = 0.0
        var vertexIdx = 0
        for (i, p) in points.enumerated() {
            let d = abs((chordDy * (Double(p.x) - x0) - chordDx * (Double(p.y) - y0)) / chordLen)
            if d > maxSag { maxSag = d; vertexIdx = i }
        }
        let sagRatio = maxSag / chordLen

        let lineSagRatio = 0.025
        if sagRatio < lineSagRatio {
            let straightness = 1.0 - sagRatio / lineSagRatio
            return ShapeResult(ok: true, params: ShapeParams(kind: .line, confidence: straightness, values: [x0, y0, x1, y1]))
        }

        let vx = Double(points[vertexIdx].x)
        let vy = Double(points[vertexIdx].y)
        if vx < min(x0, x1) || vx > max(x0, x1) { return ShapeResult(ok: false, params: nil) }
        let conf = min(1.0, sagRatio / 0.25)
        if conf >= shapeConfidenceThreshold {
            let denom = (x0 - vx) * (x0 - vx)
            let a = denom != 0 ? (y0 - vy) / denom : 0.0
            return ShapeResult(ok: true, params: ShapeParams(kind: .parabola, confidence: conf, values: [vx, vy, a]))
        }
        return ShapeResult(ok: false, params: nil)
    }

    public static func generateShape(_ points: [CanvasPoint], confidence: Double) -> ShapeResult {
        guard confidence >= shapeConfidenceThreshold else { return ShapeResult(ok: false, params: nil) }
        return classifyShape(points)
    }

    public static func shapeKindName(_ kind: Kind) -> String { kind.rawValue }
}
