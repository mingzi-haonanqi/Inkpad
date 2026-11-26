"""输入采样与预测（前端 5.1、6.2、6.3）。

帧内流程：输入事件 → 采样缓冲 → 预测点 → 追加 activeStroke → 绘制 overlay
真实点到达 → 校正（替换预测点）→ 抬笔烘焙。

预测：取最近 3 点速度外推 1 帧，作为临时点立即上屏（降低端到端延迟）。
"""
from __future__ import annotations

from typing import List, Optional, Tuple

from .point import Point, clamp_coord, round_coord

# 预测帧数（60Hz 屏取 1，120Hz 屏取 1–2，见设备参数表 predictionFrames）
DEFAULT_PREDICTION_FRAMES = 1


def predict_next(points: List[Point], frames: int = DEFAULT_PREDICTION_FRAMES) -> Optional[Point]:
    """用最近 3 点的速度外推 1 帧，返回预测点；点数不足 3 时返回 None。

    预测点只用于「立即上屏」降低视觉延迟，真实点到达后被替换（1 帧内校正，
    视觉上不可见）。速度按 dt_ms 加权，dt 为 0 时退化为最后一点。
    """
    if len(points) < 3:
        return None

    p1, p2, p3 = points[-3], points[-2], points[-1]

    # 用最近两段的平均速度，dt 为 0 时以 1ms 兜底避免除零
    def _vel(a: Point, b: Point) -> Tuple[float, float]:
        dt = max(b.dt_ms, 1)
        return (b.x - a.x) / dt, (b.y - a.y) / dt

    vx1, vy1 = _vel(p1, p2)
    vx2, vy2 = _vel(p2, p3)
    vx = (vx1 + vx2) / 2.0
    vy = (vy1 + vy2) / 2.0

    # 外推 1 帧时长：用最近一段的 dt（有则用之，否则默认 8.33ms 对齐 120Hz）
    step = p3.dt_ms if p3.dt_ms > 0 else (1000.0 / 120.0)
    nx = clamp_coord(round_coord(p3.x + vx * step * frames))
    ny = clamp_coord(round_coord(p3.y + vy * step * frames))
    return Point(nx, ny, p3.pressure, p3.dt_ms)
