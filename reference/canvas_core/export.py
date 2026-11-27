"""页面导出：格式、尺寸、DPI、分享图倍率（M2-4 前端导出渲染纯计算部分）。

对应《后端业务处理设计文档》第八节反向调用与 M2-4 issue：
  - PDF：离屏逐页渲染，笔迹以矢量路径输出，300dpi 等效
  - PNG：tile 合成后整页输出，可选透明背景
  - 分享图：视口区域截图，按 2x 输出
  - 无限画布导出以内容包围盒为裁切边界，不含空白

本模块为「导出参数计算」的纯计算部分，不含真实 PDF/PNG 编码：
  - ExportFormat 枚举（契约 3.2）
  - 页面尺寸（mm）→ 导出像素（按 dpi）
  - 分享图 2x 倍率换算
  - 无限画布裁切复用 bounds.export_crop（不含空白）

真实 PDF 矢量编码 / PNG 光栅化由前端渲染层（PDFKit / PdfDocument）执行，
本模块只提供尺寸与裁切计算。

约束（D3/D5）：不 import UI、不 import 数据库驱动，纯计算。
"""
from __future__ import annotations

from enum import Enum
from typing import Optional, Tuple

# 点/毫米换算（1 pt = 1/72 inch，1 inch = 25.4 mm）
PT_PER_INCH = 72.0
MM_PER_INCH = 25.4


class ExportFormat(Enum):
    """导出格式（契约 3.2 ExportFormat）。"""
    PDF = "pdf"
    PNG = "png"
    IMAGE = "image"      # 分享图


# PDF 等效 dpi（M2-4：300dpi）
PDF_DPI = 300.0

# 分享图输出倍率（M2-4：2x）
SHARE_SCALE = 2.0


def mm_to_points(mm: float) -> float:
    """毫米 → 点（pt）。"""
    return mm / MM_PER_INCH * PT_PER_INCH


def points_to_mm(pt: float) -> float:
    """点 → 毫米。"""
    return pt / PT_PER_INCH * MM_PER_INCH


def export_pixel_size(width_mm: float, height_mm: float,
                      dpi: float = PDF_DPI) -> Tuple[int, int]:
    """页面物理尺寸（mm）→ 导出像素尺寸（按 dpi）。

    300dpi A4（210×297mm）→ 2480×3508（round half away from zero）。
    """
    from .point import round_coord
    w = round_coord(width_mm / MM_PER_INCH * dpi)
    h = round_coord(height_mm / MM_PER_INCH * dpi)
    return (int(w), int(h))


def share_pixel_size(screen_w: int, screen_h: int,
                     scale: float = SHARE_SCALE) -> Tuple[int, int]:
    """分享图：视口区域截图按 2x 输出（M2-4）。"""
    return (int(screen_w * scale), int(screen_h * scale))


def is_vector_format(fmt: ExportFormat) -> bool:
    """是否矢量导出（PDF 走矢量路径，PNG/分享图走光栅）。"""
    return fmt == ExportFormat.PDF


def supports_transparent_background(fmt: ExportFormat) -> bool:
    """是否支持透明背景（PNG 支持，PDF/分享图不支持）。"""
    return fmt == ExportFormat.PNG
