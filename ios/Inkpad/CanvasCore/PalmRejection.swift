import Foundation

/// 手掌防误触（前端 5.2、5.3，R15）。
///
/// 三层防误触 + 兜底清理，开关为「灵敏度调节」而非「安全开关」。
///
/// 三层：
///   1. 硬件：优先采信系统触点类型；有笔输入时不接受手指落笔
///   2. 时序：笔尖落下前 150ms 内产生的手指触点标记可疑，整段丢弃
///   3. 面积压力：接触面积 > 1.2cm² 且无压感 → 降级为手势候选（基础判据，不可关闭）
///
/// 兜底：单指长按 0.5s 触发「清理最近 3s 误触」。
///
/// 判定原则：宁可漏判（可撤销），不可错杀（丢笔迹不可恢复）。
public enum PalmRejection {
    public static let palmAreaCm2 = 1.2
    public static let penPrecedeMs = 150.0
    public static let longPressMs = 500.0
    public static let misCleanWindowMs = 3000.0

    /// 防误触灵敏度档位（R15）。
    public enum PalmMode {
        case off          // 仅保留面积压力基础判据
        case on           // 默认：三层自动防误触
        case enhanced     // 增强：额外落笔姿态检测
    }

    /// 原始触点采样。
    public struct RawTouch {
        public var x: Double
        public var y: Double
        public var tMs: Double
        public var touchType: String   // "pen" / "finger" / "palm" / "hover"
        public var areaCm2: Double
        public var hasPressure: Bool

        public init(x: Double, y: Double, tMs: Double, touchType: String,
                    areaCm2: Double = 0.0, hasPressure: Bool = false) {
            self.x = x
            self.y = y
            self.tMs = tMs
            self.touchType = touchType
            self.areaCm2 = areaCm2
            self.hasPressure = hasPressure
        }
    }

    /// 综合判定结果。
    public enum Decision {
        case accept
        case reject
        case gesture
    }

    /// 有状态防误触判定器。
    public final class PalmRejector {
        public var mode: PalmMode
        public private(set) var penActive = false
        public private(set) var penDownTMs = 0.0
        private var singleFingerDownTMs = 0.0

        public init(mode: PalmMode = .on) {
            self.mode = mode
        }

        // MARK: - 硬件层

        public func penDown(tMs: Double) {
            penActive = true
            penDownTMs = tMs
        }

        public func penUp() {
            penActive = false
        }

        public func acceptsFingerWhilePenActive() -> Bool { !penActive }

        // MARK: - 时序层

        public func isSuspiciousTiming(_ touch: RawTouch) -> Bool {
            if mode == .off { return false }
            if touch.touchType != "finger" { return false }
            let d = penDownTMs - touch.tMs
            return d > 0.0 && d <= PalmRejection.penPrecedeMs
        }

        // MARK: - 面积压力层（基础判据，不可关闭）

        public func isPalmArea(_ touch: RawTouch) -> Bool {
            touch.areaCm2 > PalmRejection.palmAreaCm2 && !touch.hasPressure
        }

        // MARK: - 主判定

        public func classify(_ touch: RawTouch) -> Decision {
            switch touch.touchType {
            case "hover": return .gesture
            case "pen": return .accept
            case "palm": return .reject
            case "finger":
                if penActive { return .reject }
                if isSuspiciousTiming(touch) { return .reject }
                if isPalmArea(touch) { return .gesture }
                return .gesture
            default: return .gesture
            }
        }

        // MARK: - 兜底：单指长按清理

        public func singleFingerDown(tMs: Double) {
            singleFingerDownTMs = tMs
        }

        public func shouldCleanMistouches(tMs: Double) -> Bool {
            (tMs - singleFingerDownTMs) >= PalmRejection.longPressMs
        }

        public func cleanWindowMs() -> Double { PalmRejection.misCleanWindowMs }
    }

    // MARK: - 无状态判定函数

    public static func isPalmArea(areaCm2: Double, hasPressure: Bool,
                                  thresholdCm2: Double = palmAreaCm2) -> Bool {
        areaCm2 > thresholdCm2 && !hasPressure
    }

    public static func suspiciousTiming(fingerTMs: Double, penDownTMs: Double,
                                        windowMs: Double = penPrecedeMs) -> Bool {
        let d = penDownTMs - fingerTMs
        return d > 0.0 && d <= windowMs
    }
}
