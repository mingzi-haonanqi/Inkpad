"""笔刷工具（前端 6.4a）：多种画笔的质感参数与行为。

笔型只影响「正在书写」的笔迹质感，切换笔型不改变已写笔迹。
激光笔为临时轨迹，约 1.5s 后淡出，不落墨、不进撤销栈、不导出。

笔型质感参数（前端 6.4a）：
  - 钢笔 pen        ：无压感（等宽）、硬边、正常混合、宽度随档位
  - 铅笔 pencil     ：有压感、软边+颗粒半透明、宽度随压力
  - 荧光笔 highlighter：无压感、硬边、multiply（亮色）/screen（暗色）、固定宽幅
  - 激光笔 laser    ：无压感、软边发光、叠加高亮、细带光晕

笔宽映射（前端 6.4）：
  width = base × (0.3 + 0.7 × pressure^γ)，γ 默认 0.7
  无压感设备以速度模拟压力（见 width.py）。
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import List

from .point import Point
from .width import width_at, widths_for_stroke


class BlendMode(Enum):
    """渲染层混合模式（前端 6.4a）。"""
    NORMAL = "normal"
    MULTIPLY = "multiply"      # 荧光笔·亮色：叠加变深，不压暗下方笔迹
    SCREEN = "screen"          # 荧光笔·暗色：提亮，不压暗下方笔迹
    ADDITIVE = "additive"      # 激光笔：叠加高亮发光


class EdgeStyle(Enum):
    """笔迹边缘质感（前端 6.4a）。"""
    HARD = "hard"              # 硬边（钢笔/荧光笔）
    SOFT = "soft"              # 软边（铅笔/激光笔）


class Tool(Enum):
    """笔型枚举（契约 3.1 StrokeDTO.tool）。"""
    PEN = "pen"
    PENCIL = "pencil"
    HIGHLIGHTER = "highlighter"
    LASER = "laser"
    ERASER = "eraser"


@dataclass(frozen=True)
class BrushSpec:
    """单种笔型的质感参数（前端 6.4a）。

    pressure_sensitive : 是否随压力调制笔宽
    fixed_width        : 是否固定宽度（不随压力、无起收笔渐入衰减）
    edge               : 硬边/软边
    blend              : 混合模式
    grain_alpha        : 颗粒半透明度（铅笔软边颗粒，0=无颗粒）
    glow_radius        : 发光光晕半径（激光笔）
    wide_band          : 荧光笔固定宽幅（毫米，覆盖在 base 之上）
    inks               : 是否落墨（进入存储与撤销栈）
    fade_out_ms        : 抬笔后淡出时长（毫秒，0=不淡出）
    """
    pressure_sensitive: bool
    fixed_width: bool
    edge: EdgeStyle
    blend: BlendMode
    grain_alpha: float = 0.0
    glow_radius: float = 0.0
    wide_band: float = 0.0
    inks: bool = True
    fade_out_ms: int = 0


# 笔型质感参数表（前端 6.4a）
BRUSH_SPECS = {
    Tool.PEN: BrushSpec(
        pressure_sensitive=False, fixed_width=False, edge=EdgeStyle.HARD,
        blend=BlendMode.NORMAL,
    ),
    Tool.PENCIL: BrushSpec(
        pressure_sensitive=True, fixed_width=False, edge=EdgeStyle.SOFT,
        blend=BlendMode.NORMAL, grain_alpha=0.35,
    ),
    Tool.HIGHLIGHTER: BrushSpec(
        pressure_sensitive=False, fixed_width=True, edge=EdgeStyle.HARD,
        blend=BlendMode.MULTIPLY, wide_band=2.0,
    ),
    Tool.LASER: BrushSpec(
        pressure_sensitive=False, fixed_width=True, edge=EdgeStyle.SOFT,
        blend=BlendMode.ADDITIVE, glow_radius=1.5, inks=False, fade_out_ms=1500,
    ),
    Tool.ERASER: BrushSpec(
        pressure_sensitive=False, fixed_width=True, edge=EdgeStyle.HARD,
        blend=BlendMode.NORMAL, inks=False,
    ),
}

# 激光笔淡出时长（前端 6.4a：约 1.5s）
LASER_FADE_MS = 1500


def brush_spec(tool: Tool) -> BrushSpec:
    """查询笔型质感参数。未知笔型回落钢笔。"""
    return BRUSH_SPECS.get(tool, BRUSH_SPECS[Tool.PEN])


def blend_mode_for(tool: Tool, color: str) -> BlendMode:
    """荧光笔按色值明暗选混合模式：亮色 multiply、暗色 screen（前端 6.4a）。"""
    if tool == Tool.HIGHLIGHTER:
        return BlendMode.MULTIPLY if is_light_color(color) else BlendMode.SCREEN
    return brush_spec(tool).blend


def is_light_color(color: str) -> bool:
    """判断 #RRGGBB 颜色是否为「亮色」（用于荧光笔混合模式选择）。

    以感知亮度（Rec.709 加权）> 128 视为亮色。
    """
    hex_part = color.lstrip("#")
    if len(hex_part) < 6:
        return True  # 无法解析时按亮色处理
    try:
        r = int(hex_part[0:2], 16)
        g = int(hex_part[2:4], 16)
        b = int(hex_part[4:6], 16)
    except ValueError:
        return True
    luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
    return luminance > 128.0


def stroke_widths(tool: Tool, base: float, points: List[Point]) -> List[float]:
    """按笔型计算整条笔画的每点宽度。

    - 钢笔/铅笔：压感调制 + 起笔 50% 渐入 + 收笔 30% 衰减
      （钢笔无压感输入时由上层以速度模拟压力，见 width.py）
    - 荧光笔/激光笔：固定宽幅（无压感、无起收笔渐入衰减）
    - 荧光笔固定宽幅覆盖：base 取 wide_band（毫米）
    """
    spec = brush_spec(tool)
    if tool == Tool.HIGHLIGHTER and spec.wide_band > 0:
        base = spec.wide_band
    return widths_for_stroke(base, points, fixed_width=spec.fixed_width)


def is_ink(tool: Tool) -> bool:
    """是否落墨：激光笔不落墨、不进撤销栈、不导出（前端 6.4a）。"""
    return brush_spec(tool).inks


def fade_out_ms(tool: Tool) -> int:
    """抬笔后淡出时长（毫秒）；激光笔约 1.5s，其余 0（不淡出）。"""
    return brush_spec(tool).fade_out_ms


def laser_alpha(elapsed_ms: float) -> float:
    """激光笔淡出透明度曲线：线性淡出，t=0 满高亮，t=1500ms 归零。

    elapsed_ms 为抬笔后经过的时间（毫秒）。超出淡出时长返回 0。
    """
    if elapsed_ms <= 0:
        return 1.0
    if elapsed_ms >= LASER_FADE_MS:
        return 0.0
    return 1.0 - elapsed_ms / LASER_FADE_MS
