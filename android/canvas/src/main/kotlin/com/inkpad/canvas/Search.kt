// 砚 Inkpad · 元数据检索（M2-3 数据层纯计算部分）。
//
// 双通道：元数据（权重 1.0）+ 识别文本（0.8，低置信 ×0.6）。
// 门槛：置信度 < 0.40 不返回。排序：星标 > 元数据 > 识别。

package com.inkpad.canvas

object SearchCore {
    const val METADATA_WEIGHT = 1.0
    const val RECOGNIZED_WEIGHT = 0.8
    const val LOW_CONFIDENCE_MULTIPLIER = 0.6
    const val MIN_CONFIDENCE = 0.40
    const val LOW_CONFIDENCE = 0.55
    const val MAX_RESULTS = 30

    enum class HitKind { METADATA, RECOGNIZED }

    data class SearchHit(
        val pageId: String,
        val notebookId: String,
        val notebookTitle: String,
        val pageTitle: String,
        val kind: HitKind,
        val snippet: String? = null,
        val rect: IntArray? = null,
        val score: Double = 0.0,
        val thumbUrl: String? = null,
        val star: Boolean = false,
        val confidence: Double = 1.0,
        val updatedAt: Long = 0,
    )

    /** 识别命中评分：权重 0.8，低置信 ×0.6；bm25 越小越相关，取 -bm25。 */
    fun recognizedScore(bm25: Double, confidence: Double): Double {
        var w = RECOGNIZED_WEIGHT
        if (confidence < LOW_CONFIDENCE) w *= LOW_CONFIDENCE_MULTIPLIER
        return w * (-bm25) * confidence
    }

    fun isLowConfidence(confidence: Double): Boolean = confidence < LOW_CONFIDENCE

    fun belowThreshold(confidence: Double): Boolean = confidence < MIN_CONFIDENCE

    /** 双通道合并：元数据优先，识别过滤门槛后按 pageId 去重。 */
    fun mergeHits(metadata: List<SearchHit>, recognized: List<SearchHit>): List<SearchHit> {
        val result = metadata.toMutableList()
        val seen = result.map { it.pageId }.toMutableSet()
        for (h in recognized) {
            if (belowThreshold(h.confidence)) continue
            if (h.pageId in seen) continue
            seen.add(h.pageId)
            result.add(h)
        }
        return result
    }

    /** 排序：星标 > 元数据命中 > 识别命中（score 降序）。 */
    fun sortHits(hits: List<SearchHit>): List<SearchHit> =
        hits.sortedWith(compareByDescending<SearchHit> { if (it.kind == HitKind.METADATA) 1 else 0 }
            .thenByDescending { it.star }
            .thenByDescending { it.score }
            .thenByDescending { it.updatedAt })

    /** 游标翻页。 */
    fun paginate(hits: List<SearchHit>, limit: Int = MAX_RESULTS, cursor: Int = 0): List<SearchHit> {
        if (cursor >= hits.size) return emptyList()
        val end = minOf(cursor + limit, hits.size)
        return hits.subList(cursor, end)
    }
}
