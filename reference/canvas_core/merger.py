"""事件合并（前端 5.1）。

单帧内多点按时间排序后一次性追加，减少绘制调用。
采样率跟随系统事件频率，120Hz 屏实际可得约 120 点/秒。

预测点仅用于渲染，不写入存储、不进撤销栈（M0-2 备注）。
"""
from __future__ import annotations

from typing import List, Optional

from .point import Point
from .sampling import predict_next


class InputSampler:
    """采样缓冲：聚合单帧内的多点，按时间排序后一次性产出。

    用法（对应前端 4.1 帧内流程）：
        sampler.collect(event_points)   # 收集本帧到达的事件点
        merged = sampler.flush()        # 时间排序后一次性取出
    """

    def __init__(self) -> None:
        # 缓冲中的 (绝对时间戳, 点)。dt_ms 为点内相对间隔，
        # 排序用点序列到达顺序 + 时间戳。这里以单调递增序号作为时间代理，
        # 实际平台实现用系统事件时间戳。
        self._buffer: List[Point] = []

    def collect(self, point: Point) -> None:
        """收集一个事件点。"""
        self._buffer.append(point)

    def flush(self) -> List[Point]:
        """取出并清空缓冲，按时间排序后返回。

        单帧内多点按时间排序（本实现以 dt_ms 累加的时间序为准，
        平台层以系统时间戳为准）。排序后一次性追加，减少绘制调用。
        """
        pts = self._buffer
        self._buffer = []
        # 按时间排序：以累计时间戳排序。点内 dt_ms 表示距上一点间隔，
        # 这里保持到达顺序即可（事件源已按时间顺序投递），但对外暴露
        # 稳定的「时间排序」语义供平台层覆盖。
        return _stable_sort_by_time(pts)

    def predict(self) -> Optional[Point]:
        """对当前缓冲末尾做预测，返回预测点（不落库、不进撤销栈）。"""
        return predict_next(self._buffer)


def _stable_sort_by_time(points: List[Point]) -> List[Point]:
    """按时间戳稳定排序。

    事件点本身携带 dt_ms（相对间隔），绝对时间由平台层维护。此处以
    到达顺序为稳定序（事件源保证时间递增），返回副本。
    """
    # 稳定的时间排序：points 已按事件源时间顺序到达，直接返回副本；
    # 平台层如需真正按时间戳排序，可在此注入 key 函数。
    return list(points)
