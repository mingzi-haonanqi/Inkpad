// 砚 Inkpad · UndoRedo（Swift）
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

import Foundation

// MARK: - 操作类型（契约 HistoryEntryDTO.kind）

public enum OpKind: String {
    case add
    case erase
    case transform
    case pageOp
}

// MARK: - 撤销/重做记录

/// 一条撤销/重做记录（一次用户意图）。
public struct OpRecord: Equatable {
    public let kind: OpKind
    public let label: String
    public let before: [String]   // 撤销时恢复的受影响笔迹 id
    public let after: [String]    // 重做时恢复的受影响笔迹 id
    public let seq: Int

    public init(kind: OpKind, label: String, before: [String] = [], after: [String] = [], seq: Int = 0) {
        self.kind = kind
        self.label = label
        self.before = before
        self.after = after
        self.seq = seq
    }
}

// MARK: - 前端内存栈

/// 前端撤销/重做内存栈。
public final class UndoRedoCluster {
    /// 每页 op_log 上限（issue M1-5：最近 200 条）。
    public static let maxOpsPerPage = 200

    private var undoStack: [OpRecord] = []
    private var redoStack: [OpRecord] = []
    private var seq = 0

    public init() {}

    /// 记录一次用户意图，清空 redo 栈，超限丢弃最旧。
    @discardableResult
    public func record(kind: OpKind, label: String,
                       before: [String] = [], after: [String] = []) -> OpRecord {
        seq += 1
        let op = OpRecord(kind: kind, label: label, before: before, after: after, seq: seq)
        undoStack.append(op)
        redoStack.removeAll()
        if undoStack.count > UndoRedoCluster.maxOpsPerPage {
            undoStack.removeFirst(undoStack.count - UndoRedoCluster.maxOpsPerPage)
        }
        return op
    }

    public var canUndo: Bool { !undoStack.isEmpty }
    public var canRedo: Bool { !redoStack.isEmpty }

    /// 撤销一步：弹出 undo 栈顶，压入 redo 栈。
    @discardableResult
    public func undo() -> OpRecord? {
        guard let op = undoStack.popLast() else { return nil }
        redoStack.append(op)
        return op
    }

    /// 重做一步：弹出 redo 栈顶，压入 undo 栈。
    @discardableResult
    public func redo() -> OpRecord? {
        guard let op = redoStack.popLast() else { return nil }
        undoStack.append(op)
        return op
    }

    /// undo 栈深度（可撤销步数）。
    public var depth: Int { undoStack.count }
}

// MARK: - 按页管理

/// 按页管理的撤销/重做栈集合。
public final class PageUndoManager {
    private var clusters: [String: UndoRedoCluster] = [:]

    public init() {}

    private func cluster(_ pageId: String) -> UndoRedoCluster {
        if let c = clusters[pageId] { return c }
        let c = UndoRedoCluster()
        clusters[pageId] = c
        return c
    }

    @discardableResult
    public func record(pageId: String, kind: OpKind, label: String,
                       before: [String] = [], after: [String] = []) -> OpRecord {
        return cluster(pageId).record(kind: kind, label: label, before: before, after: after)
    }

    public func canUndo(pageId: String) -> Bool { cluster(pageId).canUndo }
    public func canRedo(pageId: String) -> Bool { cluster(pageId).canRedo }
    public func undo(pageId: String) -> OpRecord? { cluster(pageId).undo() }
    public func redo(pageId: String) -> OpRecord? { cluster(pageId).redo() }
}

// MARK: - 手势判定（双指轻点撤销 / 三指轻点重做）

/// 轻点间隔（前端 5.4）：双指轻点撤销 / 三指轻点重做。
public let tapIntervalMs = 250.0

/// 轻点位移阈值（前端 5.4）。
public let tapDistancePt = 10.0

/// 双指轻点撤销：双指、间隔 < 250ms、位移 < 10pt。
public func isUndoTap(fingerCount: Int, intervalMs: Double, distancePt: Double) -> Bool {
    return fingerCount == 2 && intervalMs < tapIntervalMs && distancePt < tapDistancePt
}

/// 三指轻点重做：三指、间隔 < 250ms、位移 < 10pt。
public func isRedoTap(fingerCount: Int, intervalMs: Double, distancePt: Double) -> Bool {
    return fingerCount == 3 && intervalMs < tapIntervalMs && distancePt < tapDistancePt
}
