"""视口变换（前端 6.1、7.8 无限画布）。

核心约束：
  - 页面坐标用 0–32767 定点整数，原点为页面左上，坐标独立于屏幕比例
  - 缩放与平移只改变「视图矩阵」（采样矩阵），不触发 tile 重新烘焙
  - 屏幕坐标 ↔ 页面坐标换算统一走定点，避免超远坐标下的浮点漂移
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Tuple

from .point import COORD_MAX, COORD_MIN, clamp_coord, round_coord

# 物理尺寸 → 定点坐标：A4 @300dpi 下 1mm ≈ 11.81px。
# 页面坐标量程 0–32767 定点整数，A4 纵向（297mm）映射到约 3508 定点单位。
MM_TO_PX_300DPI = 300.0 / 25.4  # ≈ 11.811 px/mm

# 缩放范围（前端 7.8 无限画布 / 手势 5.4）：下限 0.1，上限 10。
SCALE_MIN = 0.1
SCALE_MAX = 10.0


@dataclass(frozen=True)
class PageMetrics:
    """页面物理尺寸（mm）与对应定点坐标尺寸。

    页面尺寸按物理尺寸（mm）存储，渲染时按 DPI 换算为定点坐标。
    """
    width_mm: float
    height_mm: float
    dpi: float = 300.0

    @property
    def width_points(self) -> int:
        """页面宽度对应的定点坐标（0–32767 定点整数）。"""
        return clamp_coord(round_coord(self.width_mm * MM_TO_PX_300DPI))

    @property
    def height_points(self) -> int:
        return clamp_coord(round_coord(self.height_mm * MM_TO_PX_300DPI))


@dataclass(frozen=True)
class Viewport:
    """视口：描述当前可见区域在页面坐标中的位置与缩放。

    - scale：视口缩放倍率（>0），1.0 表示 1:1
    - offset_x / offset_y：视口左上角对应的页面坐标（定点整数）

    缩放与平移只改变本结构（视图矩阵），不触发 tile 重新烘焙。
    屏幕坐标换算：
        page = offset + screen / scale
        screen = (page - offset) * scale
    """
    scale: float = 1.0
    offset_x: int = 0
    offset_y: int = 0

    def clamp_scale(self, lo: float = SCALE_MIN, hi: float = SCALE_MAX) -> "Viewport":
        """缩放钳制到合理范围，避免浮点下溢/上溢。"""
        return Viewport(scale=max(lo, min(hi, self.scale)),
                        offset_x=self.offset_x, offset_y=self.offset_y)

    def screen_to_page(self, sx: float, sy: float) -> Tuple[int, int]:
        """屏幕坐标 → 页面坐标（定点整数，远离零舍入）。"""
        px = self.offset_x + sx / self.scale
        py = self.offset_y + sy / self.scale
        return clamp_coord(round_coord(px)), clamp_coord(round_coord(py))

    def page_to_screen(self, px: int, py: int) -> Tuple[float, float]:
        """页面坐标 → 屏幕坐标（浮点，仅用于显示，不落库）。"""
        return (px - self.offset_x) * self.scale, (py - self.offset_y) * self.scale

    def translate(self, dx_screen: float, dy_screen: float) -> "Viewport":
        """平移：屏幕位移换算为页面位移（除以 scale），offset 增减。

        注意：平移改变 offset（定点），位移量用定点舍入，避免累积漂移。
        """
        dpx = round_coord(dx_screen / self.scale)
        dpy = round_coord(dy_screen / self.scale)
        return Viewport(scale=self.scale,
                        offset_x=self.offset_x - dpx,
                        offset_y=self.offset_y - dpy)

    def zoom_at(self, factor: float, anchor_sx: float, anchor_sy: float) -> "Viewport":
        """以屏幕锚点为中心缩放。

        保持锚点下的页面坐标不变：缩放后 offset 调整为
            offset' = page_anchor - anchor_screen / scale'
        """
        new_scale = self.scale * factor
        # 锚点当前对应的页面坐标
        anchor_px = self.offset_x + anchor_sx / self.scale
        anchor_py = self.offset_y + anchor_sy / self.scale
        # 缩放后，锚点屏幕位置仍为 (anchor_sx, anchor_sy)，
        # 故 offset' = anchor_page - anchor_screen / new_scale
        new_off_x = clamp_coord(round_coord(anchor_px - anchor_sx / new_scale))
        new_off_y = clamp_coord(round_coord(anchor_py - anchor_sy / new_scale))
        return Viewport(scale=new_scale, offset_x=new_off_x, offset_y=new_off_y).clamp_scale()
