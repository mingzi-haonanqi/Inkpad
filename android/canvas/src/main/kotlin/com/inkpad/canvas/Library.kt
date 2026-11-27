package com.inkpad.canvas

/**
 * 库与笔记本管理（前端 7.x，三级结构）。
 *
 * 「库 → 笔记本 → 分区 → 页面」三级结构骨架（层级上限三级）。
 * 库为覆盖抽屉形态（60% 高），不设常驻侧栏，书写面积优先。
 *
 * 本模块定义库结构的纯计算逻辑：排序重算、软删除窗口、缩略图防抖、拖动排序阈值，
 * 供三端与契约层参照；不含 UI 绘制与数据库。
 */
object Library {
    /** 库抽屉高度比例（覆盖抽屉 60% 高）。 */
    const val LIBRARY_DRAWER_RATIO = 0.6

    /** 缩略图条高度（pt，前端 7.4）。 */
    const val THUMBNAIL_HEIGHT_PT = 88.0

    /** 缩略图生成防抖（页面内容变更后 2s）。 */
    const val THUMBNAIL_DEBOUNCE_MS = 2000.0

    /** 拖动排序长按阈值（300ms，伴随轻震）。 */
    const val DRAG_LONG_PRESS_MS = 300.0

    /** 软删除物理清理窗口（30 天）。 */
    const val SOFT_DELETE_DAYS = 30

    /** 拖动排序后重算 sortIndex：按完整顺序 0,1,2,... 递增。 */
    fun reorderSortIndex(orderedIds: List<String>): List<Int> =
        orderedIds.indices.toList()

    /** 空标题回落「未命名笔记本」。 */
    fun fallbackTitle(title: String): String = title.ifBlank { "未命名笔记本" }

    /** 软删除是否仍在可恢复窗口内（30 天）。 */
    fun withinSoftDelete(daysSinceDelete: Double, windowDays: Int = SOFT_DELETE_DAYS): Boolean =
        daysSinceDelete >= 0.0 && daysSinceDelete <= windowDays

    /** 缩略图生成时机：内容变更后 2s 防抖到期才生成。 */
    fun shouldGenerateThumbnail(dirtyElapsedMs: Double, debounceMs: Double = THUMBNAIL_DEBOUNCE_MS): Boolean =
        dirtyElapsedMs >= debounceMs

    /** 拖动排序触发：长按 300ms 进入拖动态。 */
    fun isDragSort(longPressMs: Double, thresholdMs: Double = DRAG_LONG_PRESS_MS): Boolean =
        longPressMs >= thresholdMs
}
