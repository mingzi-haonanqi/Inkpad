import Foundation

// 砚 Inkpad · 视觉阶梯与交互细节（M4-3 界面体验纯计算部分）。
//
// 三级对比度：墨 ≥ 12:1；中性工具 ≤ 3:1；功能强调色 ≥ 3:1（可辨识）。
// 缓动 cubic-bezier(.32,.72,0,1)，动效 220ms。色板默认 5 色 → 展开 12 色。

public enum DesignSystemCore {
    public static let inkMinContrast = 12.0
    public static let toolMaxContrast = 3.0
    public static let accentMinContrast = 3.0
    public static let paperMinArea = 0.70
    public static let motionDurationMs = 220

    public static let paperLight = "#FDFDFB"
    public static let paperDark = "#1B1D21"
    public static let inkLight = "#16181D"
    public static let inkDark = "#EDEFF2"
    public static let surfaceLight = "#F5F5F3"
    public static let surfaceDark = "#232529"
    public static let primaryLight = "#2F6BFF"
    public static let primaryDark = "#5B8CFF"
    public static let dangerLight = "#E5484D"
    public static let dangerDark = "#FF6B6E"

    public static let easeOut = "cubic-bezier(.32,.72,0,1)"
    public static let radiusCapsule = 999.0
    public static let radiusControl = 10.0
    public static let radiusCard = 14.0
    public static let radiusDrawer = 20.0

    public static let defaultPalette = ["#16181D", "#2F6BFF", "#E5484D", "#2FBF71", "#F5A623"]
    public static let fullPalette = [
        "#16181D", "#5A5A66", "#2F6BFF", "#00A6A6", "#2FBF71", "#F5A623",
        "#E5484D", "#E8457A", "#9B5DE5", "#F15BB5", "#8B5A2B", "#FFFFFF",
    ]

    public struct ContrastVerdict: Sendable, Equatable {
        public var inkOk: Bool
        public var toolOk: Bool
        public var accentOk: Bool
        public var paperOk: Bool

        public var allOk: Bool { inkOk && toolOk && accentOk && paperOk }
    }

    private static func srgbLinear(_ c: Double) -> Double {
        let v = c / 255.0
        return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
    }

    private static func relativeLuminance(_ r: Int, _ g: Int, _ b: Int) -> Double {
        0.2126 * srgbLinear(Double(r)) + 0.7152 * srgbLinear(Double(g)) +
            0.0722 * srgbLinear(Double(b))
    }

    private static func hexToRgb(_ color: String) -> (Int, Int, Int) {
        let c = color.replacingOccurrences(of: "#", with: "")
        guard c.count == 6, let v = Int(c, radix: 16) else { return (0, 0, 0) }
        return ((v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF)
    }

    /// WCAG 对比度（1–21）。
    public static func contrastRatio(_ fg: String, _ bg: String) -> Double {
        let (r1, g1, b1) = hexToRgb(fg)
        let (r2, g2, b2) = hexToRgb(bg)
        let l1 = relativeLuminance(r1, g1, b1)
        let l2 = relativeLuminance(r2, g2, b2)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    public static func inkContrastOk(_ ink: String, _ paper: String) -> Bool {
        contrastRatio(ink, paper) >= inkMinContrast
    }

    public static func toolContrastOk(_ tool: String, _ paper: String) -> Bool {
        contrastRatio(tool, paper) <= toolMaxContrast
    }

    public static func accentContrastOk(_ accent: String, _ paper: String) -> Bool {
        contrastRatio(accent, paper) >= accentMinContrast
    }

    public static func paperAreaOk(_ paperAreaRatio: Double) -> Bool {
        paperAreaRatio >= paperMinArea
    }

    public static func validateContrast(ink: String, tool: String, accent: String,
                                        paper: String, paperAreaRatio: Double) -> ContrastVerdict {
        ContrastVerdict(inkOk: inkContrastOk(ink, paper),
                        toolOk: toolContrastOk(tool, paper),
                        accentOk: accentContrastOk(accent, paper),
                        paperOk: paperAreaOk(paperAreaRatio))
    }

    public static func themeColors(dark: Bool) -> [String: String] {
        if dark {
            return ["paper": paperDark, "ink": inkDark, "surface": surfaceDark,
                    "primary": primaryDark, "danger": dangerDark]
        }
        return ["paper": paperLight, "ink": inkLight, "surface": surfaceLight,
                "primary": primaryLight, "danger": dangerLight]
    }
}
