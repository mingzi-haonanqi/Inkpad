"""手势判定状态机（前端 5.4）。

将原始触摸事件流判定为「书写 / 平移 / 缩放 / 双击复位 / 页面总览」等手势。
核心约束（前端 5.4 末尾）：
  - 所有导航手势均为双指或以上起步，单指不分配给任何导航行为
  - 书写与手势互斥，笔优先

判定规则与阈值（与前端文档 5.4 完全对齐）：

   手势       判定条件                          阈值
   书写       单指落下并移动                    与手势互斥，笔优先
   平移       双指落下并同向移动                位移 > 8pt
   缩放       双指间距变化                      比例变化 > 3%
   撤销       双指轻点                          间隔 < 250ms，位移 < 10pt
   重做       三指轻点                          同上
   唤出库     双指自顶栏下滑                    起点顶部 15%，位移 > 60pt
   新建页     双指上滑                          位移 > 80pt，速度 > 300pt/s
   页面总览   捏合至 60% 以下                   松手时比例 < 0.6
   插入菜单   长按空白                          600ms，位移 < 8pt
   复位 100%  双击空白                          间隔 < 300ms

本模块实现「无状态判定函数 + 有状态手势识别器」的纯计算部分，不含 UI 事件源。
输入事件按触点类型分类（前端 5.2）：笔 / 手指 / 手掌 / 悬停。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import List, Optional


class TouchType(Enum):
    """输入触点类型（前端 5.2）。"""
    PEN = "pen"          # 手写笔 → 书写
    FINGER = "finger"    # 手指 → 手势候选
    PALM = "palm"        # 手掌 → 丢弃
    HOVER = "hover"      # 悬停 → 仅铅笔预览


class Gesture(Enum):
    """识别出的手势类型。"""
    NONE = "none"
    DRAW = "draw"                    # 书写（单指，笔优先）
    PAN = "pan"                      # 平移（双指同向 > 8pt）
    ZOOM = "zoom"                    # 缩放（双指间距比例变化 > 3%）
    UNDO = "undo"                    # 双指轻点
    REDO = "redo"                    # 三指轻点
    OPEN_LIBRARY = "open_library"    # 双指自顶栏下滑
    NEW_PAGE = "new_page"            # 双指上滑
    OVERVIEW = "overview"            # 捏合至 60% 以下
    INSERT_MENU = "insert_menu"      # 长按空白
    RESET_100 = "reset_100"          # 双击空白复位 100%


@dataclass(frozen=True)
class TouchPoint:
    """单个触点采样（屏幕坐标 pt，时间 ms）。"""
    x: float
    y: float
    t_ms: float
    touch_type: TouchType = TouchType.FINGER


# MARK: - 无状态阈值常量（与前端 5.4 对齐）

PAN_DISTANCE_PT = 8.0        # 平移触发位移阈值（pt）
ZOOM_RATIO_CHANGE = 0.03     # 缩放比例变化阈值 3%
TAP_INTERVAL_MS = 250.0      # 双指轻点间隔
TAP_DISTANCE_PT = 10.0       # 轻点位移阈值
DOUBLE_TAP_MS = 300.0        # 双击复位间隔
LIBRARY_TOP_RATIO = 0.15     # 唤出库起点顶部比例
LIBRARY_DISTANCE_PT = 60.0
NEW_PAGE_DISTANCE_PT = 80.0
NEW_PAGE_VELOCITY = 300.0    # pt/s
OVERVIEW_SCALE = 0.6         # 总览阈值
LONG_PRESS_MS = 600.0        # 长按
LONG_PRESS_DISTANCE_PT = 8.0
PALM_AREA_CM2 = 1.2          # 手掌面积阈值（前端 5.3）


# MARK: - 无状态判定函数（可独立单测）


def classify_touch(touch_type: TouchType, area_cm2: float = 0.0,
                   has_pressure: bool = False) -> TouchType:
    """输入事件分类（前端 5.2 / 5.3 面积压力层）。

    手掌判定：手指触点面积 > 1.2cm² 且无压感 → 降级为手掌（丢弃，永不产生笔迹）。
    """
    if touch_type == TouchType.PEN:
        return TouchType.PEN
    if touch_type == TouchType.HOVER:
        return TouchType.HOVER
    if touch_type == TouchType.FINGER and area_cm2 > PALM_AREA_CM2 and not has_pressure:
        return TouchType.PALM
    return touch_type


def is_draw(touch_type: TouchType) -> bool:
    """单指落下：笔 → 书写；手指单指不产生书写也不产生导航。"""
    return touch_type == TouchType.PEN


def is_pan(finger_count: int, center_dx: float, center_dy: float) -> bool:
    """双指落下并同向移动，中心位移 > 8pt → 平移。"""
    if finger_count < 2:
        return False
    dist = (center_dx * center_dx + center_dy * center_dy) ** 0.5
    return dist > PAN_DISTANCE_PT


def is_zoom(span_ratio: float) -> bool:
    """双指间距比例变化 > 3% → 缩放。span_ratio = 当前间距 / 初始间距。"""
    return abs(span_ratio - 1.0) > ZOOM_RATIO_CHANGE


def is_overview(scale: float) -> bool:
    """松手时比例 < 0.6 → 页面总览。"""
    return scale < OVERVIEW_SCALE


def is_reset_double_tap(interval_ms: float) -> bool:
    """双击空白，间隔 < 300ms → 复位 100%。"""
    return interval_ms < DOUBLE_TAP_MS


def two_finger_center(points: List[TouchPoint]) -> tuple[float, float]:
    """双指中心点（屏幕坐标）。"""
    if len(points) < 2:
        return (0.0, 0.0)
    a, b = points[0], points[1]
    return ((a.x + b.x) / 2.0, (a.y + b.y) / 2.0)


def two_finger_span(points: List[TouchPoint]) -> float:
    """双指间距（pt）。"""
    if len(points) < 2:
        return 0.0
    a, b = points[0], points[1]
    dx = a.x - b.x
    dy = a.y - b.y
    return (dx * dx + dy * dy) ** 0.5


# MARK: - 有状态手势识别器


@dataclass
class GestureRecognizer:
    """有状态手势识别器，跟踪触点生命周期并输出离散手势事件。

    语义：
      - 书写与手势互斥：一旦判定为书写（单指 + 笔），后续手指不触发导航
      - 单指（手指）不分配给任何导航行为，也不产生书写（笔才书写）
      - 双指：间距比例变化 >3% 判缩放；否则中心位移 >8pt 判平移
      - 总览：缩放过程中松手时 scale < 0.6
      - 双击：两次单击间隔 < 300ms
    """
    active_points: List[TouchPoint] = field(default_factory=list)
    gesture: Gesture = Gesture.NONE
    initial_span: float = 0.0
    initial_center: tuple[float, float] = (0.0, 0.0)
    last_tap_ms: float = 0.0
    tap_pending: bool = False

    def begin(self, p: TouchPoint) -> Optional[Gesture]:
        """触点落下。"""
        self.active_points.append(p)
        if self.gesture == Gesture.NONE and len(self.active_points) == 1:
            if p.touch_type == TouchType.PEN:
                self.gesture = Gesture.DRAW
                return Gesture.DRAW
            # 单指手指：暂不判定，等第二指或抬起
            return None
        if len(self.active_points) == 2 and self.gesture == Gesture.NONE:
            # 双指落下：记录初始间距与中心，作为缩放/平移基准
            self.initial_span = two_finger_span(self.active_points)
            self.initial_center = two_finger_center(self.active_points)
        return None

    def update(self, points: List[TouchPoint]) -> Optional[Gesture]:
        """触点移动。"""
        if not points:
            return None
        self.active_points = list(points)

        # 书写锁死：不再改判导航
        if self.gesture == Gesture.DRAW:
            return None

        if len(self.active_points) >= 2:
            span = two_finger_span(self.active_points)
            if self.initial_span > 0:
                ratio = span / self.initial_span
                # 缩放优先：间距比例变化 > 3%
                if is_zoom(ratio):
                    if self.gesture != Gesture.ZOOM:
                        self.gesture = Gesture.ZOOM
                        return Gesture.ZOOM
                    return None
            # 平移：双指中心位移 > 8pt
            cx, cy = two_finger_center(self.active_points)
            dx = cx - self.initial_center[0]
            dy = cy - self.initial_center[1]
            if is_pan(2, dx, dy) and self.gesture in (Gesture.NONE, Gesture.PAN):
                if self.gesture != Gesture.PAN:
                    self.gesture = Gesture.PAN
                    return Gesture.PAN
        return None

    def end(self, p: TouchPoint, scale: float = 1.0) -> Optional[Gesture]:
        """触点抬起，输出终态手势。"""
        if p in self.active_points:
            self.active_points.remove(p)

        g = self.gesture
        # 总览：缩放过程中松手时 scale < 0.6
        if g == Gesture.ZOOM and is_overview(scale):
            self._reset()
            return Gesture.OVERVIEW

        if not self.active_points:
            self._reset()
        return None

    def tap(self, t_ms: float) -> Optional[Gesture]:
        """单击（用于双击复位）。间隔 < 300ms 判为双击复位。"""
        if self.tap_pending and is_reset_double_tap(t_ms - self.last_tap_ms):
            self.tap_pending = False
            return Gesture.RESET_100
        self.tap_pending = True
        self.last_tap_ms = t_ms
        return None

    def _reset(self) -> None:
        self.gesture = Gesture.NONE
        self.initial_span = 0.0
        self.initial_center = (0.0, 0.0)
