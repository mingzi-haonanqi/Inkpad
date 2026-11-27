import Foundation

/// 插入内容（前端 7.x，R9 手势-按钮等价）。
///
/// 插入三类内容：图片、PDF、文本。核心算法：
///   - 文本块定位：屏幕坐标 → 页面定点坐标，fontSizeMm → 定点字号
///   - 插入内容不破坏已有笔迹坐标（独立内容层，坐标体系 0–32767 不变）
///   - 图片/PDF 作为背景资源（BackgroundDTO.kind=image/pdf），缩放/分屏位置不变
///
/// 契约 TextBlockDTO：id / rect: RectI / text / fontSizeMm / color。
public enum Insert {
    public static let coordMax = 32767

    /// 字号 mm → 定点坐标高度（0–32767）。
    public static func fontSizeToPoints(_ fontSizeMm: Double, dpi: Double = 300.0) -> Int {
        let v = Int((fontSizeMm * (dpi / 25.4)).rounded())
        return max(0, min(coordMax, v))
    }

    /// 由插入锚点 + 文本 + 字号估算文本块包围盒（页面定点坐标）。
    public static func textBlockRect(x: Int, y: Int, text: String,
                                     fontSizeMm: Double, dpi: Double = 300.0) -> RectI {
        let fontPt = fontSizeToPoints(fontSizeMm, dpi)
        let charW = max(1, Int((Double(fontPt) * 0.6).rounded()))
        let w = charW * max(1, text.count)
        let h = max(1, Int((Double(fontPt) * 1.2).rounded()))
        return RectI(x: max(0, min(coordMax, x)),
                     y: max(0, min(coordMax, y)),
                     w: max(0, min(coordMax, w)),
                     h: max(0, min(coordMax, h)))
    }

    /// 插入锚点（屏幕坐标）→ 页面定点坐标。
    public static func screenToPageAnchor(sx: Double, sy: Double, scale: Double,
                                          offsetX: Int, offsetY: Int) -> (Int, Int) {
        let px = Int((Double(offsetX) + sx / scale).rounded())
        let py = Int((Double(offsetY) + sy / scale).rounded())
        return (max(0, min(coordMax, px)), max(0, min(coordMax, py)))
    }

    /// 是否背景类内容（image/pdf），而非独立文本层。
    public static func isBackgroundKind(_ kind: String) -> Bool {
        kind == "image" || kind == "pdf"
    }
}
