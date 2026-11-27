"""PDF 背景与批注对齐（前端 4.5，R4/R5，P3）。

PDF 作为「纸上的印刷内容」，笔迹为「墨」。批注与印刷内容永久对齐，
缩放/分屏/切主题均不漂移。对齐靠「页面原点与 PDF 页原点重合」实现，
不做裁白边、不做重排。

关键规格（前端 4.5）：
  - 渲染分辨率：长边 2048px（等比缩放短边）
  - 缓存：当前页 + 前后各 1 页，其余释放
  - 缩放：超过 200% 时按需生成该区域高清切片
  - 对齐：页面原点与 PDF 页原点重合，坐标体系不变（0–32767 定点）

背景资源由 PageRepository.backgroundUrl(pageId) 返回本地文件 URL，
前端只负责解码与绘制，不解析 PDF 原文件、不读取备份包内部结构。
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import List, Optional, Tuple


# 渲染分辨率：长边 2048px（前端 4.5）
MAX_EDGE_PX = 2048

# 高清切片触发阈值：缩放超过 200%（前端 4.5）
HI_RES_SCALE_THRESHOLD = 2.0

# 背景缓存窗口：当前页 + 前后各 1 页（前端 4.5）
CACHE_WINDOW = 1


@dataclass(frozen=True)
class PdfPageSize:
    """PDF 页面物理尺寸（pt，PDF 坐标单位，1pt = 1/72 英寸）。"""
    width_pt: float
    height_pt: float


def render_resolution(width_pt: float, height_pt: float,
                      max_edge: int = MAX_EDGE_PX) -> Tuple[int, int]:
    """按长边 2048px 计算渲染分辨率，等比缩放短边。

    长边为 max(width, height)，短边按比例缩放，结果取整（至少 1px）。
    """
    long_edge = max(width_pt, height_pt)
    if long_edge <= 0:
        return (1, 1)
    ratio = max_edge / long_edge
    w = max(1, round(width_pt * ratio))
    h = max(1, round(height_pt * ratio))
    return (w, h)


def needs_hi_res(scale: float, threshold: float = HI_RES_SCALE_THRESHOLD) -> bool:
    """缩放是否超过 200%（需生成高清切片）。"""
    return scale > threshold


@dataclass(frozen=True)
class HiResRegion:
    """高清切片区域（页面坐标，定点整数）。"""
    x: int
    y: int
    w: int
    h: int


def hi_res_region(viewport_scale: float, page_w: int, page_h: int,
                  viewport_x: int, viewport_y: int,
                  screen_w: int, screen_h: int) -> Optional[HiResRegion]:
    """缩放超过 200% 时，计算当前视口对应的页面区域（用于高清切片）。

    视口可见区域换算到页面坐标，返回该区域作为高清切片范围；
    未超阈值返回 None（用基准分辨率即可）。
    """
    if not needs_hi_res(viewport_scale):
        return None
    # 视口左上角页面坐标 → 可见区域右下角页面坐标
    x0 = viewport_x
    y0 = viewport_y
    x1 = min(page_w, round(viewport_x + screen_w / viewport_scale))
    y1 = min(page_h, round(viewport_y + screen_h / viewport_scale))
    x0 = max(0, x0)
    y0 = max(0, y0)
    if x1 <= x0 or y1 <= y0:
        return None
    return HiResRegion(x=x0, y=y0, w=x1 - x0, h=y1 - y0)


def align_page_origin(pdf_x: float, pdf_y: float,
                      pdf_w_pt: float, pdf_h_pt: float) -> Tuple[float, float]:
    """PDF 坐标 → 归一化页面坐标（0–32767 定点）。

    页面原点与 PDF 页原点重合：PDF (0,0) 映射到页面 (0,0)，
    PDF (w,h) 映射到页面 (32767, 32767)。不做裁白边、不做重排。
    返回 (norm_x, norm_y)，归一化比例 0–1，由调用方乘 COORD_MAX。
    """
    if pdf_w_pt <= 0 or pdf_h_pt <= 0:
        return (0.0, 0.0)
    return (pdf_x / pdf_w_pt, pdf_y / pdf_h_pt)


class BackgroundCache:
    """背景页缓存窗口（当前页 + 前后各 1 页）。

    维护一个以当前页为中心的滑动窗口，超窗页释放。
    page_index 为页码（0 基），window 为单侧半径。
    """

    def __init__(self, current_page: int, window: int = CACHE_WINDOW) -> None:
        self.current_page = current_page
        self.window = window
        self._cached: set = set()

    def should_cache(self, page_index: int) -> bool:
        """该页是否在缓存窗口内。"""
        return abs(page_index - self.current_page) <= self.window

    def window_pages(self, total_pages: int) -> List[int]:
        """返回应缓存的页码列表（当前页 + 前后各 window 页，边界钳制）。"""
        lo = max(0, self.current_page - self.window)
        hi = min(total_pages - 1, self.current_page + self.window)
        return list(range(lo, hi + 1))

    def set_current(self, page_index: int) -> None:
        """切换当前页，窗口随之滑动（超窗页释放由调用方处理）。"""
        self.current_page = page_index
