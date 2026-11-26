"""Point 与 PointBuffer：笔迹点的紧凑表示。

对应契约 StrokeDTO.points 的 PointBuffer 语义：
    x: Int16, y: Int16, pressure: UInt8, dtMs: UInt8
按 8 字节对齐打包，避免逐点对象开销。

参考实现为了可读性用 namedtuple 表达单点，但提供 pack/unpack
以对齐「8 字节对齐紧凑数组」的契约语义，供两端源码参照。
"""
from __future__ import annotations

import struct
from typing import NamedTuple, List

# 坐标与量程常量（前端 6.1）
COORD_MAX = 32767
COORD_MIN = 0


class Point(NamedTuple):
    """单个采样点。

    x, y 为 0–32767 定点整数（页面坐标）。
    pressure 0–255（UInt8）。
    dt_ms 距上一点毫秒（UInt8，最大 255，超限截断）。
    """
    x: int
    y: int
    pressure: int
    dt_ms: int


# PointBuffer 打包格式：每点 8 字节对齐
#   x(int16) + y(int16) + pressure(uint8) + dt_ms(uint8) + 2 字节对齐填充 = 8 字节
_POINT_STRUCT = struct.Struct("<hhBB2x")


def pack(points: List[Point]) -> bytes:
    """将点列表打包为 8 字节对齐的紧凑字节流（每点 8 字节）。"""
    out = bytearray()
    for p in points:
        out += _POINT_STRUCT.pack(
            p.x, p.y,
            max(0, min(255, p.pressure)),
            max(0, min(255, p.dt_ms)),
        )
    return bytes(out)


def unpack(data: bytes) -> List[Point]:
    """从紧凑字节流解包为点列表。"""
    if len(data) % 8 != 0:
        raise ValueError("PointBuffer 长度须为 8 的倍数")
    pts: List[Point] = []
    for i in range(0, len(data), 8):
        x, y, pressure, dt_ms = _POINT_STRUCT.unpack_from(data, i)
        pts.append(Point(x, y, pressure, dt_ms))
    return pts


def clamp_coord(v: int) -> int:
    """坐标钳制到 0–32767。"""
    return max(COORD_MIN, min(COORD_MAX, v))


def round_coord(v: float) -> int:
    """定点坐标统一舍入：远离零（round half away from zero）。

    与 Swift `.rounded(.awayFromZero)`、Kotlin `roundToInt()` 保持一致，
    消除三端浮点→定点转换的坐标漂移（M0-3 一致性基线的核心约定）。
    注意：Python 内置 round() 是银行家舍入（half to even），不可直接用于
    坐标输出，否则与两端原生实现产生 ±1 偏差。
    """
    import math
    return int(math.floor(v + 0.5)) if v >= 0 else int(math.ceil(v - 0.5))
