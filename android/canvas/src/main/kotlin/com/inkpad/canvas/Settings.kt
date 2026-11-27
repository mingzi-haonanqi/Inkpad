// 砚 Inkpad · 设置页与异常状态框架（M4-4 界面体验纯计算部分）。
//
// 状态字典（每个异常一种说法 + 下一步）：识别中/未识别/备份未完成/空间不足/内容将丢失。
// 规则：错误不进模态框；可逆优先，删除后 5 秒撤销条兜底。

package com.inkpad.canvas

object Settings {
    const val UNDO_BAR_DURATION_MS = 5000

    enum class StatusKind { RECOGNIZING, NOT_RECOGNIZED, BACKUP_STALE, QUOTA_EXCEEDED, UNSAVED }

    data class StatusMessage(
        val kind: StatusKind,
        val text: String,
        val presentation: String,   // progressDot / footnote / strip / modal
        val action: String,
        val modal: Boolean,
    )

    /** 状态字典：返回唯一文案与呈现形态。 */
    fun statusMessage(kind: StatusKind, pendingPages: Int = 0, daysAgo: Int = 0): StatusMessage =
        when (kind) {
            StatusKind.RECOGNIZING ->
                StatusMessage(kind, "", "progressDot", "", modal = false)
            StatusKind.NOT_RECOGNIZED ->
                StatusMessage(kind, "还有 $pendingPages 页在识别，稍后可见", "footnote", "", modal = false)
            StatusKind.BACKUP_STALE ->
                StatusMessage(kind, backupAgeText(daysAgo), "footnote", "", modal = false)
            StatusKind.QUOTA_EXCEEDED ->
                StatusMessage(kind, "空间不足，已暂停备份。去清理", "strip", "去清理", modal = false)
            StatusKind.UNSAVED ->
                StatusMessage(kind, "这页有未保存的修改，先保存再离开", "modal", "先保存再离开", modal = true)
        }

    /** 备份时间描述：「上次备份 X 天前」，当天为「上次备份今天」。 */
    fun backupAgeText(daysAgo: Int): String =
        if (daysAgo <= 0) "上次备份今天" else "上次备份 $daysAgo 天前"

    /** 全产品唯一模态是「内容将丢失」。 */
    fun isModal(kind: StatusKind): Boolean = kind == StatusKind.UNSAVED

    data class UndoBar(val remainingMs: Int, val active: Boolean = true) {
        fun tick(dtMs: Int): UndoBar {
            if (!active) return this
            val remaining = remainingMs - dtMs
            return if (remaining <= 0) UndoBar(0, active = false)
            else UndoBar(remaining, active = true)
        }
    }

    fun newUndoBar(): UndoBar = UndoBar(UNDO_BAR_DURATION_MS, active = true)

    fun undoBarActive(bar: UndoBar): Boolean = bar.active && bar.remainingMs > 0
}
