"""撤销/重做：UndoRedoCluster 前端内存栈 + 手势判定（M1-5）。

记录粒度（issue M1-5）：一次用户意图 —— 一笔（add）、一次擦除（erase）、
一次变换（transform）、一次删页（pageOp）。

深度：每页最近 200 条 op_log，超出丢弃最旧。

说明：本模块为「前端内存栈」的纯计算部分，与业务层持久化栈（op_log 表、
protobuf 差量）解耦。前端只依赖 HistoryRepository 契约（canUndo/undo/redo），
不感知 SQL/protobuf（D4）。本模块提供与契约一致的栈语义，供前端在无
持久化环境下独立开发与单元测试。

手势（前端 5.4）：双指轻点撤销（间隔 <250ms），三指轻点重做。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import Dict, List, Optional


class OpKind(Enum):
    """操作类型（契约 HistoryEntryDTO.kind）。"""
    ADD = "add"            # 一笔
    ERASE = "erase"        # 一次擦除
    TRANSFORM = "transform"  # 一次变换
    PAGE_OP = "pageOp"     # 一次删页/页级操作


# 每页 op_log 上限（issue M1-5：最近 200 条，超出丢弃最旧）
MAX_OPS_PER_PAGE = 200


@dataclass
class OpRecord:
    """一条撤销/重做记录（一次用户意图）。

    kind     : 操作类型
    label    : 可读标签（如「书写」「擦除」）
    before   : 撤销时需恢复的受影响笔迹 id（差量的前端表达，仅存 id 列表）
    after    : 重做时需恢复的受影响笔迹 id
    seq      : 全局单调递增序号（用于排序与去重）
    """
    kind: OpKind
    label: str
    before: List[str] = field(default_factory=list)
    after: List[str] = field(default_factory=list)
    seq: int = 0


@dataclass
class UndoRedoCluster:
    """前端撤销/重做内存栈。

    语义：
      - undo_stack / redo_stack 按时间顺序（栈顶最新）
      - 新操作 push 到 undo 栈并清空 redo 栈
      - undo：弹出 undo 栈顶，压入 redo 栈顶
      - redo：弹出 redo 栈顶，压入 undo 栈顶
      - 每页上限 MAX_OPS_PER_PAGE，超出丢弃最旧（栈底）
    """
    undo_stack: List[OpRecord] = field(default_factory=list)
    redo_stack: List[OpRecord] = field(default_factory=list)
    _seq: int = 0

    def record(self, kind: OpKind, label: str,
               before: Optional[List[str]] = None,
               after: Optional[List[str]] = None) -> OpRecord:
        """记录一次用户意图，清空 redo 栈，超限丢弃最旧。"""
        self._seq += 1
        op = OpRecord(kind=kind, label=label,
                      before=list(before or []),
                      after=list(after or []),
                      seq=self._seq)
        self.undo_stack.append(op)
        self.redo_stack.clear()
        # 超限丢弃最旧（栈底）
        if len(self.undo_stack) > MAX_OPS_PER_PAGE:
            self.undo_stack = self.undo_stack[-MAX_OPS_PER_PAGE:]
        return op

    @property
    def can_undo(self) -> bool:
        return len(self.undo_stack) > 0

    @property
    def can_redo(self) -> bool:
        return len(self.redo_stack) > 0

    def undo(self) -> Optional[OpRecord]:
        """撤销一步：弹出 undo 栈顶，压入 redo 栈。"""
        if not self.undo_stack:
            return None
        op = self.undo_stack.pop()
        self.redo_stack.append(op)
        return op

    def redo(self) -> Optional[OpRecord]:
        """重做一步：弹出 redo 栈顶，压入 undo 栈。"""
        if not self.redo_stack:
            return None
        op = self.redo_stack.pop()
        self.undo_stack.append(op)
        return op

    @property
    def depth(self) -> int:
        """undo 栈深度（可撤销步数）。"""
        return len(self.undo_stack)


@dataclass
class PageUndoManager:
    """按页管理的撤销/重做栈集合（前端多页）。

    每页一个 UndoRedoCluster，页 id 为键。
    """
    clusters: Dict[str, UndoRedoCluster] = field(default_factory=dict)

    def _cluster(self, page_id: str) -> UndoRedoCluster:
        if page_id not in self.clusters:
            self.clusters[page_id] = UndoRedoCluster()
        return self.clusters[page_id]

    def record(self, page_id: str, kind: OpKind, label: str,
               before: Optional[List[str]] = None,
               after: Optional[List[str]] = None) -> OpRecord:
        return self._cluster(page_id).record(kind, label, before, after)

    def can_undo(self, page_id: str) -> bool:
        return self._cluster(page_id).can_undo

    def can_redo(self, page_id: str) -> bool:
        return self._cluster(page_id).can_redo

    def undo(self, page_id: str) -> Optional[OpRecord]:
        return self._cluster(page_id).undo()

    def redo(self, page_id: str) -> Optional[OpRecord]:
        return self._cluster(page_id).redo()


# MARK: - 手势判定（双指轻点撤销 / 三指轻点重做）

# 轻点间隔（前端 5.4）：双指轻点撤销 / 三指轻点重做
TAP_INTERVAL_MS = 250.0
# 轻点位移阈值（前端 5.4）
TAP_DISTANCE_PT = 10.0


def is_undo_tap(finger_count: int, interval_ms: float,
                distance_pt: float) -> bool:
    """双指轻点撤销：双指、间隔 < 250ms、位移 < 10pt。"""
    return (finger_count == 2 and interval_ms < TAP_INTERVAL_MS
            and distance_pt < TAP_DISTANCE_PT)


def is_redo_tap(finger_count: int, interval_ms: float,
                distance_pt: float) -> bool:
    """三指轻点重做：三指、间隔 < 250ms、位移 < 10pt。"""
    return (finger_count == 3 and interval_ms < TAP_INTERVAL_MS
            and distance_pt < TAP_DISTANCE_PT)
