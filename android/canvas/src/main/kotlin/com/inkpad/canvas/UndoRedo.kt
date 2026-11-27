// 砚 Inkpad · UndoRedo（Kotlin）
// 撤销/重做：UndoRedoCluster 前端内存栈 + 手势判定（M1-5）。
//
// 记录粒度（issue M1-5）：一次用户意图 —— 一笔（add）、一次擦除（erase）、
// 一次变换（transform）、一次删页（pageOp）。
// 深度：每页最近 200 条 op_log，超出丢弃最旧。
//
// 前端只依赖 HistoryRepository 契约（canUndo/undo/redo），不感知 SQL/protobuf
// （D4）。本模块提供与契约一致的栈语义，供前端独立开发与单元测试。
//
// 参数与 Python 参考实现（reference/canvas_core/undo.py）及测试向量
// （contract-cases/canvas_core_cases.json）保持一致。

package com.inkpad.canvas

// MARK: - 操作类型（契约 HistoryEntryDTO.kind）

enum class OpKind { ADD, ERASE, TRANSFORM, PAGE_OP }

// MARK: - 撤销/重做记录

/** 一条撤销/重做记录（一次用户意图）。 */
data class OpRecord(
    val kind: OpKind,
    val label: String,
    val before: List<String> = emptyList(),   // 撤销时恢复的受影响笔迹 id
    val after: List<String> = emptyList(),    // 重做时恢复的受影响笔迹 id
    val seq: Int = 0,                          // 全局单调递增序号
)

// MARK: - 前端内存栈

/** 前端撤销/重做内存栈。 */
class UndoRedoCluster {
    /** 每页 op_log 上限（issue M1-5：最近 200 条）。 */
    companion object {
        const val MAX_OPS_PER_PAGE = 200
    }

    private val undoStack = ArrayDeque<OpRecord>()
    private val redoStack = ArrayDeque<OpRecord>()
    private var seq = 0

    /** 记录一次用户意图，清空 redo 栈，超限丢弃最旧。 */
    fun record(kind: OpKind, label: String,
               before: List<String> = emptyList(),
               after: List<String> = emptyList()): OpRecord {
        seq += 1
        val op = OpRecord(kind, label, before.toList(), after.toList(), seq)
        undoStack.addLast(op)
        redoStack.clear()
        while (undoStack.size > MAX_OPS_PER_PAGE) {
            undoStack.removeFirst()
        }
        return op
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** 撤销一步：弹出 undo 栈顶，压入 redo 栈。 */
    fun undo(): OpRecord? {
        if (undoStack.isEmpty()) return null
        val op = undoStack.removeLast()
        redoStack.addLast(op)
        return op
    }

    /** 重做一步：弹出 redo 栈顶，压入 undo 栈。 */
    fun redo(): OpRecord? {
        if (redoStack.isEmpty()) return null
        val op = redoStack.removeLast()
        undoStack.addLast(op)
        return op
    }

    /** undo 栈深度（可撤销步数）。 */
    val depth: Int get() = undoStack.size
}

// MARK: - 按页管理

/** 按页管理的撤销/重做栈集合。 */
class PageUndoManager {
    private val clusters = HashMap<String, UndoRedoCluster>()

    private fun cluster(pageId: String): UndoRedoCluster =
        clusters.getOrPut(pageId) { UndoRedoCluster() }

    fun record(pageId: String, kind: OpKind, label: String,
               before: List<String> = emptyList(),
               after: List<String> = emptyList()): OpRecord =
        cluster(pageId).record(kind, label, before, after)

    fun canUndo(pageId: String): Boolean = cluster(pageId).canUndo
    fun canRedo(pageId: String): Boolean = cluster(pageId).canRedo
    fun undo(pageId: String): OpRecord? = cluster(pageId).undo()
    fun redo(pageId: String): OpRecord? = cluster(pageId).redo()
}

// MARK: - 手势判定（双指轻点撤销 / 三指轻点重做）

/** 轻点间隔（前端 5.4）：双指轻点撤销 / 三指轻点重做。 */
const val TAP_INTERVAL_MS = 250.0

/** 轻点位移阈值（前端 5.4）。 */
const val TAP_DISTANCE_PT = 10.0

/** 双指轻点撤销：双指、间隔 < 250ms、位移 < 10pt。 */
fun isUndoTap(fingerCount: Int, intervalMs: Double, distancePt: Double): Boolean =
    fingerCount == 2 && intervalMs < TAP_INTERVAL_MS && distancePt < TAP_DISTANCE_PT

/** 三指轻点重做：三指、间隔 < 250ms、位移 < 10pt。 */
fun isRedoTap(fingerCount: Int, intervalMs: Double, distancePt: Double): Boolean =
    fingerCount == 3 && intervalMs < TAP_INTERVAL_MS && distancePt < TAP_DISTANCE_PT
