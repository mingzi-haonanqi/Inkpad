"""M4-1 工具栏：缩放档位映射 + 自动隐藏退场状态机。

纯算法层，与渲染平台无关。三端（Python/Swift/Kotlin）同步实现。

规格来源：
- 缩放档位 小/标准/大 → 图标基准 28/36/44pt（前端设计文档 7.3a）
- 连续缩放 0.8×–1.3×（步进 0.1），与档位互斥
- 自动隐藏退场时序（7.2）：
    静止 2s   → 淡至 32%（220ms）
    静止 5s   → 完全隐藏淡出至 0（220ms）
    笔尖触纸   → 淡至 0（160ms）
    抬笔 0.4s  → 恢复 100%（220ms）
    隐藏中触摸 → 立即浮现（160ms）
    面板打开   → 保持 100%
"""

from enum import Enum
from dataclasses import dataclass
from typing import Optional


# 缩放档位 → 图标基准尺寸（pt）
TOOLBAR_ICON_BASE = {
    "small": 28.0,
    "standard": 36.0,
    "large": 44.0,
}

DEFAULT_TOOLBAR_SIZE = "standard"

# 连续缩放边界与步进
CONTINUOUS_MIN_SCALE = 0.8
CONTINUOUS_MAX_SCALE = 1.3
CONTINUOUS_STEP = 0.1

# 退场时序常量（毫秒）
IDLE_DIM_MS = 2000          # 静止 2s 淡至 32%
IDLE_HIDE_MS = 5000         # 静止 5s 完全隐藏
PEN_DOWN_FADE_MS = 160      # 笔尖触纸淡出时长
PEN_UP_RESTORE_MS = 400     # 抬笔后延迟恢复
FADE_DIM_MS = 220           # 淡入淡出动效时长
DIM_OPACITY = 0.32          # 半透明不透明度

# 退场阶段
class ToolbarPhase(str, Enum):
    VISIBLE = "visible"      # 100%
    DIM = "dim"              # 32%
    HIDDEN = "hidden"        # 0%


class ToolbarSize(str, Enum):
    SMALL = "small"
    STANDARD = "standard"
    LARGE = "large"


@dataclass
class ToolbarState:
    """工具栏退场状态机当前状态。"""
    phase: ToolbarPhase = ToolbarPhase.VISIBLE
    opacity: float = 1.0
    idle_ms: float = 0.0       # 累计静止时长
    panel_open: bool = False   # 面板是否打开
    pen_down: bool = False     # 笔尖是否触纸


def toolbar_icon_size(size: str) -> float:
    """缩放档位 → 图标基准尺寸。非法值回退标准档。"""
    return TOOLBAR_ICON_BASE.get(size, TOOLBAR_ICON_BASE[DEFAULT_TOOLBAR_SIZE])


def continuous_scale(scale: float) -> float:
    """连续缩放：夹紧到 [0.8, 1.3] 并量化到 0.1 步进。"""
    if scale <= CONTINUOUS_MIN_SCALE:
        return CONTINUOUS_MIN_SCALE
    if scale >= CONTINUOUS_MAX_SCALE:
        return CONTINUOUS_MAX_SCALE
    steps = round((scale - CONTINUOUS_MIN_SCALE) / CONTINUOUS_STEP)
    return CONTINUOUS_MIN_SCALE + steps * CONTINUOUS_STEP


def toolbar_scale_factor(size: str, continuous: Optional[float] = None) -> float:
    """工具栏显示倍率。连续缩放与档位互斥：给了 continuous 则忽略档位。

    返回相对于标准档（36pt）的倍率。
    """
    if continuous is not None:
        return continuous_scale(continuous)
    return toolbar_icon_size(size) / TOOLBAR_ICON_BASE[DEFAULT_TOOLBAR_SIZE]


def step_toolbar(state: ToolbarState, dt_ms: float, *, panel_open: bool,
                 pen_down: bool, auto_hide: bool = True) -> ToolbarState:
    """推进工具栏退场状态机一步。

    返回新状态（不改入参）。dt_ms 为距上一步的增量时间。

    规则（7.2）：
    - 面板打开：保持 100%，不累计静止计时
    - 笔尖触纸：立即淡至 0（笔尖触纸瞬间），但连续书写中不因计时误隐藏
    - 抬笔后 0.4s 恢复 100%
    - 关闭自动隐藏：恒保持 100%
    - 静止 2s 淡至 32%，累计 5s 完全隐藏
    - 隐藏中触摸（pen_down 边沿）立即浮现
    """
    s = ToolbarState(phase=state.phase, opacity=state.opacity,
                     idle_ms=state.idle_ms, panel_open=panel_open,
                     pen_down=pen_down)

    if not auto_hide:
        s.phase = ToolbarPhase.VISIBLE
        s.opacity = 1.0
        s.idle_ms = 0.0
        return s

    # 面板打开 → 保持 100%，静止计时清零
    if panel_open:
        s.phase = ToolbarPhase.VISIBLE
        s.opacity = 1.0
        s.idle_ms = 0.0
        return s

    # 笔尖触纸边沿（从未触纸到触纸）→ 立即淡至 0
    if pen_down and not state.pen_down:
        s.phase = ToolbarPhase.HIDDEN
        s.opacity = 0.0
        s.idle_ms = 0.0
        return s

    # 抬笔边沿（从触纸到未触纸）→ 进入 0.4s 恢复等待
    if not pen_down and state.pen_down:
        # 用 idle_ms 作为「抬笔后计时」复用：置负值表示正在等抬笔恢复
        s.pen_down = False
        s.idle_ms = -PEN_UP_RESTORE_MS
        s.phase = ToolbarPhase.HIDDEN
        s.opacity = 0.0
        return s

    # 抬笔后计时恢复（idle_ms 为负，表示抬笔后的倒计时）
    if s.idle_ms < 0 and not pen_down:
        s.idle_ms += dt_ms
        if s.idle_ms >= 0:
            s.phase = ToolbarPhase.VISIBLE
            s.opacity = 1.0
            s.idle_ms = 0.0
        else:
            s.phase = ToolbarPhase.HIDDEN
            s.opacity = 0.0
        return s

    # 书写中（笔尖触纸持续）：保持隐藏，不因计时误隐藏/误显示
    if pen_down:
        s.phase = ToolbarPhase.HIDDEN
        s.opacity = 0.0
        s.idle_ms = 0.0
        return s

    # 静止状态：累计静止时长
    s.idle_ms += dt_ms
    if s.idle_ms >= IDLE_HIDE_MS:
        s.phase = ToolbarPhase.HIDDEN
        s.opacity = 0.0
    elif s.idle_ms >= IDLE_DIM_MS:
        s.phase = ToolbarPhase.DIM
        s.opacity = DIM_OPACITY
    else:
        s.phase = ToolbarPhase.VISIBLE
        s.opacity = 1.0
    return s


def reset_toolbar() -> ToolbarState:
    """触摸/书写唤醒时重置为可见态（隐藏中触摸立即浮现）。"""
    return ToolbarState(phase=ToolbarPhase.VISIBLE, opacity=1.0,
                        idle_ms=0.0, panel_open=False, pen_down=False)
