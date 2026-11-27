// 砚 Inkpad · 渲染层（iOS）—— 手势判定状态机（M1-1b）
// 对应前端设计文档 5.4 手势判定，5.2 输入事件分类，5.3 三层防误触。
//
// 核心约束：
//   - 所有导航手势均为双指或以上起步，单指不分配给任何导航行为
//   - 书写与手势互斥，笔优先
//
// 与 Python 参考实现 reference/canvas_core/gesture.py、Kotlin 实现保持一致。

import Foundation

// MARK: - 输入触点类型

public enum TouchType {
    case pen        // 手写笔 → 书写
    case finger     // 手指 → 手势候选
    case palm       // 手掌 → 丢弃
    case hover      // 悬停 → 仅铅笔预览
}

// MARK: - 手势类型

public enum Gesture {
    case none
    case draw           // 书写（单指，笔优先）
    case pan            // 平移（双指同向 > 8pt）
    case zoom           // 缩放（双指间距比例变化 > 3%）
    case undo           // 双指轻点
    case redo           // 三指轻点
    case openLibrary    // 双指自顶栏下滑
    case newPage        // 双指上滑
    case overview       // 捏合至 60% 以下
    case insertMenu     // 长按空白
    case reset100       // 双击空白复位 100%
}

// MARK: - 触点采样

public struct TouchPoint: Equatable {
    public var x: Double
    public var y: Double
    public var tMs: Double
    public var touchType: TouchType

    public init(x: Double, y: Double, tMs: Double, touchType: TouchType = .finger) {
        self.x = x
        self.y = y
        self.tMs = tMs
        self.touchType = touchType
    }
}

// MARK: - 阈值常量（前端 5.4）

public enum GestureThresholds {
    public static let panDistancePt = 8.0
    public static let zoomRatioChange = 0.03
    public static let tapIntervalMs = 250.0
    public static let tapDistancePt = 10.0
    public static let doubleTapMs = 300.0
    public static let libraryTopRatio = 0.15
    public static let libraryDistancePt = 60.0
    public static let newPageDistancePt = 80.0
    public static let newPageVelocity = 300.0
    public static let overviewScale = 0.6
    public static let longPressMs = 600.0
    public static let longPressDistancePt = 8.0
    public static let palmAreaCm2 = 1.2
}

// MARK: - 无状态判定函数

public enum GestureClassifier {
    /// 输入事件分类（前端 5.2 / 5.3 面积压力层）。
    /// 手指面积 > 1.2cm² 且无压感 → 降级为手掌（丢弃）。
    public static func classify(_ t: TouchType, areaCm2: Double = 0, hasPressure: Bool = false) -> TouchType {
        switch t {
        case .pen: return .pen
        case .hover: return .hover
        case .finger where areaCm2 > GestureThresholds.palmAreaCm2 && !hasPressure:
            return .palm
        default: return t
        }
    }

    /// 单指落下：笔 → 书写；手指单指不产生书写也不产生导航。
    public static func isDraw(_ t: TouchType) -> Bool { t == .pen }

    /// 双指落下并同向移动，中心位移 > 8pt → 平移。
    public static func isPan(fingerCount: Int, centerDx: Double, centerDy: Double) -> Bool {
        guard fingerCount >= 2 else { return false }
        return (centerDx * centerDx + centerDy * centerDy).squareRoot() > GestureThresholds.panDistancePt
    }

    /// 双指间距比例变化 > 3% → 缩放。
    public static func isZoom(spanRatio: Double) -> Bool {
        abs(spanRatio - 1.0) > GestureThresholds.zoomRatioChange
    }

    /// 松手时比例 < 0.6 → 页面总览。
    public static func isOverview(scale: Double) -> Bool { scale < GestureThresholds.overviewScale }

    /// 双击空白，间隔 < 300ms → 复位 100%。
    public static func isResetDoubleTap(intervalMs: Double) -> Bool { intervalMs < GestureThresholds.doubleTapMs }

    /// 双指中心点。
    public static func twoFingerCenter(_ points: [TouchPoint]) -> (Double, Double) {
        guard points.count >= 2 else { return (0, 0) }
        return ((points[0].x + points[1].x) / 2.0, (points[0].y + points[1].y) / 2.0)
    }

    /// 双指间距（pt）。
    public static func twoFingerSpan(_ points: [TouchPoint]) -> Double {
        guard points.count >= 2 else { return 0 }
        let dx = points[0].x - points[1].x
        let dy = points[0].y - points[1].y
        return (dx * dx + dy * dy).squareRoot()
    }
}

// MARK: - 有状态手势识别器

public final class GestureRecognizer {
    public private(set) var activePoints: [TouchPoint] = []
    public private(set) var gesture: Gesture = .none
    private var initialSpan: Double = 0
    private var initialCenter: (Double, Double) = (0, 0)
    private var lastTapMs: Double = 0
    private var tapPending = false

    public init() {}

    /// 触点落下。
    @discardableResult
    public func begin(_ p: TouchPoint) -> Gesture? {
        activePoints.append(p)
        if gesture == .none && activePoints.count == 1 {
            if p.touchType == .pen {
                gesture = .draw
                return .draw
            }
            return nil
        }
        if activePoints.count == 2 && gesture == .none {
            initialSpan = GestureClassifier.twoFingerSpan(activePoints)
            initialCenter = GestureClassifier.twoFingerCenter(activePoints)
        }
        return nil
    }

    /// 触点移动。
    @discardableResult
    public func update(_ points: [TouchPoint]) -> Gesture? {
        guard !points.isEmpty else { return nil }
        activePoints = points
        if gesture == .draw { return nil }

        if activePoints.count >= 2 {
            let span = GestureClassifier.twoFingerSpan(activePoints)
            if initialSpan > 0 {
                let ratio = span / initialSpan
                if GestureClassifier.isZoom(spanRatio: ratio) {
                    if gesture != .zoom {
                        gesture = .zoom
                        return .zoom
                    }
                    return nil
                }
            }
            let (cx, cy) = GestureClassifier.twoFingerCenter(activePoints)
            let dx = cx - initialCenter.0
            let dy = cy - initialCenter.1
            if GestureClassifier.isPan(fingerCount: 2, centerDx: dx, centerDy: dy)
                && (gesture == .none || gesture == .pan) {
                if gesture != .pan {
                    gesture = .pan
                    return .pan
                }
            }
        }
        return nil
    }

    /// 触点抬起，输出终态手势。
    @discardableResult
    public func end(_ p: TouchPoint, scale: Double = 1.0) -> Gesture? {
        if let idx = activePoints.firstIndex(of: p) {
            activePoints.remove(at: idx)
        }
        let g = gesture
        if g == .zoom && GestureClassifier.isOverview(scale: scale) {
            reset()
            return .overview
        }
        if activePoints.isEmpty { reset() }
        return nil
    }

    /// 单击（用于双击复位）。间隔 < 300ms 判为双击复位。
    @discardableResult
    public func tap(tMs: Double) -> Gesture? {
        if tapPending && GestureClassifier.isResetDoubleTap(intervalMs: tMs - lastTapMs) {
            tapPending = false
            return .reset100
        }
        tapPending = true
        lastTapMs = tMs
        return nil
    }

    private func reset() {
        gesture = .none
        initialSpan = 0
        initialCenter = (0, 0)
    }
}
