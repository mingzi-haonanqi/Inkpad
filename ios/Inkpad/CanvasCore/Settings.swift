import Foundation

// 砚 Inkpad · 设置页与异常状态框架（M4-4 界面体验纯计算部分）。
//
// 状态字典（每个异常一种说法 + 下一步）：识别中/未识别/备份未完成/空间不足/内容将丢失。
// 规则：错误不进模态框；可逆优先，删除后 5 秒撤销条兜底。

public enum SettingsCore {
    public static let undoBarDurationMs = 5000

    public enum StatusKind: String, Sendable {
        case recognizing, notRecognized, backupStale, quotaExceeded, unsaved
    }

    public struct StatusMessage: Sendable, Equatable {
        public var kind: StatusKind
        public var text: String
        public var presentation: String   // progressDot / footnote / strip / modal
        public var action: String
        public var modal: Bool

        public init(kind: StatusKind, text: String, presentation: String,
                    action: String, modal: Bool) {
            self.kind = kind
            self.text = text
            self.presentation = presentation
            self.action = action
            self.modal = modal
        }
    }

    /// 状态字典：返回唯一文案与呈现形态。
    public static func statusMessage(_ kind: StatusKind, pendingPages: Int = 0,
                                     daysAgo: Int = 0) -> StatusMessage {
        switch kind {
        case .recognizing:
            return StatusMessage(kind: kind, text: "", presentation: "progressDot",
                                 action: "", modal: false)
        case .notRecognized:
            return StatusMessage(kind: kind, text: "还有 \(pendingPages) 页在识别，稍后可见",
                                 presentation: "footnote", action: "", modal: false)
        case .backupStale:
            return StatusMessage(kind: kind, text: backupAgeText(daysAgo),
                                 presentation: "footnote", action: "", modal: false)
        case .quotaExceeded:
            return StatusMessage(kind: kind, text: "空间不足，已暂停备份。去清理",
                                 presentation: "strip", action: "去清理", modal: false)
        case .unsaved:
            return StatusMessage(kind: kind, text: "这页有未保存的修改，先保存再离开",
                                 presentation: "modal", action: "先保存再离开", modal: true)
        }
    }

    /// 备份时间描述：「上次备份 X 天前」，当天为「上次备份今天」。
    public static func backupAgeText(_ daysAgo: Int) -> String {
        daysAgo <= 0 ? "上次备份今天" : "上次备份 \(daysAgo) 天前"
    }

    /// 全产品唯一模态是「内容将丢失」。
    public static func isModal(_ kind: StatusKind) -> Bool { kind == .unsaved }

    public struct UndoBar: Sendable, Equatable {
        public var remainingMs: Int
        public var active: Bool

        public init(remainingMs: Int, active: Bool = true) {
            self.remainingMs = remainingMs
            self.active = active
        }

        public func tick(_ dtMs: Int) -> UndoBar {
            guard active else { return self }
            let remaining = remainingMs - dtMs
            return remaining <= 0 ? UndoBar(remainingMs: 0, active: false)
                                  : UndoBar(remainingMs: remaining, active: true)
        }
    }

    public static func newUndoBar() -> UndoBar { UndoBar(remainingMs: undoBarDurationMs) }

    public static func undoBarActive(_ bar: UndoBar) -> Bool {
        bar.active && bar.remainingMs > 0
    }
}
