import Foundation

// 砚 Inkpad · 手写转字体（R12，M3-2）：识别 + 重排，低置信度不转。
//
// 纯计算层：置信度门槛（0.55）、作用域判定（公式/图形/涂改不参与）、
// 转换决策。实际识别由端侧模型完成，本模块提供与模型无关的判定逻辑。

public enum ConvertCore {
    public static let confidenceThreshold = 0.55
    public static let lowConfidenceHint = "识别不清，无法转换"

    public enum Scope: String, Sendable {
        case text
        case formula
        case shape
        case scribble
    }

    public struct StrokeRecognition: Sendable {
        public var strokeId: String
        public var text: String
        public var confidence: Double
        public var scope: Scope

        public init(strokeId: String, text: String = "", confidence: Double = 0.0, scope: Scope = .text) {
            self.strokeId = strokeId
            self.text = text
            self.confidence = confidence
            self.scope = scope
        }
    }

    public struct ConvertDecision {
        public var convertible: Bool
        public var hint: String
        public var textBlocks: [StrokeRecognition]
        public var skipped: [StrokeRecognition]

        public init(convertible: Bool, hint: String = "",
                    textBlocks: [StrokeRecognition] = [], skipped: [StrokeRecognition] = []) {
            self.convertible = convertible
            self.hint = hint
            self.textBlocks = textBlocks
            self.skipped = skipped
        }
    }

    public static func isLowConfidence(_ confidence: Double) -> Bool {
        confidence < confidenceThreshold
    }

    public static func isConvertibleText(_ rec: StrokeRecognition) -> Bool {
        rec.scope == .text && !isLowConfidence(rec.confidence)
    }

    public static func shouldParticipate(_ rec: StrokeRecognition) -> Bool {
        isConvertibleText(rec)
    }

    public static func decideConvert(_ recognitions: [StrokeRecognition]) -> ConvertDecision {
        var convertible: [StrokeRecognition] = []
        var skipped: [StrokeRecognition] = []
        for rec in recognitions {
            if shouldParticipate(rec) { convertible.append(rec) } else { skipped.append(rec) }
        }
        if convertible.isEmpty {
            let hasText = recognitions.contains { $0.scope == .text }
            return hasText
                ? ConvertDecision(convertible: false, hint: lowConfidenceHint, skipped: recognitions)
                : ConvertDecision(convertible: false, skipped: recognitions)
        }
        return ConvertDecision(convertible: true, textBlocks: convertible, skipped: skipped)
    }
}
