"""ULID 主键生成器（26 位，可排序，含时间前缀）。

对应 schema.sql 注释「主键 ULID（26 位，可排序，含时间前缀）」。

规范（ulid spec）：
  - 前 10 字节 = 48bit 毫秒时间戳（大端），保证字典序 == 时间序；
  - 后 16 字节 = 80bit 随机，同毫秒内靠随机避免碰撞；
  - Crockford Base32（0-9 A-Z，排除 I L O U）编码为 26 字符。

本实现用标准库 time + secrets，无外部依赖，供三端参照实现同一算法。
"""
from __future__ import annotations

import time
import secrets

# Crockford Base32 字母表（排除 I L O U，避免与 1/0 混淆）
_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"


def _encode(n: int) -> str:
    """将整数按 Crockford Base32 编码（低位在前）。"""
    chars = []
    for _ in range(16):
        chars.append(_ALPHABET[n & 0x1F])
        n >>= 5
    return "".join(chars)


def new_ulid(timestamp_ms: int | None = None) -> str:
    """生成一个新的 ULID 字符串。

    timestamp_ms: 毫秒时间戳；缺省用当前时间。传入固定值便于测试确定性。
    """
    ts = int(timestamp_ms if timestamp_ms is not None else time.time() * 1000)
    # 48bit 时间戳（大端 6 字节）
    time_part = _encode(ts)
    # 80bit 随机（crypto 安全）
    rand_part = _encode(secrets.randbits(80))
    return time_part + rand_part


def ulid_time(ulid: str) -> int:
    """从 ULID 反解毫秒时间戳（仅用于调试/排序校验）。"""
    n = 0
    for ch in ulid[:10]:
        n = (n << 5) | _ALPHABET.index(ch)
    return n
