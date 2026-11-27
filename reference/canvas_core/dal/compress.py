"""块压缩/解压（zstd，落库层）。

对应 schema.sql 注释「stroke_chunk.data = zstd(protobuf RepeatedStroke)」。
本层把 storage 纯计算产出的紧凑二进制 data 压成 zstd 字节流落库，
读回时解压还原。

一致性要点：
  - etag = sha256(压缩前 data)，与 M2 已锁定的语义一致；
  - 压缩只是「落库传输格式」，不影响三端 etag 对齐；
  - 未安装 zstd 时回退 zlib（仍无损，etag 不变，仅压缩率略降）。
"""
from __future__ import annotations

import zlib

try:
    import zstandard as _zstd  # type: ignore

    _HAS_ZSTD = True
except Exception:  # pragma: no cover - 环境缺依赖
    _zstd = None
    _HAS_ZSTD = False

# 块压缩级别：兼顾速度与体积
_ZSTD_LEVEL = 3


def compress(data: bytes) -> bytes:
    """压缩块内容。zstd 优先，回退 zlib。"""
    if _HAS_ZSTD:
        return _zstd.ZstdCompressor(level=_ZSTD_LEVEL).compress(data)
    return zlib.compress(data, level=6)


def decompress(data: bytes) -> bytes:
    """解压块内容。zstd 优先，回退 zlib。"""
    if _HAS_ZSTD:
        return _zstd.ZstdDecompressor().decompress(data)
    return zlib.decompress(data)


def codec_name() -> str:
    """当前生效的压缩 codec，供测试/诊断确认三端对齐。"""
    return "zstd" if _HAS_ZSTD else "zlib"
