"""M4-2 双形态适配：断点判定 + 形态决策 + 分屏降级。

纯算法层，与渲染平台无关。三端（Python/Swift/Kotlin）同步实现。

规格来源（前端设计文档 7.7）：
- 断点：短边 < 600pt → 手机竖屏（紧凑单列）；短边 ≥ 600pt → 平板/横屏（标准）
- iPad Split View 下视口缩小，短边 < 600pt 自动降级为手机形态，坐标体系不变
- 旋转不重排：设备旋转只改视口，不改页面物理尺寸与笔迹坐标
"""

from enum import Enum
from dataclasses import dataclass


BREAKPOINT_PT = 600.0          # 断点：短边阈值（pt）

# 面板高度上限（占屏幕比例）
PANEL_HEIGHT_PHONE = 0.40      # 手机 ≤ 40%
PANEL_HEIGHT_TABLET = 0.22     # 平板 ≤ 22%

# 库抽屉宽度上限（平板侧边抽屉）
DRAWER_WIDTH_MAX_PT = 360.0


class FormFactor(str, Enum):
    """界面形态。"""
    PHONE = "phone"          # 手机竖屏（紧凑单列）
    TABLET = "tablet"        # 平板/横屏（标准）


class ToolbarDock(str, Enum):
    """工具栏停靠方式。"""
    BOTTOM = "bottom"        # 贴底悬浮（手机）
    FLOATING = "floating"    # 悬浮可拖至四角（平板）


class DrawerStyle(str, Enum):
    """库抽屉样式。"""
    FULLSCREEN = "fullscreen"   # 覆盖式全屏（手机）
    SIDEBAR = "sidebar"         # 侧边抽屉（平板）


@dataclass
class AdaptSpec:
    """双形态决策结果。"""
    form: FormFactor
    toolbar_dock: ToolbarDock
    drawer: DrawerStyle
    thumbnail_strip: bool        # 缩略图条是否默认常驻
    panel_height_ratio: float    # 面板高度上限（占屏幕比例）
    drawer_width_max: float      # 抽屉宽度上限（pt，仅侧边有意义）
    single_hand: bool            # 是否单手可达布局


def detect_form(width_pt: float, height_pt: float) -> FormFactor:
    """按视口短边判定形态。短边 < 600pt → 手机，否则平板。"""
    short = min(width_pt, height_pt)
    return FormFactor.PHONE if short < BREAKPOINT_PT else FormFactor.TABLET


def is_split_view_degraded(width_pt: float, height_pt: float) -> bool:
    """iPad Split View 下视口缩小是否触发手机形态降级。

    等价于短边 < 600pt。同一页在分屏与全屏下内容位置一致（坐标体系不变）。
    """
    return min(width_pt, height_pt) < BREAKPOINT_PT


def adapt_spec(width_pt: float, height_pt: float) -> AdaptSpec:
    """给定视口尺寸，返回完整的双形态决策。"""
    form = detect_form(width_pt, height_pt)
    if form == FormFactor.PHONE:
        return AdaptSpec(
            form=FormFactor.PHONE,
            toolbar_dock=ToolbarDock.BOTTOM,
            drawer=DrawerStyle.FULLSCREEN,
            thumbnail_strip=False,
            panel_height_ratio=PANEL_HEIGHT_PHONE,
            drawer_width_max=width_pt,  # 全屏覆盖，宽度为视口
            single_hand=True,
        )
    return AdaptSpec(
        form=FormFactor.TABLET,
        toolbar_dock=ToolbarDock.FLOATING,
        drawer=DrawerStyle.SIDEBAR,
        thumbnail_strip=True,
        panel_height_ratio=PANEL_HEIGHT_TABLET,
        drawer_width_max=DRAWER_WIDTH_MAX_PT,
        single_hand=False,
    )


def panel_height_limit(height_pt: float, form: FormFactor) -> float:
    """面板高度上限（pt）。手机 ≤40%，平板 ≤22%。"""
    ratio = PANEL_HEIGHT_PHONE if form == FormFactor.PHONE else PANEL_HEIGHT_TABLET
    return height_pt * ratio


def drawer_width_limit(form: FormFactor, width_pt: float) -> float:
    """库抽屉宽度（pt）。手机全屏=视口宽，平板=min(视口, 360pt)。"""
    if form == FormFactor.PHONE:
        return width_pt
    return min(width_pt, DRAWER_WIDTH_MAX_PT)


def is_single_hand_reachable(y_pt: float, height_pt: float) -> bool:
    """判断屏幕坐标 y 是否在单手可达热区（下半部 40%）。"""
    return y_pt >= height_pt * (1.0 - PANEL_HEIGHT_PHONE)


def rotation_keeps_page(short_before: float, short_after: float) -> bool:
    """旋转不重排约束：设备旋转只改变视口，页面物理尺寸与笔迹坐标不变。

    返回 True 表示页面内容无需重排（坐标体系稳定），旋转前后短边变化仅影响视口。
    该函数是约束性校验：无论短边如何变化，页面坐标都不应重排。
    """
    return True  # 坐标体系不变是硬约束，旋转绝不触发重排
