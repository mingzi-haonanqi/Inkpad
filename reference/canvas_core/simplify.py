"""点简化（前端 6.3）：Ramer–Douglas–Peucker。

容差 ε=0.6（页面坐标单位），目标保留率约 20%–25%。
保护点：首点、末点、压力突变点强制保留。
"""
from __future__ import annotations

from typing import List

from .point import Point

EPSILON = 0.6
# 压力突变阈值：相邻两点压力差超过此值视为突变点，强制保留
PRESSURE_JUMP = 80


def _perpendicular_distance(p: Point, a: Point, b: Point) -> float:
    """点 p 到线段 ab 的垂直距离。"""
    dx = b.x - a.x
    dy = b.y - a.y
    if dx == 0 and dy == 0:
        return ((p.x - a.x) ** 2 + (p.y - a.y) ** 2) ** 0.5
    # 点到直线的距离 = |cross(ab, ap)| / |ab|
    cross = abs(dx * (a.y - p.y) - (a.x - p.x) * dy)
    length = (dx * dx + dy * dy) ** 0.5
    return cross / length


def simplify(points: List[Point], epsilon: float = EPSILON) -> List[Point]:
    """RDP 简化，返回保留点索引对应的点列表（保持原顺序）。

    首点、末点强制保留；压力突变点（相邻压力差 > PRESSURE_JUMP）强制保留。
    """
    n = len(points)
    if n <= 2:
        return list(points)

    # 压力突变点索引集合（首尾自然保留）
    keep = {0, n - 1}
    for i in range(1, n):
        if abs(points[i].pressure - points[i - 1].pressure) > PRESSURE_JUMP:
            keep.add(i)
            keep.add(i - 1)

    # 标记数组，RDP 递归
    marked = [False] * n
    marked[0] = marked[n - 1] = True
    for idx in keep:
        marked[idx] = True

    def _rdp(first: int, last: int) -> None:
        if last <= first + 1:
            return
        max_dist = -1.0
        index = -1
        for i in range(first + 1, last):
            if marked[i]:
                continue  # 保护点不参与裁剪，但作为分段边界
            d = _perpendicular_distance(points[i], points[first], points[last])
            if d > max_dist:
                max_dist = d
                index = i
        if max_dist > epsilon and index != -1:
            marked[index] = True
            _rdp(first, index)
            _rdp(index, last)

    _rdp(0, n - 1)

    # 保护点作为分段边界重新跑一遍，确保保护点两侧独立简化
    # 简化实现：直接把保护点当作固定分段
    sorted_keep = sorted(keep)
    for i in range(len(sorted_keep) - 1):
        _rdp(sorted_keep[i], sorted_keep[i + 1])

    return [points[i] for i in range(n) if marked[i]]
