"""砚 Inkpad · 数据访问层（DAL，Data Access Layer）。

将 schema.sql 的 13 张表在三端真实建库、落盘、读写。本包是 Python
参考实现的落库基准，供 Android (Room) / iOS (GRDB) 对齐。

分层约定：
  - 本包只做「数据库驱动 + 表映射 + 契约仓储实现」，不 import UI；
  - 笔迹紧凑序列化 / 分块 / etag 复用 canvas_core.storage 的纯计算逻辑，
    本包不重复实现编码，只负责「压缩 → 落库 → 解压 → 校验」。
"""
from .database import Database
from . import compress

__all__ = ["Database", "compress"]
