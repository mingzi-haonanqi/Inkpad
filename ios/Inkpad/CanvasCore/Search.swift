import Foundation

// 砚 Inkpad · 元数据检索（M2-3 数据层纯计算部分）。
//
// 双通道：元数据（权重 1.0）+ 识别文本（0.8，低置信 ×0.6）。
// 门槛：置信度 < 0.40 不返回。排序：星标 > 元数据 > 识别。

public enum SearchCore {
    public static let metadataWeight = 1.0
    public static let recognizedWeight = 0.8
    public static let lowConfidenceMultiplier = 0.6
    public static let minConfidence = 0.40
    public static let lowConfidence = 0.55
    public static let maxResults = 30

    public enum HitKind: String, Sendable {
        case metadata
        case recognized
    }

    public struct SearchHit: Sendable {
        public var pageId: String
        public var notebookId: String
        public var notebookTitle: String
        public var pageTitle: String
        public var kind: HitKind
        public var snippet: String?
        public var rect: (Int, Int, Int, Int)?
        public var score: Double
        public var thumbUrl: String?
        public var star: Bool
        public var confidence: Double
        public var updatedAt: Int64

        public init(pageId: String, notebookId: String, notebookTitle: String,
                    pageTitle: String, kind: HitKind, snippet: String? = nil,
                    rect: (Int, Int, Int, Int)? = nil, score: Double = 0.0,
                    thumbUrl: String? = nil, star: Bool = false,
                    confidence: Double = 1.0, updatedAt: Int64 = 0) {
            self.pageId = pageId
            self.notebookId = notebookId
            self.notebookTitle = notebookTitle
            self.pageTitle = pageTitle
            self.kind = kind
            self.snippet = snippet
            self.rect = rect
            self.score = score
            self.thumbUrl = thumbUrl
            self.star = star
            self.confidence = confidence
            self.updatedAt = updatedAt
        }
    }

    /// 识别命中评分：权重 0.8，低置信 ×0.6；bm25 越小越相关，取 -bm25。
    public static func recognizedScore(bm25: Double, confidence: Double) -> Double {
        var w = recognizedWeight
        if confidence < lowConfidence { w *= lowConfidenceMultiplier }
        return w * (-bm25) * confidence
    }

    public static func isLowConfidence(_ confidence: Double) -> Bool { confidence < lowConfidence }

    public static func belowThreshold(_ confidence: Double) -> Bool { confidence < minConfidence }

    /// 双通道合并：元数据优先，识别过滤门槛后按 pageId 去重。
    public static func mergeHits(metadata: [SearchHit], recognized: [SearchHit]) -> [SearchHit] {
        var result = metadata
        var seen = Set(result.map { $0.pageId })
        for h in recognized {
            if belowThreshold(h.confidence) { continue }
            if seen.contains(h.pageId) { continue }
            seen.insert(h.pageId)
            result.append(h)
        }
        return result
    }

    /// 排序：星标 > 元数据命中 > 识别命中（score 降序）。
    public static func sortHits(_ hits: [SearchHit]) -> [SearchHit] {
        hits.sorted { a, b in
            let aKind = a.kind == .metadata ? 1 : 0
            let bKind = b.kind == .metadata ? 1 : 0
            if aKind != bKind { return aKind > bKind }
            if a.star != b.star { return a.star }
            if a.score != b.score { return a.score > b.score }
            return a.updatedAt > b.updatedAt
        }
    }

    /// 游标翻页。
    public static func paginate(_ hits: [SearchHit], limit: Int = maxResults, cursor: Int = 0) -> [SearchHit] {
        guard cursor < hits.count else { return [] }
        let end = min(cursor + limit, hits.count)
        return Array(hits[cursor..<end])
    }
}
