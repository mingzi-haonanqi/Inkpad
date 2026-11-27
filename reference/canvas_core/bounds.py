"""内容包围盒动态增长（前端 7.8 无限画布 R16）。

无限画布的核心：单页逻辑无边界，书写接近视口边缘时自动扩展可写区域，
以「内容包围盒」动态增长表达，但坐标保持绝对定位（不因扩写而漂移）。

导出以内容包围盒为裁切边界，不含空白。
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import List, Optional, Tuple

from .point import COORD_MAX, COORD_MIN, clamp_coord, round_coord
from .viewport import Viewport


@dataclass
class ContentBounds:
    """内容包围盒（页面坐标，定点整数）。

    min_x/min_y/max_x/max_y 为当前所有内容的最小外接矩形。
    初始为空（None 表示无内容）。
    """
    min_x: int = 0
    min_y: int = 0
    max_x: int = 0
    max_y: int = 0
    has_content: bool = False

    def include(self, x: int, y: int) -> None:
        """纳入一个点，扩展包围盒。"""
        if not self.has_content:
            self.min_x = self.max_x = x
            self.min_y = self.max_y = y
            self.has_content = True
            return
        self.min_x = min(self.min_x, x)
        self.min_y = min(self.min_y, y)
        self.max_x = max(self.max_x, x)
        self.max_y = max(self.max_y, y)

    def include_points(self, points: List[Tuple[int, int]]) -> None:
        for x, y in points:
            self.include(x, y)

    def width(self) -> int:
        return 0 if not self.has_content else self.max_x - self.min_x + 1

    def height(self) -> int:
        return 0 if not self.has_content else self.max_y - self.min_y + 1


# 扩写阈值：书写点距视口边缘小于此比例（0–1）时触发扩写。
# 对应「书写接近视口边缘时自动扩展可写区域」。
EDGE_EXPAND_RATIO = 0.12


def should_expand(point_x: int, point_y: int, viewport: Viewport,
                  screen_w: int, screen_h: int) -> bool:
    """判断书写点是否接近视口边缘，需要触发扩写。

    把书写点换算到屏幕坐标，若落在视口边缘的比例带内（EDGE_EXPAND_RATIO），
    视为接近边缘。扩写只影响「可写区域」的视觉提示，不改变坐标体系。
    """
    sx, sy = viewport.page_to_screen(point_x, point_y)
    left = screen_w * EDGE_EXPAND_RATIO
    right = screen_w * (1.0 - EDGE_EXPAND_RATIO)
    top = screen_h * EDGE_EXPAND_RATIO
    bottom = screen_h * (1.0 - EDGE_EXPAND_RATIO)
    return sx < left or sx > right or sy < top or sy > bottom


def export_crop(bounds: ContentBounds, margin_px: int = 16) -> Optional[Tuple[int, int, int, int]]:
    """导出裁切边界：内容包围盒 + 留白，不含空白。

    返回 (x, y, width, height) 页面坐标；无内容返回 None。
    margin_px 为导出留白（页面坐标单位）。
    """
    if not bounds.has_content:
        return None
    x = clamp_coord(bounds.min_x - margin_px)
    y = clamp_coord(bounds.min_y - margin_px)
    w = clamp_coord(bounds.width() + 2 * margin_px)
    h = clamp_coord(bounds.height() + 2 * margin_px)
    return (x, y, w, h)
