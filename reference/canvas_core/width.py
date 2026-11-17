"""笔宽映射（前端 6.4）。

width = base × (0.3 + 0.7 × pressure^γ)，γ 默认 0.7
收笔：最后 3 点宽度线性衰减至 30%
起笔：前 2 点宽度从 50% 渐入
无压感设备：以速度模拟压力（速度越快越细，映射 0.45–1.0）
荧光笔：固定宽度，不随压力变化
"""
from __future__ import annotations

from typing import List, Optional

from .point import Point

GAMMA = 0.7
PRESSURE_MIN = 0.45  # 无压感速度模拟的下限
PRESSURE_MAX = 1.0


def width_at(base: float, pressure_01: float, gamma: float = GAMMA) -> float:
    """单点笔宽：pressure_01 为归一化压力 0–1。"""
    p = max(0.0, min(1.0, pressure_01))
    return base * (0.3 + 0.7 * (p ** gamma))


def widths_for_stroke(base: float, points: List[Point],
                      fixed_width: bool = False) -> List[float]:
    """为整条笔画计算每个点的宽度。

    fixed_width=True 用于荧光笔（固定宽度，不随压力）。
    否则按压力调制，并对首 2 点渐入、末 3 点衰减。
    """
    n = len(points)
    if n == 0:
        return []
    if fixed_width:
        return [base] * n

    widths: List[float] = []
    for i, p in enumerate(points):
        pressure_01 = p.pressure / 255.0
        w = width_at(base, pressure_01)

        # 起笔：前 2 点从 50% 渐入
        if i < 2:
            fade = 0.5 + 0.25 * i  # 0.5, 0.75
            w *= fade
        # 收笔：最后 3 点线性衰减至 30%
        if i >= n - 3:
            k = n - 1 - i  # 2,1,0
            fade = 1.0 - (0.7 * (2 - k) / 2.0)  # 0.65, 0.30? 修正见下
            # 明确：倒数第3点=1.0，倒数第2点≈0.65，末点=0.30
            fade = 1.0 if k == 2 else (0.65 if k == 1 else 0.30)
            w *= fade
        widths.append(w)
    return widths


def simulated_pressure_from_velocity(dt_ms: int) -> float:
    """无压感设备：以速度模拟压力。

    速度越快（dt 越小）笔越细。返回 0.45–1.0 区间。
    用 dt_ms 反比映射：dt=0 最快 → 0.45，dt 大 → 1.0。
    """
    if dt_ms <= 0:
        return PRESSURE_MIN
    # dt 越大速度越慢，压力越接近 1.0；以 20ms 为「慢」参考
    slow = 20.0
    ratio = min(dt_ms, slow) / slow  # 0(快) ~ 1(慢)
    return PRESSURE_MIN + (PRESSURE_MAX - PRESSURE_MIN) * ratio
