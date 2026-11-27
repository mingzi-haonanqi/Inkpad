"""手写转字体（R12，M3-2）：识别 + 重排，低置信度不转。

对应设计 3.4「R12 手写转字体」：
- 触发：套索选中文段 → 工具栏「转字体」；绝不自动转换
- 流程：先选字体样式 → 预览 → 确认后替换
- 双态保留：转换不删除原始手写，原笔迹进入撤销栈，可随时还原
- 潦草字：置信度 < 0.55 不参与转换，提示「识别不清，无法转换」
- 边界：公式、图形、涂改痕迹不参与转换，仅转换可识别文本

本模块是纯计算层：
1. 置信度门槛判定（0.55 边界）
2. 作用域判定（哪些笔迹是「可识别文本」，哪些是公式/图形/涂改不参与）
3. 转换决策（整体是否可转、逐笔迹是否参与）

实际识别由端侧模型（iOS Vision / Android ML Kit Digital Ink）完成，
本模块提供与模型无关的判定逻辑与契约结构。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import List

# 置信度门槛（设计 3.4 R12）：< 0.55 判定为潦草，不转换
CONFIDENCE_THRESHOLD = 0.55

# 低置信提示文案（前端展示用）
LOW_CONFIDENCE_HINT = "识别不清，无法转换"


class ConvertScope(Enum):
    """笔迹可转换性分类。"""
    TEXT = "text"          # 可识别文本，参与转换
    FORMULA = "formula"    # 公式，不参与
    SHAPE = "shape"        # 图形，不参与
    SCRIBBLE = "scribble"  # 涂改痕迹，不参与


@dataclass
class StrokeRecognition:
    """单条笔迹的识别结果（模型输出）。"""
    stroke_id: str
    text: str = ""                 # 识别文本（空串表示未识别出文本）
    confidence: float = 0.0        # 平均置信度 0–1
    scope: ConvertScope = ConvertScope.TEXT


@dataclass
class ConvertDecision:
    """转换决策：整体是否可转 + 逐笔迹结果。"""
    convertible: bool               # 整体是否可转
    hint: str = ""                  # 不可转时的提示文案
    text_blocks: List[StrokeRecognition] = field(default_factory=list)
    skipped: List[StrokeRecognition] = field(default_factory=list)


def is_low_confidence(confidence: float) -> bool:
    """潦草字判定：置信度 < 0.55。"""
    return confidence < CONFIDENCE_THRESHOLD


def is_convertible_text(rec: StrokeRecognition) -> bool:
    """单条笔迹是否可转换：是文本且置信度达标。"""
    if rec.scope != ConvertScope.TEXT:
        return False
    return not is_low_confidence(rec.confidence)


def should_participate(rec: StrokeRecognition) -> bool:
    """笔迹是否参与转换（文本且置信度达标，公式/图形/涂改不参与）。"""
    return is_convertible_text(rec)


def decide_convert(recognitions: List[StrokeRecognition]) -> ConvertDecision:
    """对一组识别结果做转换决策。

    规则：
    - 所有「文本」类笔迹置信度 < 0.55 的视为潦草，跳过
    - 公式/图形/涂改一律不参与
    - 若没有任何可转换的文本，返回 convertible=False + 提示
    - 若有部分可转，返回可转部分（部分转换）
    """
    convertible: List[StrokeRecognition] = []
    skipped: List[StrokeRecognition] = []
    for rec in recognitions:
        if should_participate(rec):
            convertible.append(rec)
        else:
            skipped.append(rec)

    if not convertible:
        # 全部不可转：优先提示「识别不清」还是「无文本」
        has_text = any(r.scope == ConvertScope.TEXT for r in recognitions)
        if has_text:
            return ConvertDecision(False, LOW_CONFIDENCE_HINT, [], list(recognitions))
        return ConvertDecision(False, "", [], list(recognitions))

    return ConvertDecision(True, "", convertible, skipped)


def classify_scope(kind: str) -> ConvertScope:
    """将模型输出的类别映射到作用域枚举。"""
    return {
        "text": ConvertScope.TEXT,
        "formula": ConvertScope.FORMULA,
        "shape": ConvertScope.SHAPE,
        "scribble": ConvertScope.SCRIBBLE,
    }.get(kind, ConvertScope.TEXT)
