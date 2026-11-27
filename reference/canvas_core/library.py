"""库与笔记本管理（前端 7.x，R 三级结构）。

「库 → 笔记本 → 分区 → 页面」三级结构骨架（层级上限三级）。
库为覆盖抽屉形态（60% 高），不设常驻侧栏，书写面积优先。

契约 NotebookDTO：id / title / coverColor / pageCount / sortIndex / updatedAt / coverPageId。
契约 NotebookRepository（4.1）：observeNotebooks / listNotebooks / createNotebook /
renameNotebook / reorderNotebooks / deleteNotebook / restoreNotebook。

本模块定义库结构的纯计算逻辑：排序重算、软删除窗口、缩略图防抖、拖动排序阈值，
供三端与契约层参照；不含 UI 绘制与数据库。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import List, Optional


# 库抽屉高度比例（覆盖抽屉 60% 高，前端 7.x）
LIBRARY_DRAWER_RATIO = 0.6

# 缩略图条高度（pt，前端 7.4）
THUMBNAIL_HEIGHT_PT = 88.0

# 缩略图生成防抖（页面内容变更后 2s，前端 7.4）
THUMBNAIL_DEBOUNCE_MS = 2000.0

# 拖动排序长按阈值（300ms，伴随轻震，前端 7.4）
DRAG_LONG_PRESS_MS = 300.0

# 软删除物理清理窗口（30 天）
SOFT_DELETE_DAYS = 30


@dataclass
class NotebookDTO:
    """笔记本（契约 3.1 NotebookDTO）。"""
    id: str
    title: str
    cover_color: Optional[str] = None   # #RRGGBB
    page_count: int = 0
    sort_index: int = 0
    updated_at: int = 0                  # epoch 毫秒 UTC
    cover_page_id: Optional[str] = None


@dataclass
class SectionDTO:
    """分区（小屏默认折叠）。三级结构的中间层。"""
    id: str
    notebook_id: str
    title: str
    sort_index: int = 0


def reorder_sort_index(ordered_ids: List[str]) -> List[int]:
    """拖动排序后重算 sortIndex：按完整顺序 0,1,2,... 递增。

    契约 4.1 reorderNotebooks 只传完整顺序，后端重算 sortIndex。
    前端提供等价的重算逻辑，供纯内存/乐观更新使用。
    """
    return list(range(len(ordered_ids)))


def fallback_title(title: str) -> str:
    """空标题回落「未命名笔记本」（契约 4.1 renameNotebook）。"""
    t = (title or "").strip()
    return t if t else "未命名笔记本"


def within_soft_delete(days_since_delete: float,
                       window_days: int = SOFT_DELETE_DAYS) -> bool:
    """软删除是否仍在可恢复窗口内（30 天）。"""
    return 0.0 <= days_since_delete <= window_days


def should_generate_thumbnail(dirty_elapsed_ms: float,
                              debounce_ms: float = THUMBNAIL_DEBOUNCE_MS) -> bool:
    """缩略图生成时机：内容变更后 2s 防抖到期才生成。"""
    return dirty_elapsed_ms >= debounce_ms


def is_drag_sort(long_press_ms: float,
                 threshold_ms: float = DRAG_LONG_PRESS_MS) -> bool:
    """拖动排序触发：长按 300ms 进入拖动态。"""
    return long_press_ms >= threshold_ms


class Library:
    """库结构：笔记本列表 + 分区 + 排序。

    维护笔记本 sortIndex 顺序，支持增删改查、重排、软删除。
    层级上限三级：库 → 笔记本 → 分区 → 页面（页面归属分区，本模块只管前三级）。
    """

    def __init__(self) -> None:
        self._notebooks: List[NotebookDTO] = []
        self._sections: List[SectionDTO] = []

    def list_notebooks(self) -> List[NotebookDTO]:
        """按 sortIndex 升序返回笔记本。"""
        return sorted(self._notebooks, key=lambda n: n.sort_index)

    def create_notebook(self, title: str) -> NotebookDTO:
        """新建笔记本，默认排序在末尾。"""
        idx = len(self._notebooks)
        nb = NotebookDTO(id=f"nb-{idx + 1}", title=fallback_title(title),
                         sort_index=idx, updated_at=0)
        self._notebooks.append(nb)
        return nb

    def rename_notebook(self, nb_id: str, title: str) -> NotebookDTO:
        """重命名（空标题回落未命名）。"""
        for nb in self._notebooks:
            if nb.id == nb_id:
                nb.title = fallback_title(title)
                return nb
        raise KeyError(nb_id)

    def reorder_notebooks(self, ordered_ids: List[str]) -> None:
        """重排：按完整顺序重算 sortIndex。"""
        order = {nb_id: i for i, nb_id in enumerate(ordered_ids)}
        for nb in self._notebooks:
            if nb.id in order:
                nb.sort_index = order[nb.id]

    def delete_notebook(self, nb_id: str) -> None:
        """软删除（30 天窗口由业务层物理清理）。"""
        self._notebooks = [nb for nb in self._notebooks if nb.id != nb_id]

    def restore_notebook(self, nb: NotebookDTO) -> None:
        """恢复软删除（业务层保留 deleted 数据，前端只重建对象）。"""
        if all(n.id != nb.id for n in self._notebooks):
            self._notebooks.append(nb)

    def list_sections(self, notebook_id: str) -> List[SectionDTO]:
        """按 sortIndex 返回某笔记本的分区。"""
        return sorted((s for s in self._sections if s.notebook_id == notebook_id),
                      key=lambda s: s.sort_index)
