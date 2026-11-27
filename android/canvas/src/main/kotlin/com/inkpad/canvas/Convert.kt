package com.inkpad.canvas

/**
 * 手写转字体（R12，M3-2）：识别 + 重排，低置信度不转。
 *
 * 纯计算层：置信度门槛（0.55）、作用域判定（公式/图形/涂改不参与）、
 * 转换决策。实际识别由端侧模型完成，本模块提供与模型无关的判定逻辑。
 */
object Convert {
    /** 置信度门槛：< 0.55 判定潦草，不转换。 */
    const val CONFIDENCE_THRESHOLD = 0.55

    /** 低置信提示文案。 */
    const val LOW_CONFIDENCE_HINT = "识别不清，无法转换"

    enum class Scope { TEXT, FORMULA, SHAPE, SCRIBBLE }

    data class StrokeRecognition(
        val strokeId: String,
        val text: String = "",
        val confidence: Double = 0.0,
        val scope: Scope = Scope.TEXT,
    )

    data class ConvertDecision(
        val convertible: Boolean,
        val hint: String = "",
        val textBlocks: List<StrokeRecognition> = emptyList(),
        val skipped: List<StrokeRecognition> = emptyList(),
    )

    /** 潦草字判定：置信度 < 0.55。 */
    fun isLowConfidence(confidence: Double): Boolean = confidence < CONFIDENCE_THRESHOLD

    /** 单条笔迹是否可转换：是文本且置信度达标。 */
    fun isConvertibleText(rec: StrokeRecognition): Boolean =
        rec.scope == Scope.TEXT && !isLowConfidence(rec.confidence)

    /** 笔迹是否参与转换（公式/图形/涂改不参与）。 */
    fun shouldParticipate(rec: StrokeRecognition): Boolean = isConvertibleText(rec)

    /** 对一组识别结果做转换决策。 */
    fun decideConvert(recognitions: List<StrokeRecognition>): ConvertDecision {
        val convertible = mutableListOf<StrokeRecognition>()
        val skipped = mutableListOf<StrokeRecognition>()
        for (rec in recognitions) {
            if (shouldParticipate(rec)) convertible.add(rec) else skipped.add(rec)
        }
        if (convertible.isEmpty()) {
            val hasText = recognitions.any { it.scope == Scope.TEXT }
            return if (hasText) {
                ConvertDecision(false, LOW_CONFIDENCE_HINT, emptyList(), recognitions)
            } else {
                ConvertDecision(false, "", emptyList(), recognitions)
            }
        }
        return ConvertDecision(true, "", convertible, skipped)
    }
}
