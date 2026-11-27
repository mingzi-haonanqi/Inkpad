import Foundation

// 砚 Inkpad · 页面导出（M2-4 前端导出渲染纯计算部分）。
//
// PDF 300dpi 等效、PNG tile 合成、分享图 2x。无限画布裁切复用 bounds.exportCrop。

public enum ExportCore {
    public static let ptPerInch = 72.0
    public static let mmPerInch = 25.4
    public static let pdfDpi = 300.0
    public static let shareScale = 2.0

    public enum ExportFormat: String, Sendable, CaseIterable {
        case pdf
        case png
        case image
    }

    public static func mmToPoints(_ mm: Double) -> Double { mm / mmPerInch * ptPerInch }

    public static func pointsToMm(_ pt: Double) -> Double { pt / ptPerInch * mmPerInch }

    /// 页面物理尺寸（mm）→ 导出像素（按 dpi）。300dpi A4 → 2480×3508。
    public static func exportPixelSize(widthMm: Double, heightMm: Double,
                                       dpi: Double = pdfDpi) -> (Int, Int) {
        let w = (widthMm / mmPerInch * dpi).rounded(.awayFromZero)
        let h = (heightMm / mmPerInch * dpi).rounded(.awayFromZero)
        return (Int(w), Int(h))
    }

    /// 分享图：视口截图按 2x。
    public static func sharePixelSize(screenW: Int, screenH: Int,
                                      scale: Double = shareScale) -> (Int, Int) {
        (Int(Double(screenW) * scale), Int(Double(screenH) * scale))
    }

    public static func isVectorFormat(_ fmt: ExportFormat) -> Bool { fmt == .pdf }

    public static func supportsTransparentBackground(_ fmt: ExportFormat) -> Bool { fmt == .png }
}
