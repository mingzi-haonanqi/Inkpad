"""笔画模型（Stroke）与工具枚举。

对应契约 StrokeDTO：id, tool, color, baseWidthMm, bbox, points, createdAt。
tool 枚举：pen / pencil / highlighter / laser / eraser。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import List

from .point import Point

# 工具枚举（契约 3.1 StrokeDTO.tool）
PEN = "pen"
PENCIL = "pencil"
HIGHLIGHTER = "highlighter"
LASER = "laser"
ERASER = "eraser"


@dataclass
class Stroke:
    """一条笔迹。bbox 为包围盒（页面坐标）。"""
    id: str
    tool: str
    color: str  # #RRGGBBAA
    base_width_mm: float
    points: List[Point] = field(default_factory=list)
    created_at: int = 0

    @property
    def bbox(self) -> tuple:
        """返回 (x, y, w, h)。空笔画返回 (0,0,0,0)。"""
        if not self.points:
            return (0, 0, 0, 0)
        xs = [p.x for p in self.points]
        ys = [p.y for p in self.points]
        x0, x1 = min(xs), max(xs)
        y0, y1 = min(ys), max(ys)
        return (x0, y0, x1 - x0, y1 - y0)
