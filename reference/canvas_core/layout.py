"""智能排版（R11，M3-1）：套索选区笔迹的整行/整段重排。

对应设计 3.4「R11 智能排版」：
- 触发：套索选中文段 → 工具栏「排版」；绝不自动触发
- 范围：仅作用于选区内的笔迹，选区外分毫不动
- 行为：按书写基线对齐行距、收紧行内字距、规整段落缩进
- 预览：先半透明预览，确认才落笔
- 可逆：返回「原坐标 → 新坐标」映射，供撤销栈还原

本模块是纯计算层：输入选区笔迹列表，输出重排后的坐标（及逆映射）。
不改动笔迹本身，由调用方决定是否落笔、是否入撤销栈。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple

from .point import Point, clamp_coord
from .stroke import Stroke

# 排版参数（前端 7.x，与设计约束一致）
LINE_GAP_RATIO = 1.6          # 行距 = 行高 × 1.6（相对基线间距）
INDENT_FACTOR = 2.0           # 段首缩进 = 2 字符宽（按行高近似 2×行高）
MIN_LINE_HEIGHT = 24          # 最小行高（定点坐标单位，防零散点异常）


@dataclass
class LineBox:
    """聚类出的一行：基线 y、行内点、该行的 x 范围与行高。"""
    y: float                          # 书写基线（行内点 y 均值）
    points: List[Point] = field(default_factory=list)
    x_min: float = 0.0
    x_max: float = 0.0
    y_min: float = 0.0
    y_max: float = 0.0

    @property
    def height(self) -> float:
        """行高 = 行内点的 y 跨度（字高），下限 MIN_LINE_HEIGHT。"""
        span = self.y_max - self.y_min
        return max(float(MIN_LINE_HEIGHT), span)


def _stroke_points(strokes: List[Stroke]) -> List[Point]:
    """展平选区笔迹的所有点（保持顺序）。"""
    pts: List[Point] = []
    for s in strokes:
        pts.extend(s.points)
    return pts


def _cluster_lines(points: List[Point], band: float) -> List[LineBox]:
    """按书写基线（y）聚类成行。

    band 为相邻点的 y 容差（行聚类带宽）。按 y 排序后，
    相邻点 y 差超过 band 即断行为新行。
    """
    if not points:
        return []
    # 按 y 排序（稳定），再按 x 排序，保证行内从左到右
    ordered = sorted(points, key=lambda p: (p.y, p.x))
    lines: List[LineBox] = []
    for p in ordered:
        placed = False
        for line in lines:
            if abs(p.y - line.y) <= band:
                line.points.append(p)
                line.y = (line.y * (len(line.points) - 1) + p.y) / len(line.points)
                placed = True
                break
        if not placed:
            lines.append(LineBox(y=float(p.y), points=[p]))
    # 每行计算 x 范围与行高（行内 y 跨度）
    for line in lines:
        xs = [p.x for p in line.points]
        ys = [p.y for p in line.points]
        line.x_min = min(xs)
        line.x_max = max(xs)
        line.y_min = min(ys)
        line.y_max = max(ys)
    # 按基线 y 排序
    lines.sort(key=lambda l: l.y)
    return lines


def _line_height(lines: List[LineBox]) -> float:
    """估算行高：取各行「字高」的中位数（无内容时用最小行高）。"""
    if not lines:
        return float(MIN_LINE_HEIGHT)
    heights = sorted(l.height for l in lines)
    return heights[len(heights) // 2]


@dataclass
class LayoutResult:
    """排版结果：每个笔迹 id → 新坐标列表（与原点一一对应）。

    mapping: {stroke_id: [新 Point, ...]}
    逆映射由调用方保存原始 strokes，撤销时直接还原原始坐标。
    """
    mapping: Dict[str, List[Point]] = field(default_factory=dict)
    lines: List[LineBox] = field(default_factory=list)
    line_height: float = float(MIN_LINE_HEIGHT)
    # 是否真的发生了位移（用于判断是否需要落笔/入栈）
    changed: bool = False


def layout_selection(strokes: List[Stroke],
                     band: float = 24.0,
                     indent_first: bool = True,
                     align: str = "left") -> LayoutResult:
    """对选区笔迹做智能排版，返回新坐标映射。

    args:
        strokes: 选区内的笔迹列表（仅这些参与排版）
        band: 行聚类 y 容差（定点坐标单位，默认 24）
        indent_first: 是否对首行做段首缩进
        align: 对齐方式，仅支持 "left"（左对齐，设计约束仅左对齐）
    """
    result = LayoutResult()
    if not strokes:
        return result

    points = _stroke_points(strokes)
    lines = _cluster_lines(points, band)
    if not lines:
        return result

    line_height = _line_height(lines)
    result.line_height = line_height
    result.lines = lines

    # 选区左边界 = 所有行的最小 x（对齐锚点）
    left_anchor = min(l.x_min for l in lines)
    # 目标行距 = 行高 × LINE_GAP_RATIO
    target_gap = line_height * LINE_GAP_RATIO

    # 第一行基线作为起点，后续行按目标行距排布
    first_y = lines[0].y

    # 构建「原 y → 新 y」的逐行平移量
    y_shift: Dict[int, float] = {}
    for i, line in enumerate(lines):
        target_y = first_y + i * target_gap
        # 行内点相对该行基线的偏移 = 原 y - line.y，重排后 = target_y + 偏移
        # 但为了「收紧行内」，这里直接让整行 y 对齐到 target_y（忽略行内微小抖动）
        y_shift[i] = target_y - line.y

    # 逐点计算新坐标
    # 先建立 点 -> (line_index) 的归属
    point_to_line: Dict[int, int] = {}
    # 用 id(p) 作为 key 不稳，改用 (x,y) 匹配太脆。改为按顺序重跑聚类，记录每个点所属行
    # 简化：重新用「最近基线」归属每个点
    def assign_line(p: Point) -> int:
        best = 0
        best_d = abs(p.y - lines[0].y)
        for i, line in enumerate(lines):
            d = abs(p.y - line.y)
            if d < best_d:
                best_d = d
                best = i
        return best

    for s in strokes:
        new_pts: List[Point] = []
        for p in s.points:
            li = assign_line(p)
            line = lines[li]
            # x：左对齐到 left_anchor（保留行内字距的相对分布）
            new_x = p.x - line.x_min + left_anchor
            # y：整行对齐到目标基线
            new_y = p.y + y_shift[li]
            # 段首缩进（仅首行，且 indent_first）
            if indent_first and li == 0:
                new_x += line_height * INDENT_FACTOR
            nx = clamp_coord(round(new_x))
            ny = clamp_coord(round(new_y))
            new_pts.append(Point(nx, ny, p.pressure, p.dt_ms))
            if nx != p.x or ny != p.y:
                result.changed = True
        result.mapping[s.id] = new_pts

    return result


def layout_undo_target(strokes: List[Stroke]) -> Dict[str, List[Point]]:
    """还原映射：把笔迹坐标还原为原始坐标（撤销栈用）。

    调用方传入「排版前的原始 strokes」，返回 {id: 原始 points}。
    与 layout_selection 配合：排版落笔前保存此映射，撤销时直接写回。
    """
    return {s.id: list(s.points) for s in strokes}
