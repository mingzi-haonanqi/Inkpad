import Foundation

// 砚 Inkpad · 双形态适配（M4-2 界面体验纯计算部分）。
//
// 断点：短边 < 600pt → 手机竖屏；≥ 600pt → 平板/横屏。
// iPad Split View 下视口缩小自动降级，坐标体系不变；旋转不重排。

public enum AdaptCore {
    public static let breakpointPt = 600.0
    public static let panelHeightPhone = 0.40
    public static let panelHeightTablet = 0.22
    public static let drawerWidthMaxPt = 360.0

    public enum FormFactor: String, Sendable { case phone, tablet }
    public enum ToolbarDock: String, Sendable { case bottom, floating }
    public enum DrawerStyle: String, Sendable { case fullscreen, sidebar }

    public struct AdaptSpec: Sendable, Equatable {
        public var form: FormFactor
        public var toolbarDock: ToolbarDock
        public var drawer: DrawerStyle
        public var thumbnailStrip: Bool
        public var panelHeightRatio: Double
        public var drawerWidthMax: Double
        public var singleHand: Bool

        public init(form: FormFactor, toolbarDock: ToolbarDock, drawer: DrawerStyle,
                    thumbnailStrip: Bool, panelHeightRatio: Double,
                    drawerWidthMax: Double, singleHand: Bool) {
            self.form = form
            self.toolbarDock = toolbarDock
            self.drawer = drawer
            self.thumbnailStrip = thumbnailStrip
            self.panelHeightRatio = panelHeightRatio
            self.drawerWidthMax = drawerWidthMax
            self.singleHand = singleHand
        }
    }

    /// 按视口短边判定形态。
    public static func detectForm(widthPt: Double, heightPt: Double) -> FormFactor {
        min(widthPt, heightPt) < breakpointPt ? .phone : .tablet
    }

    /// iPad Split View 降级判定。
    public static func isSplitViewDegraded(widthPt: Double, heightPt: Double) -> Bool {
        min(widthPt, heightPt) < breakpointPt
    }

    /// 完整双形态决策。
    public static func adaptSpec(widthPt: Double, heightPt: Double) -> AdaptSpec {
        if detectForm(widthPt: widthPt, heightPt: heightPt) == .phone {
            return AdaptSpec(form: .phone, toolbarDock: .bottom, drawer: .fullscreen,
                             thumbnailStrip: false, panelHeightRatio: panelHeightPhone,
                             drawerWidthMax: widthPt, singleHand: true)
        }
        return AdaptSpec(form: .tablet, toolbarDock: .floating, drawer: .sidebar,
                         thumbnailStrip: true, panelHeightRatio: panelHeightTablet,
                         drawerWidthMax: drawerWidthMaxPt, singleHand: false)
    }

    /// 面板高度上限（pt）。
    public static func panelHeightLimit(heightPt: Double, form: FormFactor) -> Double {
        let ratio = form == .phone ? panelHeightPhone : panelHeightTablet
        return heightPt * ratio
    }

    /// 库抽屉宽度（pt）。
    public static func drawerWidthLimit(form: FormFactor, widthPt: Double) -> Double {
        form == .phone ? widthPt : min(widthPt, drawerWidthMaxPt)
    }

    /// 单手可达热区（下半部 40%）。
    public static func isSingleHandReachable(yPt: Double, heightPt: Double) -> Bool {
        yPt >= heightPt * (1.0 - panelHeightPhone)
    }
}
