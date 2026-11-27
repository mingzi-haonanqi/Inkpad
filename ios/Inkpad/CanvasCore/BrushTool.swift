// 砚 Inkpad · BrushTool（Swift）
// 笔刷工具（前端 6.4a）：多种画笔的质感参数与行为。
//
// 笔型只影响「正在书写」的笔迹质感，切换笔型不改变已写笔迹。
// 激光笔为临时轨迹，约 1.5s 后淡出，不落墨、不进撤销栈、不导出。
//
// 参数与 Python 参考实现（reference/canvas_core/brush.py）及测试向量
// （contract-cases/canvas_core_cases.json）保持一致。

import Foundation

// MARK: - 混合模式 / 边缘质感

public enum BlendMode: String {
    case normal, multiply, screen, additive
}

public enum EdgeStyle: String {
    case hard, soft
}

// MARK: - 笔型质感参数

/// 单种笔型的质感参数（前端 6.4a）。
public struct BrushSpec: Equatable {
    public let pressureSensitive: Bool   // 是否随压力调制笔宽
    public let fixedWidth: Bool          // 是否固定宽度（无起收笔渐入衰减）
    public let edge: EdgeStyle           // 硬边/软边
    public let blend: BlendMode          // 混合模式
    public let grainAlpha: Double        // 颗粒半透明度（铅笔软边颗粒）
    public let glowRadius: Double        // 发光光晕半径（激光笔）
    public let wideBand: Double          // 荧光笔固定宽幅（毫米）
    public let inks: Bool                // 是否落墨（进入存储与撤销栈）
    public let fadeOutMs: Int            // 抬笔后淡出时长（毫秒）

    public init(
        pressureSensitive: Bool, fixedWidth: Bool, edge: EdgeStyle, blend: BlendMode,
        grainAlpha: Double = 0.0, glowRadius: Double = 0.0, wideBand: Double = 0.0,
        inks: Bool = true, fadeOutMs: Int = 0
    ) {
        self.pressureSensitive = pressureSensitive
        self.fixedWidth = fixedWidth
        self.edge = edge
        self.blend = blend
        self.grainAlpha = grainAlpha
        self.glowRadius = glowRadius
        self.wideBand = wideBand
        self.inks = inks
        self.fadeOutMs = fadeOutMs
    }
}

// MARK: - 笔刷工具

public enum BrushTool {
    /// 激光笔淡出时长（前端 6.4a：约 1.5s）。
    public static let laserFadeMs = 1500

    /// 笔型质感参数表（前端 6.4a）。
    public static func spec(_ tool: StrokeTool) -> BrushSpec {
        switch tool {
        case .pen:
            return BrushSpec(pressureSensitive: false, fixedWidth: false,
                             edge: .hard, blend: .normal)
        case .pencil:
            return BrushSpec(pressureSensitive: true, fixedWidth: false,
                             edge: .soft, blend: .normal, grainAlpha: 0.35)
        case .highlighter:
            return BrushSpec(pressureSensitive: false, fixedWidth: true,
                             edge: .hard, blend: .multiply, wideBand: 2.0)
        case .laser:
            return BrushSpec(pressureSensitive: false, fixedWidth: true,
                             edge: .soft, blend: .additive, glowRadius: 1.5,
                             inks: false, fadeOutMs: laserFadeMs)
        case .eraser:
            return BrushSpec(pressureSensitive: false, fixedWidth: true,
                             edge: .hard, blend: .normal, inks: false)
        }
    }

    /// 荧光笔按色值明暗选混合模式：亮色 multiply、暗色 screen（前端 6.4a）。
    public static func blendMode(for tool: StrokeTool, color: String) -> BlendMode {
        if tool == .highlighter {
            return isLightColor(color) ? .multiply : .screen
        }
        return spec(tool).blend
    }

    /// 判断 #RRGGBB 颜色是否为「亮色」（Rec.709 感知亮度 > 128）。
    public static func isLightColor(_ color: String) -> Bool {
        let hex = color.replacingOccurrences(of: "#", with: "")
        guard hex.count >= 6,
              let r = Int(hex.prefix(2), radix: 16),
              let g = Int(hex.dropFirst(2).prefix(2), radix: 16),
              let b = Int(hex.dropFirst(4).prefix(2), radix: 16) else {
            return true
        }
        let luminance = 0.2126 * Double(r) + 0.7152 * Double(g) + 0.0722 * Double(b)
        return luminance > 128.0
    }

    /// 按笔型计算整条笔画每点宽度。
    public static func strokeWidths(_ tool: StrokeTool, base: Double,
                                    points: [CanvasPoint]) -> [Double] {
        let s = spec(tool)
        var effBase = base
        if tool == .highlighter && s.wideBand > 0 { effBase = s.wideBand }
        return StrokeWidth.widths(for: points, base: effBase, fixedWidth: s.fixedWidth)
    }

    /// 是否落墨：激光笔不落墨、不进撤销栈、不导出（前端 6.4a）。
    public static func isInk(_ tool: StrokeTool) -> Bool {
        return spec(tool).inks
    }

    /// 抬笔后淡出时长（毫秒）；激光笔约 1.5s，其余 0。
    public static func fadeOutMs(_ tool: StrokeTool) -> Int {
        return spec(tool).fadeOutMs
    }

    /// 激光笔淡出透明度曲线：线性淡出，t=0 满高亮，t=1500ms 归零。
    public static func laserAlpha(_ elapsedMs: Double) -> Double {
        if elapsedMs <= 0 { return 1.0 }
        if elapsedMs >= Double(laserFadeMs) { return 0.0 }
        return 1.0 - elapsedMs / Double(laserFadeMs)
    }
}
