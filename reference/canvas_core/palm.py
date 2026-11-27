"""手掌防误触（前端 5.2、5.3，R15）。

三层防误触 + 兜底清理，开关为「灵敏度调节」而非「安全开关」。

三层：
  1. 硬件：优先采信系统触点类型；有笔输入时不接受手指落笔
  2. 时序：笔尖落下前 150ms 内产生的手指触点标记可疑，整段丢弃
  3. 面积压力：接触面积 > 1.2cm² 且无压感 → 降级为手势候选（基础判据，不可关闭）

兜底：单指长按 0.5s 触发「清理最近 3s 误触」。

开关语义（R15）：
  - 开启（默认）：保留三层自动防误触
  - 关闭：仅保留「面积压力」基础判据，放宽「时序」与额外行为检测
  - 开启增强：额外检测落笔姿态，动态收紧阈值（学习个人握笔习惯）

判定原则：宁可漏判（可撤销），不可错杀（丢笔迹不可恢复）。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import List, Optional, Tuple


# 阈值常量（前端 5.3）
PALM_AREA_CM2 = 1.2              # 手掌面积阈值 cm²
PEN_PRECEDE_MS = 150.0           # 笔尖落下前时序窗口
LONG_PRESS_MS = 500.0            # 兜底长按阈值
MIS_CLEAN_WINDOW_MS = 3000.0     # 清理最近 3s 误触


class PalmMode(Enum):
    """防误触灵敏度档位（R15）。"""
    OFF = "off"          # 仅保留面积压力基础判据
    ON = "on"            # 默认：三层自动防误触
    ENHANCED = "enhanced"  # 增强：额外落笔姿态检测，动态收紧阈值


@dataclass(frozen=True)
class RawTouch:
    """原始触点采样（含面积与压感信息，用于防误触判定）。"""
    x: float
    y: float
    t_ms: float
    touch_type: str          # "pen" / "finger" / "palm" / "hover"
    area_cm2: float = 0.0
    has_pressure: bool = False


@dataclass
class PalmRejector:
    """有状态防误触判定器。

    语义：
      - 硬件层：pen_active 期间忽略 finger/palm 落笔
      - 时序层：笔尖落下前 150ms 内出现的手指触点 → 可疑，整段丢弃
      - 面积压力层：面积 > 1.2cm² 且无压感 → 降级手势候选（不可关闭）
      - 兜底：单指长按 0.5s → 清理最近 3s 误触

    输出三类判定：ACCEPT（书写）/ REJECT（丢弃）/ GESTURE（手势候选）。
    """
    mode: PalmMode = PalmMode.ON
    pen_active: bool = False
    pen_down_t_ms: float = 0.0
    finger_history: List[RawTouch] = field(default_factory=list)
    # 兜底长按跟踪
    single_finger_down_t_ms: float = 0.0
    _recent: List[RawTouch] = field(default_factory=list)

    # MARK: - 硬件层

    def pen_down(self, t_ms: float) -> None:
        """笔尖落下：记录时间，进入笔优先态。"""
        self.pen_active = True
        self.pen_down_t_ms = t_ms

    def pen_up(self) -> None:
        """笔尖抬起：退出笔优先态。"""
        self.pen_active = False

    def accepts_finger_while_pen_active(self) -> bool:
        """硬件层：有笔输入时不接受手指落笔。"""
        return not self.pen_active

    # MARK: - 时序层

    def is_suspicious_timing(self, touch: RawTouch) -> bool:
        """时序层：笔尖落下前 150ms 内产生的手指触点标记可疑。

        关闭档位（OFF）时放宽此层，恒返回 False（仅在 ON/ENHANCED 生效）。
        """
        if self.mode == PalmMode.OFF:
            return False
        if touch.touch_type != "finger":
            return False
        # 手指触点时间在笔落下前 150ms 窗口内（t < pen_down 且差 < 150ms）
        return (self.pen_down_t_ms - touch.t_ms) > 0 and \
               (self.pen_down_t_ms - touch.t_ms) <= PEN_PRECEDE_MS

    # MARK: - 面积压力层（基础判据，不可关闭）

    def is_palm_area(self, touch: RawTouch) -> bool:
        """面积压力层：面积 > 1.2cm² 且无压感 → 降级为手势候选。"""
        return touch.area_cm2 > PALM_AREA_CM2 and not touch.has_pressure

    # MARK: - 主判定

    def classify(self, touch: RawTouch) -> str:
        """综合三层判定，返回 "accept" / "reject" / "gesture"。"""
        # 悬停仅预览，不算书写也不误触
        if touch.touch_type == "hover":
            return "gesture"
        # 笔 → 书写
        if touch.touch_type == "pen":
            return "accept"
        # 手掌 → 丢弃
        if touch.touch_type == "palm":
            return "reject"
        # 手指
        if touch.touch_type == "finger":
            # 硬件层：笔优先，有笔时不接受手指
            if self.pen_active:
                return "reject"
            # 时序层（OFF 放宽）
            if self.is_suspicious_timing(touch):
                return "reject"
            # 面积压力层（基础判据，不可关闭）
            if self.is_palm_area(touch):
                return "gesture"
            return "gesture"  # 手指单指不产生书写
        return "gesture"

    # MARK: - 兜底：单指长按清理

    def single_finger_down(self, t_ms: float) -> None:
        """单指落下：记录时间用于长按检测。"""
        self.single_finger_down_t_ms = t_ms

    def should_clean_mistouches(self, t_ms: float) -> bool:
        """单指长按 0.5s → 触发清理最近 3s 误触。"""
        return (t_ms - self.single_finger_down_t_ms) >= LONG_PRESS_MS

    def clean_window_ms(self) -> float:
        """清理窗口：最近 3s。"""
        return MIS_CLEAN_WINDOW_MS


# MARK: - 无状态判定函数（可独立单测）


def classify_touch(touch_type: str, area_cm2: float = 0.0,
                   has_pressure: bool = False,
                   area_threshold_cm2: float = PALM_AREA_CM2) -> str:
    """无状态面积压力判定：面积超阈值且无压感 → 手掌（gesture 候选）。

    与 gesture.py 的 classify_touch 语义一致，此处提供独立入口供防误触模块单测。
    """
    if touch_type in ("pen", "hover"):
        return touch_type
    if touch_type == "finger" and area_cm2 > area_threshold_cm2 and not has_pressure:
        return "palm"
    return touch_type


def is_palm_area(area_cm2: float, has_pressure: bool,
                 threshold_cm2: float = PALM_AREA_CM2) -> bool:
    """面积压力基础判据：面积 > 阈值 且 无压感。"""
    return area_cm2 > threshold_cm2 and not has_pressure


def suspicious_timing(finger_t_ms: float, pen_down_t_ms: float,
                      window_ms: float = PEN_PRECEDE_MS) -> bool:
    """时序判据：手指触点位于笔尖落下前 window_ms 内。"""
    d = pen_down_t_ms - finger_t_ms
    return 0.0 < d <= window_ms
