// 砚 Inkpad · Eraser（Swift）
// 橡皮擦：命中索引与三级擦除（前端 6.5、7.3）。
//
// 命中判定（前端 6.5）：
//   - 页内网格索引，单元 256pt，单页约 2000 笔无需 R 树
//   - 橡皮擦命中距离 < max(橡皮半径, 笔画笔宽)
//
// 参数与 Python 参考实现（reference/canvas_core/eraser.py）及测试向量
// （contract-cases/canvas_core_cases.json）保持一致。

import Foundation

// MARK: - 橡皮擦常量（前端 7.3）

/// 命中索引网格单元（前端 6.5）：256pt。
public let gridCellPt = 256

/// 橡皮大小档位（前端 7.3）：基准半径 pt。
public let eraserRadiiPt: [Double] = [4, 8, 12, 24, 48, 64]

/// 默认橡皮半径档位索引（12pt）。
public let defaultRadiusIndex = 2

/// 橡皮半径连续调节范围（前端 7.3）：4–64pt。
public let eraserRadiusMinPt = 4.0
public let eraserRadiusMaxPt = 64.0

/// 按档位索引取基准半径并乘缩放系数（前端 7.3）。
public func eraserRadiusPt(level: Int, scale: Double = 1.0) -> Double {
    let idx = max(0, min(eraserRadiiPt.count - 1, level))
    return eraserRadiiPt[idx] * scale
}

/// 细调滑杆连续值钳制到 4–64pt（前端 7.3）。
public func clampRadiusPt(_ radiusPt: Double) -> Double {
    return max(eraserRadiusMinPt, min(eraserRadiusMaxPt, radiusPt))
}

// MARK: - 笔画视图

/// 命中索引所需的笔画视图（只暴露命中判定需要的字段，不耦合传输 DTO）。
public struct StrokeHitView: Equatable {
    public let id: String
    public let baseWidthMm: Double
    public let points: [CanvasPoint]

    public init(id: String, baseWidthMm: Double, points: [CanvasPoint]) {
        self.id = id
        self.baseWidthMm = baseWidthMm
        self.points = points
    }

    /// 笔画包围盒 (x, y, w, h)，空笔画返回 (0,0,0,0)。
    public var bbox: (Int, Int, Int, Int) {
        guard let first = points.first else { return (0, 0, 0, 0) }
        var x0 = first.x; var y0 = first.y
        var x1 = first.x; var y1 = first.y
        for p in points {
            if p.x < x0 { x0 = p.x }
            if p.y < y0 { y0 = p.y }
            if p.x > x1 { x1 = p.x }
            if p.y > y1 { y1 = p.y }
        }
        return (x0, y0, x1 - x0, y1 - y0)
    }
}

// MARK: - 命中索引（网格）

/// 页内网格命中索引（前端 6.5）。
public final class StrokeIndex {
    private var cells: [PairKey: [StrokeHitView]] = [:]

    struct PairKey: Hashable {
        let x: Int
        let y: Int
    }

    private func cell(_ x: Int, _ y: Int) -> PairKey {
        return PairKey(x: x / gridCellPt, y: y / gridCellPt)
    }

    public init() {}

    public func add(_ stroke: StrokeHitView) {
        let (x0, y0, w, h) = stroke.bbox
        if w == 0 && h == 0 {
            cells[cell(x0, y0), default: []].append(stroke)
            return
        }
        let cx0 = x0 / gridCellPt, cy0 = y0 / gridCellPt
        let cx1 = (x0 + w) / gridCellPt, cy1 = (y0 + h) / gridCellPt
        for cx in cx0...cx1 {
            for cy in cy0...cy1 {
                cells[PairKey(x: cx, y: cy), default: []].append(stroke)
            }
        }
    }

    public func build(_ strokes: [StrokeHitView]) {
        cells.removeAll()
        strokes.forEach { add($0) }
    }

    /// 返回命中点邻近网格单元内的候选笔画（去重）。
    public func candidates(x: Int, y: Int, radiusPt: Double = 0.0) -> [StrokeHitView] {
        let r = max(0.0, radiusPt)
        let span = Int(r / Double(gridCellPt)) + 1
        let cx = x / gridCellPt, cy = y / gridCellPt
        var seen = Set<ObjectIdentifier>()
        var result: [StrokeHitView] = []
        for dx in -span...span {
            for dy in -span...span {
                guard let bucket = cells[PairKey(x: cx + dx, y: cy + dy)] else { continue }
                for s in bucket {
                    if seen.insert(ObjectIdentifier(s as AnyObject)).inserted {
                        result.append(s)
                    }
                }
            }
        }
        return result
    }
}

// MARK: - 命中判定

private func pointSegmentDistance(_ px: Int, _ py: Int,
                                  _ ax: Int, _ ay: Int, _ bx: Int, _ by: Int) -> Double {
    let dx = Double(bx - ax)
    let dy = Double(by - ay)
    if dx == 0 && dy == 0 {
        return sqrt(Double((px - ax) * (px - ax) + (py - ay) * (py - ay)))
    }
    var t = (Double(px - ax) * dx + Double(py - ay) * dy) / (dx * dx + dy * dy)
    t = max(0.0, min(1.0, t))
    let cx = Double(ax) + t * dx
    let cy = Double(ay) + t * dy
    return sqrt((Double(px) - cx) * (Double(px) - cx) + (Double(py) - cy) * (Double(py) - cy))
}

private func distanceToStroke(_ x: Int, _ y: Int, _ stroke: StrokeHitView) -> Double {
    let pts = stroke.points
    if pts.isEmpty { return .infinity }
    if pts.count == 1 {
        let p = pts[0]
        return sqrt(Double((x - p.x) * (x - p.x) + (y - p.y) * (y - p.y)))
    }
    var best = Double.infinity
    for i in 0..<(pts.count - 1) {
        let a = pts[i], b = pts[i + 1]
        let d = pointSegmentDistance(x, y, a.x, a.y, b.x, b.y)
        if d < best { best = d }
    }
    return best
}

private func strokeWidthPt(_ stroke: StrokeHitView) -> Double {
    return stroke.baseWidthMm * (72.0 / 25.4)
}

/// 一级擦除：点选命中单笔。命中判定距离 < max(橡皮半径, 笔画笔宽)。
public func hitSingle(x: Int, y: Int, strokes: [StrokeHitView], radiusPt: Double) -> StrokeHitView? {
    let index = StrokeIndex()
    index.build(strokes)
    var best: StrokeHitView?
    var bestDist = Double.infinity
    for s in index.candidates(x: x, y: y, radiusPt: radiusPt) {
        let d = distanceToStroke(x, y, s)
        let threshold = max(radiusPt, strokeWidthPt(s))
        if d < threshold && d < bestDist {
            bestDist = d
            best = s
        }
    }
    return best
}

/// 二级擦除：选区擦除，返回与选区包围盒相交/包含的笔画。
public func hitRegion(region: (Int, Int, Int, Int), strokes: [StrokeHitView]) -> [StrokeHitView] {
    let (rx, ry, rw, rh) = region
    let rx1 = rx + rw, ry1 = ry + rh
    return strokes.filter { s in
        let (sx, sy, sw, sh) = s.bbox
        let sx1 = sx + sw, sy1 = sy + sh
        return !(sx1 < rx || rx1 < sx || sy1 < ry || ry1 < sy)
    }
}

/// 三级擦除：清页，返回全部笔画。
public func hitAll(strokes: [StrokeHitView]) -> [StrokeHitView] {
    return strokes
}
