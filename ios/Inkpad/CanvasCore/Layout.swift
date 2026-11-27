import Foundation

// 砚 Inkpad · 智能排版（R11，M3-1）：套索选区笔迹的整行/整段重排。
//
// 纯计算层：输入选区笔迹，输出重排后的坐标映射与逆映射。
// 不改动笔迹本身，由调用方决定是否落笔、是否入撤销栈。
// 对应设计 3.4「R11 智能排版」：仅选区生效、可预览、可撤销。

public enum LayoutCore {
    public static let lineGapRatio = 1.6
    public static let indentFactor = 2.0
    public static let minLineHeight = 24.0

    public final class LineBox {
        public var y: Double
        public var points: [CanvasPoint]
        public var xMin: Double = 0.0
        public var xMax: Double = 0.0
        public var yMin: Double = 0.0
        public var yMax: Double = 0.0

        public init(y: Double, points: [CanvasPoint]) {
            self.y = y
            self.points = points
        }

        public var height: Double { max(minLineHeight, yMax - yMin) }
    }

    public struct LayoutResult {
        public var mapping: [String: [CanvasPoint]] = [:]
        public var lines: [LineBox] = []
        public var lineHeight: Double = minLineHeight
        public var changed: Bool = false
        public init() {}
    }

    static func clusterLines(_ points: [CanvasPoint], band: Double) -> [LineBox] {
        guard !points.isEmpty else { return [] }
        let ordered = points.sorted { a, b in
            if a.y != b.y { return a.y < b.y }
            return a.x < b.x
        }
        var lines: [LineBox] = []
        for p in ordered {
            var placed = false
            for line in lines {
                if abs(Double(p.y) - line.y) <= band {
                    line.points.append(p)
                    line.y = (line.y * Double(line.points.count - 1) + Double(p.y)) / Double(line.points.count)
                    placed = true
                    break
                }
            }
            if !placed {
                let line = LineBox(y: Double(p.y), points: [])
                line.points.append(p)
                lines.append(line)
            }
        }
        for line in lines {
            let xs = line.points.map { Double($0.x) }
            let ys = line.points.map { Double($0.y) }
            line.xMin = xs.min() ?? 0.0
            line.xMax = xs.max() ?? 0.0
            line.yMin = ys.min() ?? 0.0
            line.yMax = ys.max() ?? 0.0
        }
        lines.sort { $0.y < $1.y }
        return lines
    }

    static func lineHeightOf(_ lines: [LineBox]) -> Double {
        guard !lines.isEmpty else { return minLineHeight }
        let heights = lines.map { $0.height }.sorted()
        return heights[heights.count / 2]
    }

    static func clamp(_ v: Double) -> Int32 {
        Int32(max(0.0, min(32767.0, v.rounded(.awayFromZero))))
    }

    /// 对选区笔迹做智能排版，返回新坐标映射。
    public static func layoutSelection(
        strokes: [InkStroke],
        band: Double = 24.0,
        indentFirst: Bool = true
    ) -> LayoutResult {
        var result = LayoutResult()
        guard !strokes.isEmpty else { return result }

        let points = strokes.flatMap { $0.points }
        let lines = clusterLines(points, band: band)
        guard !lines.isEmpty else { return result }

        let lineHeight = lineHeightOf(lines)
        result.lineHeight = lineHeight
        result.lines = lines

        let leftAnchor = lines.map { $0.xMin }.min() ?? 0.0
        let targetGap = lineHeight * lineGapRatio
        let firstY = lines[0].y

        var yShift = [Double](repeating: 0.0, count: lines.count)
        for i in lines.indices {
            yShift[i] = (firstY + Double(i) * targetGap) - lines[i].y
        }

        func assignLine(_ p: CanvasPoint) -> Int {
            var best = 0
            var bestD = abs(Double(p.y) - lines[0].y)
            for i in lines.indices {
                let d = abs(Double(p.y) - lines[i].y)
                if d < bestD { bestD = d; best = i }
            }
            return best
        }

        for s in strokes {
            var newPts: [CanvasPoint] = []
            for p in s.points {
                let li = assignLine(p)
                let line = lines[li]
                var newX = Double(p.x) - line.xMin + leftAnchor
                let newY = Double(p.y) + yShift[li]
                if indentFirst && li == 0 {
                    newX += lineHeight * indentFactor
                }
                let nx = clamp(newX)
                let ny = clamp(newY)
                newPts.append(CanvasPoint(x: nx, y: ny, pressure: p.pressure, dtMs: p.dtMs))
                if nx != p.x || ny != p.y { result.changed = true }
            }
            result.mapping[s.id] = newPts
        }
        return result
    }

    /// 还原映射：{id: 原始 points}，供撤销栈还原原稿。
    public static func layoutUndoTarget(_ strokes: [InkStroke]) -> [String: [CanvasPoint]] {
        Dictionary(uniqueKeysWithValues: strokes.map { ($0.id, $0.points) })
    }
}
