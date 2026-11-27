"""M4-3 视觉阶梯与交互细节：三级对比度 + 色板 + 缓动/圆角令牌。

纯计算层，与渲染平台无关。三端（Python/Swift/Kotlin）同步实现。

规格来源（方案文档 4.6 视觉框架 / 前端设计文档）：
三级对比度阶梯：
    墨（笔迹）≥ 12:1（最高层级）
    纸（画布）基准 ≥ 70% 面积，不参与装饰
    工具（UI）≤ 3:1（随需出现）

色板（7.3）：默认 5 色上浮，展开 12 色。
缓动统一：cubic-bezier(.32,.72,0,1)，动效 220ms，仅位移/透明度/缩放。
"""

from dataclasses import dataclass
from typing import Tuple


# 三级对比度阈值
INK_MIN_CONTRAST = 12.0      # 墨 ≥ 12:1
TOOL_MAX_CONTRAST = 3.0      # 中性工具（面/描边）≤ 3:1
ACCENT_MIN_CONTRAST = 3.0    # 功能强调色（主色/危险色）≥ 3:1（WCAG 交互可辨识）
PAPER_MIN_AREA = 0.70        # 纸面积占比 ≥ 70%

# 主题色板
PAPER_LIGHT = "#FDFDFB"
PAPER_DARK = "#1B1D21"
INK_LIGHT = "#16181D"
INK_DARK = "#EDEFF2"
SURFACE_LIGHT = "#F5F5F3"
SURFACE_DARK = "#232529"
PRIMARY_LIGHT = "#2F6BFF"
PRIMARY_DARK = "#5B8CFF"
DANGER_LIGHT = "#E5484D"
DANGER_DARK = "#FF6B6E"

# 缓动与动效
EASE_OUT = "cubic-bezier(.32,.72,0,1)"
MOTION_DURATION_MS = 220

# 圆角（pt）
RADIUS_CAPSULE = 999.0
RADIUS_CONTROL = 10.0
RADIUS_CARD = 14.0
RADIUS_DRAWER = 20.0

# 默认 5 色（上浮）+ 展开 12 色
DEFAULT_PALETTE = ["#16181D", "#2F6BFF", "#E5484D", "#2FBF71", "#F5A623"]
FULL_PALETTE = [
    "#16181D",  # 黑
    "#5A5A66",  # 灰
    "#2F6BFF",  # 蓝
    "#00A6A6",  # 青
    "#2FBF71",  # 绿
    "#F5A623",  # 橙
    "#E5484D",  # 红
    "#E8457A",  # 玫红
    "#9B5DE5",  # 紫
    "#F15BB5",  # 粉
    "#8B5A2B",  # 棕
    "#FFFFFF",  # 白
]


def _srgb_linear(c: float) -> float:
    """sRGB → 线性光值（对比度计算用）。"""
    c = c / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def _relative_luminance(rgb: Tuple[int, int, int]) -> float:
    """相对亮度（WCAG 2.x）。"""
    r, g, b = rgb
    return 0.2126 * _srgb_linear(r) + 0.7152 * _srgb_linear(g) + 0.0722 * _srgb_linear(b)


def hex_to_rgb(color: str) -> Tuple[int, int, int]:
    """#RRGGBB → (r, g, b)。容错：非法值返回黑。"""
    c = color.lstrip("#")
    if len(c) != 6:
        return (0, 0, 0)
    try:
        return (int(c[0:2], 16), int(c[2:4], 16), int(c[4:6], 16))
    except ValueError:
        return (0, 0, 0)


def contrast_ratio(fg: str, bg: str) -> float:
    """前景/背景对比度（WCAG），范围 1–21。"""
    l1 = _relative_luminance(hex_to_rgb(fg))
    l2 = _relative_luminance(hex_to_rgb(bg))
    lo, hi = min(l1, l2), max(l1, l2)
    return (hi + 0.05) / (lo + 0.05)


def ink_contrast_ok(ink: str, paper: str) -> bool:
    """墨与纸对比度是否 ≥ 12:1（三级阶梯最高层）。"""
    return contrast_ratio(ink, paper) >= INK_MIN_CONTRAST


def tool_contrast_ok(tool: str, paper: str) -> bool:
    """中性工具（面/描边）与纸对比度是否 ≤ 3:1（工具不抢眼）。

    注意：主色/危险色是「功能强调色」，不受此上限约束——
    它们按 accent_contrast_ok 要求 ≥ 3:1 以保证交互可辨识。
    这是对方案文档「工具 ≤ 3:1」的修正：该上限仅约束中性工具色，
    否则主色按钮（#2F6BFF 对比度 4.42）将违反自身「可辨识」要求。
    """
    return contrast_ratio(tool, paper) <= TOOL_MAX_CONTRAST


def accent_contrast_ok(accent: str, paper: str) -> bool:
    """功能强调色（主色/危险色）与纸对比度是否 ≥ 3:1（可辨识下限）。"""
    return contrast_ratio(accent, paper) >= ACCENT_MIN_CONTRAST


def paper_area_ok(paper_area_ratio: float) -> bool:
    """纸面积占比是否 ≥ 70%（画布基准）。"""
    return paper_area_ratio >= PAPER_MIN_AREA


@dataclass
class ContrastVerdict:
    """三级对比度阶梯校验结果。"""
    ink_ok: bool
    tool_ok: bool
    accent_ok: bool
    paper_ok: bool

    @property
    def all_ok(self) -> bool:
        return self.ink_ok and self.tool_ok and self.accent_ok and self.paper_ok


def validate_contrast(ink: str, tool: str, accent: str, paper: str,
                      paper_area_ratio: float) -> ContrastVerdict:
    """校验三级对比度阶梯是否达标。

    - ink：墨色（≥ 12:1）
    - tool：中性工具色（≤ 3:1）
    - accent：功能强调色（≥ 3:1，可辨识下限）
    - paper：纸色 + 面积占比（≥ 70%）
    """
    return ContrastVerdict(
        ink_ok=ink_contrast_ok(ink, paper),
        tool_ok=tool_contrast_ok(tool, paper),
        accent_ok=accent_contrast_ok(accent, paper),
        paper_ok=paper_area_ok(paper_area_ratio),
    )


def theme_colors(dark: bool) -> dict:
    """按深浅色模式返回主题令牌。已写笔迹颜色在主题切换时不变。"""
    if dark:
        return {
            "paper": PAPER_DARK,
            "ink": INK_DARK,
            "surface": SURFACE_DARK,
            "primary": PRIMARY_DARK,
            "danger": DANGER_DARK,
        }
    return {
        "paper": PAPER_LIGHT,
        "ink": INK_LIGHT,
        "surface": SURFACE_LIGHT,
        "primary": PRIMARY_LIGHT,
        "danger": DANGER_LIGHT,
    }
