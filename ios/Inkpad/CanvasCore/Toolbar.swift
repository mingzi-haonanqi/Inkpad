import Foundation

// 砚 Inkpad · 工具栏缩放与自动隐藏（M4-1 界面体验纯计算部分）。
//
// 缩放档位 小/标准/大 → 28/36/44pt；连续缩放 0.8–1.3（步进 0.1）。
// 自动隐藏退场时序（前端设计文档 7.2）。

public enum ToolbarCore {
    public static let idleDimMs = 2000.0
    public static let idleHideMs = 5000.0
    public static let penDownFadeMs = 160.0
    public static let penUpRestoreMs = 400.0
    public static let fadeDimMs = 220.0
    public static let dimOpacity = 0.32
    public static let continuousMinScale = 0.8
    public static let continuousMaxScale = 1.3
    public static let continuousStep = 0.1
    public static let defaultToolbarSize = "standard"

    public enum ToolbarPhase: String, Sendable { case visible, dim, hidden }

    public struct ToolbarState: Sendable, Equatable {
        public var phase: ToolbarPhase
        public var opacity: Double
        public var idleMs: Double
        public var panelOpen: Bool
        public var penDown: Bool

        public init(phase: ToolbarPhase = .visible, opacity: Double = 1.0,
                    idleMs: Double = 0.0, panelOpen: Bool = false, penDown: Bool = false) {
            self.phase = phase
            self.opacity = opacity
            self.idleMs = idleMs
            self.panelOpen = panelOpen
            self.penDown = penDown
        }
    }

    private static let iconBase: [String: Double] = [
        "small": 28.0, "standard": 36.0, "large": 44.0,
    ]

    /// 缩放档位 → 图标基准尺寸。非法值回退标准档。
    public static func toolbarIconSize(_ size: String) -> Double {
        iconBase[size] ?? iconBase[defaultToolbarSize]!
    }

    /// 连续缩放：夹紧到 [0.8, 1.3] 并量化到 0.1 步进。
    public static func continuousScale(_ scale: Double) -> Double {
        if scale <= continuousMinScale { return continuousMinScale }
        if scale >= continuousMaxScale { return continuousMaxScale }
        let steps = (scale - continuousMinScale) / continuousStep
        return continuousMinScale + steps.rounded() * continuousStep
    }

    /// 工具栏显示倍率（相对标准档）。连续缩放与档位互斥。
    public static func toolbarScaleFactor(_ size: String, continuous: Double? = nil) -> Double {
        if let c = continuous { return continuousScale(c) }
        return toolbarIconSize(size) / iconBase[defaultToolbarSize]!
    }

    /// 推进退场状态机一步（纯函数，返回新状态）。
    public static func stepToolbar(_ state: ToolbarState, dtMs: Double,
                                   panelOpen: Bool, penDown: Bool,
                                   autoHide: Bool = true) -> ToolbarState {
        var s = state
        s.panelOpen = panelOpen
        s.penDown = penDown

        if !autoHide {
            return ToolbarState(phase: .visible, opacity: 1.0, idleMs: 0.0,
                                panelOpen: panelOpen, penDown: penDown)
        }
        if panelOpen {
            return ToolbarState(phase: .visible, opacity: 1.0, idleMs: 0.0,
                                panelOpen: true, penDown: penDown)
        }
        // 笔尖触纸边沿
        if penDown && !state.penDown {
            return ToolbarState(phase: .hidden, opacity: 0.0, idleMs: 0.0,
                                panelOpen: false, penDown: true)
        }
        // 抬笔边沿
        if !penDown && state.penDown {
            return ToolbarState(phase: .hidden, opacity: 0.0, idleMs: -penUpRestoreMs,
                                panelOpen: false, penDown: false)
        }
        // 抬笔后恢复等待（idle 为负）
        if s.idleMs < 0 && !penDown {
            s.idleMs += dtMs
            if s.idleMs >= 0 {
                return ToolbarState(phase: .visible, opacity: 1.0, idleMs: 0.0,
                                    panelOpen: false, penDown: false)
            }
            return ToolbarState(phase: .hidden, opacity: 0.0, idleMs: s.idleMs,
                                panelOpen: false, penDown: false)
        }
        // 书写持续
        if penDown {
            return ToolbarState(phase: .hidden, opacity: 0.0, idleMs: 0.0,
                                panelOpen: false, penDown: true)
        }
        // 静止累计
        s.idleMs += dtMs
        if s.idleMs >= idleHideMs {
            s.phase = .hidden; s.opacity = 0.0
        } else if s.idleMs >= idleDimMs {
            s.phase = .dim; s.opacity = dimOpacity
        } else {
            s.phase = .visible; s.opacity = 1.0
        }
        return s
    }

    public static func resetToolbar() -> ToolbarState { ToolbarState() }
}
