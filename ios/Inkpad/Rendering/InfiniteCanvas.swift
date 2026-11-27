// 砚 Inkpad · 渲染层（iOS）—— 视口变换 + 无限画布（M1-1）
// 对应前端设计文档 6.1 坐标系与 7.8 无限画布（R16）：
//   - 页面坐标 0–32767 定点整数，原点页面左上，坐标独立于屏幕比例
//   - 缩放与平移只改变视图矩阵（采样矩阵），不触发 tile 重新烘焙
//   - 内容包围盒动态增长；导出以包围盒为裁切边界
// 与 Python 参考实现 reference/canvas_core/{viewport,bounds}.py 保持一致。

import Foundation

// MARK: - 页面物理尺寸

/// 页面物理尺寸（mm）与定点坐标换算。A4 @300dpi 下 1mm ≈ 11.81px。
struct PageMetrics: Equatable, Sendable {
    let widthMm: Double
    let heightMm: Double
    let dpi: Double

    init(widthMm: Double, heightMm: Double, dpi: Double = 300.0) {
        self.widthMm = widthMm
        self.heightMm = heightMm
        self.dpi = dpi
    }

    private static let mmToPx300dpi = 300.0 / 25.4

    /// 页面宽度对应的定点坐标（0–32767）。
    var widthPoints: Int32 {
        let px = widthMm * Self.mmToPx300dpi
        return Int32(px.rounded(.awayFromZero)).clamped(0...32767)
    }

    var heightPoints: Int32 {
        let px = heightMm * Self.mmToPx300dpi
        return Int32(px.rounded(.awayFromZero)).clamped(0...32767)
    }
}

// MARK: - 视口变换

/// 视口：当前可见区域在页面坐标中的位置与缩放。
/// 缩放平移只改变本结构（视图矩阵），不触发 tile 重烘焙。
struct Viewport: Equatable, Sendable {
    var scale: Double          // 视口缩放倍率
    var offsetX: Int32         // 视口左上角页面坐标（定点）
    var offsetY: Int32

    static let scaleMin = 0.1
    static let scaleMax = 10.0

    init(scale: Double = 1.0, offsetX: Int32 = 0, offsetY: Int32 = 0) {
        self.scale = scale
        self.offsetX = offsetX
        self.offsetY = offsetY
    }

    /// 屏幕坐标 → 页面坐标（定点，远离零舍入）。
    func screenToPage(_ sx: Double, _ sy: Double) -> (Int32, Int32) {
        let px = Double(offsetX) + sx / scale
        let py = Double(offsetY) + sy / scale
        return (Int32(px.rounded(.awayFromZero)).clamped(0...32767),
                Int32(py.rounded(.awayFromZero)).clamped(0...32767))
    }

    /// 页面坐标 → 屏幕坐标（浮点，仅显示用，不落库）。
    func pageToScreen(_ px: Int32, _ py: Int32) -> (Double, Double) {
        return (Double(px - offsetX) * scale, Double(py - offsetY) * scale)
    }

    /// 平移：屏幕位移 → 页面位移（定点舍入，避免累积漂移）。
    func translate(dxScreen: Double, dyScreen: Double) -> Viewport {
        let dpx = Int32((dxScreen / scale).rounded(.awayFromZero))
        let dpy = Int32((dyScreen / scale).rounded(.awayFromZero))
        return Viewport(scale: scale, offsetX: offsetX - dpx, offsetY: offsetY - dpy)
    }

    /// 以屏幕锚点为中心缩放（锚点下页面坐标不变）。
    func zoom(by factor: Double, anchorSx: Double, anchorSy: Double) -> Viewport {
        let newScale = scale * factor
        let anchorPx = Double(offsetX) + anchorSx / scale
        let anchorPy = Double(offsetY) + anchorSy / scale
        let newOffX = Int32((anchorPx - anchorSx / newScale).rounded(.awayFromZero)).clamped(0...32767)
        let newOffY = Int32((anchorPy - anchorSy / newScale).rounded(.awayFromZero)).clamped(0...32767)
        let clampedScale = min(Self.scaleMax, max(Self.scaleMin, newScale))
        return Viewport(scale: clampedScale, offsetX: newOffX, offsetY: newOffY)
    }
}

// MARK: - 内容包围盒（无限画布扩写）

/// 内容包围盒（页面坐标定点整数），动态增长表达无限画布可写区域。
struct ContentBounds: Equatable, Sendable {
    private(set) var minX: Int32 = 0
    private(set) var minY: Int32 = 0
    private(set) var maxX: Int32 = 0
    private(set) var maxY: Int32 = 0
    private(set) var hasContent = false

    mutating func include(_ x: Int32, _ y: Int32) {
        if !hasContent {
            minX = x; maxX = x; minY = y; maxY = y
            hasContent = true
            return
        }
        minX = min(minX, x); minY = min(minY, y)
        maxX = max(maxX, x); maxY = max(maxY, y)
    }

    var width: Int32 { hasContent ? maxX - minX + 1 : 0 }
    var height: Int32 { hasContent ? maxY - minY + 1 : 0 }

    /// 扩写阈值：书写点距视口边缘小于此比例时触发扩写。
    static let edgeExpandRatio = 0.12

    /// 判断书写点是否接近视口边缘（需要扩写提示）。
    func shouldExpand(_ px: Int32, _ py: Int32, viewport: Viewport, screenW: Double, screenH: Double) -> Bool {
        let (sx, sy) = viewport.pageToScreen(px, py)
        let left = screenW * Self.edgeExpandRatio
        let right = screenW * (1.0 - Self.edgeExpandRatio)
        let top = screenH * Self.edgeExpandRatio
        let bottom = screenH * (1.0 - Self.edgeExpandRatio)
        return sx < left || sx > right || sy < top || sy > bottom
    }

    /// 导出裁切边界（内容包围盒 + 留白，不含空白）。
    func exportCrop(margin: Int32 = 16) -> (x: Int32, y: Int32, w: Int32, h: Int32)? {
        guard hasContent else { return nil }
        let x = (minX - margin).clamped(0...32767)
        let y = (minY - margin).clamped(0...32767)
        let w = (width + 2 * margin).clamped(0...32767)
        let h = (height + 2 * margin).clamped(0...32767)
        return (x, y, w, h)
    }
}

private extension Int32 {
    func clamped(_ range: ClosedRange<Int32>) -> Int32 {
        max(range.lowerBound, min(range.upperBound, self))
    }
}
