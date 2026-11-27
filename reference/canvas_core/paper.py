"""纸张模板参数表（前端 7.8，R18）。

纸张作为页面背景渲染（背景层直接采样，见渲染管线 4.5）。
切换纸张仅改变背景模板，不改动已有笔迹坐标与页面尺寸。

PaperTemplate 枚举（契约 3.2）：
  blank / lined / grid / draft / dots

本模块定义每种模板的渲染参数（线间距 mm、线宽 mm、线颜色、方格/点阵布局），
供三端背景层采样；不含 UI 绘制代码，不参与笔迹导出（可选保留）。
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import Tuple


class PaperTemplate(Enum):
    """纸张模板（契约 3.2 PaperTemplate）。"""
    BLANK = "blank"    # 空白
    LINED = "lined"    # 直线纸：标准横线
    GRID = "grid"      # 方格纸：等距方格（横竖线交叉）
    DRAFT = "draft"    # 草稿纸：淡色横线
    DOTS = "dots"      # 点阵

    @staticmethod
    def parse(value: str) -> "PaperTemplate":
        """从字符串解析，未知取值回落 blank（契约 3.2 默认分支）。"""
        for t in PaperTemplate:
            if t.value == value:
                return t
        return PaperTemplate.BLANK


# 默认纸张（新建页面回落 blank）
DEFAULT_TEMPLATE = PaperTemplate.BLANK


@dataclass(frozen=True)
class PaperSpec:
    """单个纸张模板的渲染参数。

    spacing_mm：线/方格/点阵间距（毫米，页面物理坐标）。
    line_width_mm：线宽（毫米）。
    color：线颜色 #RRGGBBAA。
    draw_vertical：是否绘制竖线（方格纸为 True）。
    dotted：是否点阵（点阵纸为 True，以点代替线）。
    """
    spacing_mm: float
    line_width_mm: float
    color: str
    draw_vertical: bool = False
    dotted: bool = False


# 各模板渲染参数（前端 7.8，R18）
_SPECS = {
    PaperTemplate.BLANK: PaperSpec(
        spacing_mm=0.0, line_width_mm=0.0, color="#00000000",
    ),
    PaperTemplate.LINED: PaperSpec(
        spacing_mm=8.0, line_width_mm=0.3, color="#335C81BF",
    ),
    PaperTemplate.GRID: PaperSpec(
        spacing_mm=5.0, line_width_mm=0.2, color="#B8C4D04D",
        draw_vertical=True,
    ),
    PaperTemplate.DRAFT: PaperSpec(
        spacing_mm=8.0, line_width_mm=0.15, color="#9AA5B14D",
    ),
    PaperTemplate.DOTS: PaperSpec(
        spacing_mm=5.0, line_width_mm=0.0, color="#8892A04D",
        dotted=True,
    ),
}


def paper_spec(template: PaperTemplate) -> PaperSpec:
    """返回模板渲染参数。"""
    return _SPECS[template]


def has_lines(template: PaperTemplate) -> bool:
    """该模板是否有可见线条（blank 无）。"""
    return template != PaperTemplate.BLANK


def is_dotted(template: PaperTemplate) -> bool:
    """是否点阵。"""
    return paper_spec(template).dotted


def is_grid(template: PaperTemplate) -> bool:
    """是否方格（含竖线）。"""
    return paper_spec(template).draw_vertical
