"""插入内容（前端 7.x，R9 手势-按钮等价）。

插入三类内容：图片、PDF、文本。核心算法：
  - 文本块定位：屏幕坐标 → 页面定点坐标，fontSizeMm → 定点字号
  - 插入内容不破坏已有笔迹坐标（独立内容层，坐标体系 0–32767 不变）
  - 图片/PDF 作为背景资源（BackgroundDTO.kind=image/pdf），缩放/分屏位置不变

契约 TextBlockDTO：id / rect: RectI / text / fontSizeMm / color。
本模块定义文本块的坐标换算与布局算法，供三端渲染与契约层参照。
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Optional, Tuple

from .point import COORD_MAX, COORD_MIN, clamp_coord, round_coord
from .viewport import MM_TO_PX_300DPI


@dataclass(frozen=True)
class RectI:
    """整数包围盒（归一化坐标），对应契约 RectI。"""
    x: int
    y: int
    w: int
    h: int


@dataclass(frozen=True)
class TextBlock:
    """文本块（契约 TextBlockDTO）。"""
    id: str
    rect: RectI
    text: str
    fontSize_mm: float
    color: str


def font_size_to_points(font_size_mm: float, dpi: float = 300.0) -> int:
    """字号 mm → 定点坐标高度（0–32767）。"""
    return clamp_coord(round_coord(font_size_mm * MM_TO_PX_300DPI))


def text_block_rect(x: int, y: int, text: str, font_size_mm: float,
                    dpi: float = 300.0) -> RectI:
    """由插入锚点 + 文本 + 字号估算文本块包围盒（页面定点坐标）。

    高度取字号定点高度；宽度按每字符约 0.6 × 字号估算（中文等宽近似）。
    返回 (x, y, w, h)，坐标钳制到 0–32767。
    """
    font_pt = font_size_to_points(font_size_mm, dpi)
    char_w = max(1, round_coord(font_pt * 0.6))
    w = char_w * max(1, len(text))
    h = max(1, round_coord(font_pt * 1.2))  # 行高约 1.2 倍字号
    return RectI(
        x=clamp_coord(x),
        y=clamp_coord(y),
        w=clamp_coord(w),
        h=clamp_coord(h),
    )


def screen_to_page_anchor(sx: float, sy: float, scale: float,
                          offset_x: int, offset_y: int) -> Tuple[int, int]:
    """插入锚点（屏幕坐标）→ 页面定点坐标（与视口变换一致）。"""
    px = offset_x + sx / scale
    py = offset_y + sy / scale
    return clamp_coord(round_coord(px)), clamp_coord(round_coord(py))


def is_background_kind(kind: str) -> bool:
    """是否背景类内容（image/pdf），而非独立文本层。"""
    return kind in ("image", "pdf")
