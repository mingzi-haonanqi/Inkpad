"""橡皮擦：命中索引与三级擦除（前端 6.5、7.3）。

命中判定（前端 6.5）：
  - 页内网格索引，单元 256pt，单页约 2000 笔无需 R 树
  - 点选：距离 < max(笔宽, 8pt)
  - 橡皮擦：距离 < max(橡皮半径, 笔画笔宽)

三级擦除（issue M1-3）：
  - 一级：擦除单笔（点选）
  - 二级：擦除整字/整段（选区擦除，SelectionActions 的 ClearButton）
  - 三级：擦除全部（清页）

橡皮大小档位（前端 7.3）：4 / 8 / 12 / 24 / 48 / 64（基准半径 pt，
随 eraserRadiusScale 缩放），默认 12。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple

from .point import Point
from .stroke import Stroke

# 命中索引网格单元（前端 6.5）：256pt
GRID_CELL_PT = 256

# 点选命中基准距离（前端 6.5）：8pt
TAP_HIT_PT = 8.0

# 橡皮大小档位（前端 7.3）：基准半径 pt
ERASER_RADII_PT = (4, 8, 12, 24, 48, 64)

# 默认橡皮半径档位索引（12pt 在档位表中的位置）
DEFAULT_RADIUS_INDEX = 2

# 橡皮半径连续调节范围（前端 7.3）：4–64pt
ERASER_RADIUS_MIN_PT = 4.0
ERASER_RADIUS_MAX_PT = 64.0


def eraser_radius_pt(level: int, scale: float = 1.0) -> float:
    """按档位索引取基准半径并乘缩放系数（前端 7.3）。

    level 为档位索引 0–5，超出钳制；scale 为 eraserRadiusScale（设备系数）。
    返回实际橡皮半径（pt）。
    """
    idx = max(0, min(len(ERASER_RADII_PT) - 1, level))
    return ERASER_RADII_PT[idx] * scale


def clamp_radius_pt(radius_pt: float) -> float:
    """细调滑杆连续值钳制到 4–64pt（前端 7.3）。"""
    return max(ERASER_RADIUS_MIN_PT, min(ERASER_RADIUS_MAX_PT, radius_pt))


# MARK: - 命中索引（网格）


@dataclass
class StrokeIndex:
    """页内网格命中索引（前端 6.5）。

    按笔画包围盒把笔画登记进 256pt 网格单元，命中时只检索相邻单元，
    避免单页 2000 笔全量遍历。
    """
    cells: Dict[Tuple[int, int], List[Stroke]] = field(default_factory=dict)

    def _cell(self, x: int, y: int) -> Tuple[int, int]:
        """页面坐标 → 网格单元坐标（向下取整）。"""
        return (x // GRID_CELL_PT, y // GRID_CELL_PT)

    def add(self, stroke: Stroke) -> None:
        """按笔画包围盒登记到覆盖的所有网格单元。"""
        x0, y0, w, h = stroke.bbox
        if w == 0 and h == 0:
            # 退化（单点）笔画：只登记所在单元
            cx, cy = self._cell(x0, y0)
            self.cells.setdefault((cx, cy), []).append(stroke)
            return
        x1 = x0 + w
        y1 = y0 + h
        cx0, cy0 = self._cell(x0, y0)
        cx1, cy1 = self._cell(x1, y1)
        for cx in range(cx0, cx1 + 1):
            for cy in range(cy0, cy1 + 1):
                self.cells.setdefault((cx, cy), []).append(stroke)

    def build(self, strokes: List[Stroke]) -> None:
        """批量构建索引。"""
        self.cells.clear()
        for s in strokes:
            self.add(s)

    def candidates(self, x: int, y: int, radius_pt: float = 0.0) -> List[Stroke]:
        """返回命中点 (x, y) 邻近网格单元内的候选笔画。

        radius_pt 为命中半径，用于决定需要检索的相邻单元范围（含半径
        覆盖到的网格单元）。返回去重后的候选列表。
        """
        r = max(0.0, radius_pt)
        span = int(r // GRID_CELL_PT) + 1  # 半径覆盖的额外单元层数
        cx, cy = self._cell(x, y)
        seen = set()
        result: List[Stroke] = []
        for dx in range(-span, span + 1):
            for dy in range(-span, span + 1):
                bucket = self.cells.get((cx + dx, cy + dy))
                if not bucket:
                    continue
                for s in bucket:
                    if id(s) not in seen:
                        seen.add(id(s))
                        result.append(s)
        return result


# MARK: - 命中判定


def _distance_to_stroke(x: int, y: int, stroke: Stroke) -> float:
    """点到笔画的最短距离（页面坐标，定点）。

    笔画按点序列（PointBuffer）逐段计算点到线段的距离，取最小值。
    空笔画返回极大值。
    """
    pts = stroke.points
    if not pts:
        return float("inf")
    best = float("inf")
    for i in range(len(pts) - 1):
        a = pts[i]
        b = pts[i + 1]
        d = _point_segment_distance(x, y, a.x, a.y, b.x, b.y)
        if d < best:
            best = d
    if len(pts) == 1:
        p = pts[0]
        best = ((x - p.x) ** 2 + (y - p.y) ** 2) ** 0.5
    return best


def _point_segment_distance(px: int, py: int, ax: int, ay: int,
                            bx: int, by: int) -> float:
    """点到线段 AB 的最短距离。"""
    dx = bx - ax
    dy = by - ay
    if dx == 0 and dy == 0:
        return ((px - ax) ** 2 + (py - ay) ** 2) ** 0.5
    t = ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)
    t = max(0.0, min(1.0, t))
    cx = ax + t * dx
    cy = ay + t * dy
    return ((px - cx) ** 2 + (py - cy) ** 2) ** 0.5


def _stroke_width_pt(stroke: Stroke) -> float:
    """笔画笔宽（pt）。base_width_mm 换算为 pt（1mm ≈ 2.835pt）。"""
    # 契约 baseWidthMm 为毫米；1mm = 72/25.4 ≈ 2.8346pt
    return stroke.base_width_mm * (72.0 / 25.4)


def hit_single(x: int, y: int, strokes: List[Stroke],
               radius_pt: float) -> Optional[Stroke]:
    """一级擦除：点选命中单笔。

    命中判定距离 < max(橡皮半径, 笔画笔宽)。返回距离最近且满足条件的
    笔画；无命中返回 None。
    """
    index = StrokeIndex()
    index.build(strokes)
    best: Optional[Stroke] = None
    best_dist = float("inf")
    for s in index.candidates(x, y, radius_pt):
        d = _distance_to_stroke(x, y, s)
        threshold = max(radius_pt, _stroke_width_pt(s))
        if d < threshold and d < best_dist:
            best_dist = d
            best = s
    return best


def hit_region(region_bbox: Tuple[int, int, int, int],
               strokes: List[Stroke]) -> List[Stroke]:
    """二级擦除：选区擦除，返回与选区包围盒相交/包含的笔画。

    region_bbox 为 (x, y, w, h) 页面坐标。命中规则：笔画包围盒与选区
    包围盒相交（含完全包含）即命中（默认「穿过」模式，前端 6.5）。
    """
    rx, ry, rw, rh = region_bbox
    rx1 = rx + rw
    ry1 = ry + rh
    result: List[Stroke] = []
    for s in strokes:
        sx, sy, sw, sh = s.bbox
        sx1 = sx + sw
        sy1 = sy + sh
        if sx1 < rx or rx1 < sx or sy1 < ry or ry1 < sy:
            continue  # 不相交
        result.append(s)
    return result


def hit_all(strokes: List[Stroke]) -> List[Stroke]:
    """三级擦除：清页，返回全部笔画。"""
    return list(strokes)
