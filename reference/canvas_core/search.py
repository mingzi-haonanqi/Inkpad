"""元数据检索：双通道合并、排序、置信度门槛（M2-3 数据层纯计算部分）。

对应《后端业务处理设计文档》第八节（检索）：
  - 双通道：元数据（权重 1.0，第一通道）+ 识别文本（FTS5，权重 0.8，
    低置信再乘 0.6）
  - 门槛：置信度 < 0.40 的命中不返回
  - 排序：星标 > 元数据命中 > 识别命中（按 bm25 与置信度加权）
  - 结果 ≤ 30 条，游标翻页

本模块为「检索排序与门槛」的纯计算部分，不含 SQLite FTS5 查询与 bm25 计算，
只定义：
  - SearchHit 结构与权重评分
  - 双通道结果合并与去重
  - 置信度门槛过滤
  - 最终排序规则
真实 FTS5 匹配与 bm25 分数由业务层真实依赖在运行时产出，本模块消费分数排序。

约束（D3/D5）：不 import UI、不 import 数据库驱动，纯计算。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import List, Optional

# 通道权重（后端 8.1）
METADATA_WEIGHT = 1.0
RECOGNIZED_WEIGHT = 0.8
LOW_CONFIDENCE_MULTIPLIER = 0.6

# 置信度门槛（后端 8.3）：低于此值的命中不返回
MIN_CONFIDENCE = 0.40

# 低置信度判定线（后端 7.3/8.1）
LOW_CONFIDENCE = 0.55

# 结果上限（契约 2.5）
MAX_RESULTS = 30


class HitKind(Enum):
    """命中通道（契约 SearchHitDTO.kind）。"""
    METADATA = "metadata"
    RECOGNIZED = "recognized"


@dataclass
class SearchHit:
    """一条检索命中（契约 SearchHitDTO）。"""
    page_id: str
    notebook_id: str
    notebook_title: str
    page_title: str
    kind: HitKind
    snippet: Optional[str] = None
    rect: Optional[tuple] = None          # (x, y, w, h) 归一化矩形
    score: float = 0.0
    thumb_url: Optional[str] = None
    star: bool = False
    confidence: float = 1.0               # 识别通道的平均置信度
    updated_at: int = 0

    def __hash__(self) -> int:
        return hash(self.page_id)


def recognized_score(bm25: float, confidence: float) -> float:
    """识别文本命中评分（后端 8.1）。

    权重 0.8，低置信（<0.55）再乘 0.6。bm25 越小越相关（SQLite bm25 返回负值，
    越小排序越靠前），这里取 -bm25 转为越大越相关。
    """
    w = RECOGNIZED_WEIGHT
    if confidence < LOW_CONFIDENCE:
        w *= LOW_CONFIDENCE_MULTIPLIER
    return w * (-bm25) * confidence


def is_low_confidence(confidence: float) -> bool:
    """是否低置信（<0.55），检索降权。"""
    return confidence < LOW_CONFIDENCE


def below_threshold(confidence: float) -> bool:
    """是否低于返回门槛（<0.40），直接不返回。"""
    return confidence < MIN_CONFIDENCE


def merge_hits(metadata_hits: List[SearchHit],
               recognized_hits: List[SearchHit]) -> List[SearchHit]:
    """双通道合并：元数据命中优先，识别命中过滤门槛后按 page_id 去重。

    同一 page_id 若两通道都命中，保留元数据命中（第一通道优先）。
    """
    result: List[SearchHit] = list(metadata_hits)
    seen = {h.page_id for h in result}
    for h in recognized_hits:
        if below_threshold(h.confidence):
            continue
        if h.page_id in seen:
            continue
        seen.add(h.page_id)
        result.append(h)
    return result


def sort_hits(hits: List[SearchHit]) -> List[SearchHit]:
    """最终排序：星标 > 元数据命中 > 识别命中（按 score 降序）。

    排序键：kind 权重（metadata=1, recognized=0）→ star → score 降序 → updated_at。
    """
    def key(h: SearchHit):
        kind_rank = 1 if h.kind == HitKind.METADATA else 0
        return (-kind_rank, -int(h.star), -h.score, -h.updated_at)
    return sorted(hits, key=key)


def paginate(hits: List[SearchHit], limit: int = MAX_RESULTS,
             cursor: int = 0) -> List[SearchHit]:
    """游标翻页（契约 2.3）。cursor 为已返回条数偏移。"""
    return hits[cursor:cursor + limit]
