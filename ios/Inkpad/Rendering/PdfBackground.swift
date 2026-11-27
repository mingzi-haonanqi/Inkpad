import Foundation

/// PDF 背景与批注对齐（前端 4.5，R4/R5，P3）。
///
/// PDF 作为「纸上的印刷内容」，笔迹为「墨」。批注与印刷内容永久对齐，
/// 缩放/分屏/切主题均不漂移。对齐靠「页面原点与 PDF 页原点重合」实现，
/// 不做裁白边、不做重排。
///
/// 背景资源由 PageRepository.backgroundUrl(pageId) 返回本地文件 URL，
/// 前端只负责解码与绘制，不解析 PDF 原文件、不读取备份包内部结构。
public enum PdfBackground {
    public static let maxEdgePx = 2048
    public static let hiResScaleThreshold = 2.0
    public static let cacheWindow = 1

    /// PDF 页面物理尺寸（pt）。
    public struct PdfPageSize: Equatable {
        public var widthPt: Double
        public var heightPt: Double

        public init(widthPt: Double, heightPt: Double) {
            self.widthPt = widthPt
            self.heightPt = heightPt
        }
    }

    /// 按长边 2048px 计算渲染分辨率，等比缩放短边。
    public static func renderResolution(widthPt: Double, heightPt: Double,
                                        maxEdge: Int = maxEdgePx) -> (Int, Int) {
        let longEdge = max(widthPt, heightPt)
        if longEdge <= 0.0 { return (1, 1) }
        let ratio = Double(maxEdge) / longEdge
        let w = max(1, Int((widthPt * ratio).rounded()))
        let h = max(1, Int((heightPt * ratio).rounded()))
        return (w, h)
    }

    /// 缩放是否超过 200%（需生成高清切片）。
    public static func needsHiRes(_ scale: Double, threshold: Double = hiResScaleThreshold) -> Bool {
        scale > threshold
    }

    /// 高清切片区域（页面坐标）。
    public struct HiResRegion: Equatable {
        public var x: Int
        public var y: Int
        public var w: Int
        public var h: Int

        public init(x: Int, y: Int, w: Int, h: Int) {
            self.x = x
            self.y = y
            self.w = w
            self.h = h
        }
    }

    /// 缩放超过 200% 时，计算当前视口对应的页面区域。
    public static func hiResRegion(viewportScale: Double, pageW: Int, pageH: Int,
                                   viewportX: Int, viewportY: Int,
                                   screenW: Int, screenH: Int) -> HiResRegion? {
        guard needsHiRes(viewportScale) else { return nil }
        let x0 = max(0, viewportX)
        let y0 = max(0, viewportY)
        let x1 = min(pageW, Int((Double(viewportX) + Double(screenW) / viewportScale).rounded()))
        let y1 = min(pageH, Int((Double(viewportY) + Double(screenH) / viewportScale).rounded()))
        guard x1 > x0, y1 > y0 else { return nil }
        return HiResRegion(x: x0, y: y0, w: x1 - x0, h: y1 - y0)
    }

    /// PDF 坐标 → 归一化页面坐标（比例 0–1），页面原点与 PDF 页原点重合。
    public static func alignPageOrigin(pdfX: Double, pdfY: Double,
                                       pdfWpt: Double, pdfHpt: Double) -> (Double, Double) {
        guard pdfWpt > 0.0, pdfHpt > 0.0 else { return (0.0, 0.0) }
        return (pdfX / pdfWpt, pdfY / pdfHpt)
    }

    /// 背景页缓存窗口（当前页 + 前后各 window 页）。
    public final class BackgroundCache {
        public var currentPage: Int
        public let window: Int

        public init(currentPage: Int = 0, window: Int = PdfBackground.cacheWindow) {
            self.currentPage = currentPage
            self.window = window
        }

        public func shouldCache(_ pageIndex: Int) -> Bool {
            abs(pageIndex - currentPage) <= window
        }

        public func windowPages(totalPages: Int) -> [Int] {
            guard totalPages > 0 else { return [] }
            let lo = max(0, currentPage - window)
            let hi = min(totalPages - 1, currentPage + window)
            return Array(lo...hi)
        }

        public func setCurrent(_ pageIndex: Int) {
            currentPage = pageIndex
        }
    }
}
