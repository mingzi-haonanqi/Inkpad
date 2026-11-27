"""手绘图形规整（R20，M3-4）：草图识别为规则几何图形。

对应设计 3.5「R20 手绘图形识别与规整图形」：
- 检测：手绘草图识别为几何图形（三角形、圆、矩形、抛物线、直线等）
- 生成：生成规整几何图形/曲线，默认隐藏
- 触发：双击草图 → 下方显示（与函数图共用两段式识别管线）
- 边界：低置信度不生成；生成物不改变手写，走撤销栈

本模块是纯计算层：
1. 手绘点集 → 几何特征提取（周长/面积/包围盒/长宽比）
2. 图形分类（圆/椭圆/矩形/直线/抛物线/三角形）
3. 规整参数计算（圆心/半径/顶点等）
4. 低置信度静默不生成

实际识别由端侧模型完成，本模块提供「手绘点 → 规整图形参数」的
纯几何算法，与模型无关，可三端一致验证。
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field
from enum import Enum
from typing import List, Optional, Tuple

from .point import Point

# 分类置信度阈值：低于此值静默不生成
SHAPE_CONFIDENCE_THRESHOLD = 0.55


class ShapeKind(Enum):
    CIRCLE = "circle"
    ELLIPSE = "ellipse"
    RECTANGLE = "rectangle"
    LINE = "line"
    PARABOLA = "parabola"
    TRIANGLE = "triangle"


@dataclass
class ShapeParams:
    """规整图形参数（契约 derived_graphic.kind=shape 的 spec）。

    各字段按 kind 不同：
    - circle: cx, cy, r
    - ellipse: cx, cy, rx, ry
    - rectangle: x, y, w, h（左上角）
    - line: x1, y1, x2, y2
    - parabola: vertex_x, vertex_y, a（y = a(x-vx)^2 + vy）
    - triangle: 三顶点 (v1x,v1y),(v2x,v2y),(v3x,v3y)
    """
    kind: ShapeKind
    confidence: float
    # 通用参数（数值）
    values: List[float] = field(default_factory=list)


@dataclass
class ShapeResult:
    """规整结果。"""
    ok: bool
    params: Optional[ShapeParams] = None


def _bbox(points: List[Point]) -> Tuple[float, float, float, float]:
    """返回 (min_x, min_y, max_x, max_y)。"""
    xs = [p.x for p in points]
    ys = [p.y for p in points]
    return min(xs), min(ys), max(xs), max(ys)


def _centroid(points: List[Point]) -> Tuple[float, float]:
    n = len(points)
    if n == 0:
        return (0.0, 0.0)
    cx = sum(p.x for p in points) / n
    cy = sum(p.y for p in points) / n
    return cx, cy


def _polyline_length(points: List[Point]) -> float:
    """折线总长。"""
    total = 0.0
    for i in range(1, len(points)):
        dx = points[i].x - points[i - 1].x
        dy = points[i].y - points[i - 1].y
        total += math.hypot(dx, dy)
    return total


def _polygon_area(points: List[Point]) -> float:
    """鞋带公式求多边形面积（绝对值）。"""
    n = len(points)
    if n < 3:
        return 0.0
    s = 0.0
    for i in range(n):
        j = (i + 1) % n
        s += points[i].x * points[j].y - points[j].x * points[i].y
    return abs(s) / 2.0


def _is_closed(points: List[Point], close_ratio: float = 0.2) -> bool:
    """判断折线是否闭合：首尾距离 < 包围盒对角线的 close_ratio。"""
    if len(points) < 3:
        return False
    min_x, min_y, max_x, max_y = _bbox(points)
    diag = math.hypot(max_x - min_x, max_y - min_y)
    if diag == 0:
        return False
    d = math.hypot(points[0].x - points[-1].x, points[0].y - points[-1].y)
    return d < diag * close_ratio


def classify_shape(points: List[Point]) -> ShapeResult:
    """把一条手绘笔迹的点集分类为规整图形。

    规则（几何特征）：
    - 点数 < 3 → 不可分类
    - 闭合 + 长宽比接近 1 → 圆/椭圆
    - 闭合 + 4 个角 → 矩形
    - 闭合 + 3 顶点 → 三角形
    - 开放 + 接近直线（面积小）→ 直线
    - 开放 + 单峰（抛物线特征）→ 抛物线

    返回 ok=False 表示低置信/无法分类（静默不生成）。
    """
    n = len(points)
    if n < 2:
        return ShapeResult(False)

    min_x, min_y, max_x, max_y = _bbox(points)
    w = max_x - min_x
    h = max_y - min_y
    if w == 0 and h == 0:
        return ShapeResult(False)
    diag = math.hypot(w, h)
    if diag == 0:
        return ShapeResult(False)

    length = _polyline_length(points)
    if length == 0:
        return ShapeResult(False)

    closed = _is_closed(points)
    cx, cy = _centroid(points)
    aspect = w / h if h != 0 else float("inf")

    if closed:
        area = _polygon_area(points)
        bbox_area = w * h
        # 圆度：面积 / 外接矩形面积，圆 ≈ π/4 ≈ 0.785
        roundness = area / bbox_area if bbox_area > 0 else 0.0

        # 圆/椭圆：长宽比接近 1 且圆度高
        if 0.75 <= aspect <= 1.0 / 0.75:
            r = (w + h) / 4.0
            # 圆：长宽比更接近 1
            if abs(w - h) / max(w, h) < 0.2:
                conf = min(1.0, roundness / 0.785)
                if conf >= SHAPE_CONFIDENCE_THRESHOLD:
                    return ShapeResult(True, ShapeParams(
                        ShapeKind.CIRCLE, conf, [cx, cy, r]))
            # 椭圆
            conf = min(1.0, roundness / 0.785)
            if conf >= SHAPE_CONFIDENCE_THRESHOLD:
                return ShapeResult(True, ShapeParams(
                    ShapeKind.ELLIPSE, conf, [cx, cy, w / 2, h / 2]))

        # 矩形：圆度低（面积接近 bbox），且长宽比非 1
        if roundness > 0.6 and not (0.85 <= aspect <= 1.0 / 0.85):
            conf = min(1.0, roundness)
            if conf >= SHAPE_CONFIDENCE_THRESHOLD:
                return ShapeResult(True, ShapeParams(
                    ShapeKind.RECTANGLE, conf, [min_x, min_y, w, h]))

        # 三角形：圆度约 0.5，面积约为 bbox 一半
        if 0.3 <= roundness <= 0.6:
            conf = min(1.0, 0.5 / max(roundness, 1e-6))  # 越接近 0.5 越像三角
            if conf >= SHAPE_CONFIDENCE_THRESHOLD:
                # 三角形顶点：近似取首、中、末点
                a = points[0]
                b = points[n // 2]
                c = points[-1]
                return ShapeResult(True, ShapeParams(
                    ShapeKind.TRIANGLE, conf, [a.x, a.y, b.x, b.y, c.x, c.y]))

        return ShapeResult(False)

    # 开放曲线
    # 直线 vs 抛物线：计算所有点到首尾连线（弦）的最大偏离距离（弓高）
    x0, y0 = points[0].x, points[0].y
    x1, y1 = points[-1].x, points[-1].y
    chord_dx = x1 - x0
    chord_dy = y1 - y0
    chord_len = math.hypot(chord_dx, chord_dy)
    if chord_len == 0:
        return ShapeResult(False)

    # 每个点到弦的最大垂直距离（相对弦长归一化）
    max_sag = 0.0
    for p in points:
        # 点到线段（无限延长线）的距离
        d = abs((chord_dy * (p.x - x0) - chord_dx * (p.y - y0)) / chord_len)
        if d > max_sag:
            max_sag = d
    sag_ratio = max_sag / chord_len

    # 直线：弓高占比极小（< 2.5% 弦长）
    LINE_SAG_RATIO = 0.025
    if sag_ratio < LINE_SAG_RATIO:
        straightness = 1.0 - sag_ratio / LINE_SAG_RATIO
        return ShapeResult(True, ShapeParams(
            ShapeKind.LINE, straightness,
            [points[0].x, points[0].y, points[-1].x, points[-1].y]))

    # 抛物线：弓高显著（≥ 2.5% 弦长），且整体单峰（端点与顶点同侧）
    cx, cy = _centroid(points)
    # 顶点 = 偏离弦最远的点（对 y=ax²+bx+c，顶点是到弦距离最大处）
    vertex_idx = 0
    vertex_dist = -1.0
    for i, p in enumerate(points):
        d = abs((chord_dy * (p.x - x0) - chord_dx * (p.y - y0)) / chord_len)
        if d > vertex_dist:
            vertex_dist = d
            vertex_idx = i
    vx, vy = points[vertex_idx].x, points[vertex_idx].y
    # 顶点是否在弦的两端点之间（x 范围）
    if not (min(x0, x1) <= vx <= max(x0, x1)):
        return ShapeResult(False)
    # 置信度：弓高 / 弦长，0.25 时约满
    conf = min(1.0, sag_ratio / 0.25)
    if conf >= SHAPE_CONFIDENCE_THRESHOLD:
        # 系数 a：用顶点 + 端点反推（a = (y0 - vy) / (x0 - vx)^2）
        denom = (x0 - vx) ** 2
        a = (y0 - vy) / denom if denom != 0 else 0.0
        return ShapeResult(True, ShapeParams(
            ShapeKind.PARABOLA, conf, [vx, vy, a]))

    return ShapeResult(False)


def generate_shape(points: List[Point], confidence: float) -> ShapeResult:
    """规整图形生成入口（与 detectAndGenerate 对齐）。

    confidence 为模型输出的分类置信度，低于阈值静默不生成。
    """
    if confidence < SHAPE_CONFIDENCE_THRESHOLD:
        return ShapeResult(False)
    return classify_shape(points)


def shape_kind_name(kind: ShapeKind) -> str:
    """ShapeKind → 契约字符串。"""
    return kind.value
