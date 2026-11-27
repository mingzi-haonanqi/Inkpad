import Foundation

/// 纸张模板参数表（前端 7.8，R18）。
///
/// 纸张作为页面背景渲染（背景层直接采样，见渲染管线 4.5）。
/// 切换纸张仅改变背景模板，不改动已有笔迹坐标与页面尺寸。
///
/// 每种模板定义渲染参数（线间距 mm、线宽 mm、线颜色、方格/点阵布局），
/// 供背景层采样；不含 UI 绘制代码，不参与笔迹导出（可选保留）。
public enum Paper {
    public struct PaperSpec: Equatable, Sendable {
        public var spacingMm: Double
        public var lineWidthMm: Double
        public var color: String
        public var drawVertical: Bool
        public var dotted: Bool

        public init(spacingMm: Double, lineWidthMm: Double, color: String,
                    drawVertical: Bool = false, dotted: Bool = false) {
            self.spacingMm = spacingMm
            self.lineWidthMm = lineWidthMm
            self.color = color
            self.drawVertical = drawVertical
            self.dotted = dotted
        }
    }

    private static let specs: [PaperTemplate: PaperSpec] = [
        .blank: PaperSpec(spacingMm: 0.0, lineWidthMm: 0.0, color: "#00000000"),
        .lined: PaperSpec(spacingMm: 8.0, lineWidthMm: 0.3, color: "#335C81BF"),
        .grid: PaperSpec(spacingMm: 5.0, lineWidthMm: 0.2, color: "#B8C4D04D", drawVertical: true),
        .draft: PaperSpec(spacingMm: 8.0, lineWidthMm: 0.15, color: "#9AA5B14D"),
        .dots: PaperSpec(spacingMm: 5.0, lineWidthMm: 0.0, color: "#8892A04D", dotted: true),
    ]

    public static func spec(_ template: PaperTemplate) -> PaperSpec {
        specs[template] ?? specs[.blank]!
    }

    public static func hasLines(_ template: PaperTemplate) -> Bool {
        template != .blank
    }

    public static func isDotted(_ template: PaperTemplate) -> Bool {
        spec(template).dotted
    }

    public static func isGrid(_ template: PaperTemplate) -> Bool {
        spec(template).drawVertical
    }
}
