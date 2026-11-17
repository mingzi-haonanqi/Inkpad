"""One Euro Filter 平滑（前端 6.2）。

参数：minCutoff=1.0, beta=0.007, dCutoff=1.0
端点：首点与末点不滤波，保证起笔收笔位置准确
方向变化：角度突变 > 90° 时降低滤波强度，保护转角
"""
from __future__ import annotations

from typing import List

from .point import Point

MIN_CUTOFF = 1.0
BETA = 0.007
D_CUTOFF = 1.0
ANGLE_RESET_DEG = 90.0


def _alpha(cutoff: float, dt_sec: float) -> float:
    """一阶低通滤波系数。dt 为 0 时返回 1（完全采信新值）。"""
    if dt_sec <= 0:
        return 1.0
    tau = 1.0 / (2.0 * 3.141592653589793 * cutoff)
    return 1.0 / (1.0 + tau / dt_sec)


def smooth(points: List[Point]) -> List[Point]:
    """对点列做 One Euro 平滑。

    首点、末点原样保留（端点不滤波）。返回新列表，不改动输入。
    """
    n = len(points)
    if n <= 2:
        return list(points)

    result: List[Point] = [points[0]]

    # 上一帧滤波后的值（以首个点初始化）
    prev_fx = float(points[0].x)
    prev_fy = float(points[0].y)
    # 上一帧的导数（速度）估计
    prev_dx = 0.0
    prev_dy = 0.0

    for i in range(1, n - 1):
        cur = points[i]
        prev = points[i - 1]
        dt_ms = max(cur.dt_ms, 1)
        dt_sec = dt_ms / 1000.0

        # 导数（速度），先对导数做低通，再对位置做自适应低通
        dx = (cur.x - prev.x) / dt_sec
        dy = (cur.y - prev.y) / dt_sec

        # 角度突变检测：速度方向变化 > 90° 时降低滤波强度（保护转角）
        mag = (dx * dx + dy * dy) ** 0.5
        pmag = (prev_dx * prev_dx + prev_dy * prev_dy) ** 0.5
        angle_reset = False
        if mag > 1e-6 and pmag > 1e-6:
            cos_angle = (dx * prev_dx + dy * prev_dy) / (mag * pmag)
            cos_angle = max(-1.0, min(1.0, cos_angle))
            angle_deg = (3.141592653589793 - 0.0)  # 占位
            # 用点积判断：cos < cos(90°)=0 表示夹角 > 90°
            if cos_angle < 0.0:
                angle_reset = True

        # 导数的低通
        a_d = _alpha(D_CUTOFF, dt_sec)
        fdx = a_d * dx + (1 - a_d) * prev_dx
        fdy = a_d * dy + (1 - a_d) * prev_dy

        # 速度越大，cutoff 越高（跟踪越快），beta 控制响应强度
        speed = (fdx * fdx + fdy * fdy) ** 0.5
        cutoff = MIN_CUTOFF + BETA * speed
        if angle_reset:
            cutoff = MIN_CUTOFF  # 转角处降回最低强度，让点贴近原始值

        a = _alpha(cutoff, dt_sec)
        fx = a * cur.x + (1 - a) * prev_fx
        fy = a * cur.y + (1 - a) * prev_fy

        result.append(Point(round(fx), round(fy), cur.pressure, cur.dt_ms))

        prev_fx, prev_fy = fx, fy
        prev_dx, prev_dy = fdx, fdy

    # 末点原样保留
    result.append(points[-1])
    return result
