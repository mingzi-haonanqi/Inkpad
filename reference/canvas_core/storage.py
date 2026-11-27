"""笔迹存储：序列化、分块、etag（M2-1 数据层纯计算部分）。

对应《后端业务处理设计文档》第三节（表结构）与第四节（笔迹存储）：
  - stroke_chunk 表：32 笔/块，data = zstd(protobuf RepeatedStroke)
  - etag = sha256(data)，用于备份比对与去重
  - 分块粒度 32 笔，按写入顺序追加，最后一页不足 32 笔也单独成块

本模块为「数据层对象化编码」的纯计算部分，与 protobuf/zstd 真实库解耦：
  - 序列化采用紧凑二进制（大端字段 + 变长点缓冲），语义等价于契约的
    Stroke.proto 消息 + PointBuffer，供三端在无 protobuf 依赖环境下
    对齐编码一致性与 etag 校验逻辑。
  - 压缩仅做「接口位」占位：分块函数返回编码字节与 etag，zstd 由
    业务层真实依赖（zstd-jni / libzstd）在落盘时施加，本模块不内置压缩器。
  - etag 用 sha256（标准库 hashlib），与契约「块内容 sha256」一致。

约束（D3/D5）：本模块不 import UI、不 import 数据库驱动，纯计算。
"""
from __future__ import annotations

import hashlib
import struct
from dataclasses import dataclass, field
from typing import List, Optional, Tuple

from .point import Point, pack as pack_points, unpack as unpack_points
from .stroke import Stroke

# 分块粒度：32 笔/块（后端 4.2）
STROKES_PER_CHUNK = 32

# 单次传输块：≤ 512 笔（契约 2.5）
STROKES_PER_TRANSFER_CHUNK = 512

# 笔迹工具枚举 → 编码 id（紧凑，1 字节）
_TOOL_IDS = {
    "pen": 1,
    "pencil": 2,
    "highlighter": 3,
    "laser": 4,
    "eraser": 5,
}
_TOOL_BY_ID = {v: k for k, v in _TOOL_IDS.items()}


def tool_id(tool: str) -> int:
    """工具枚举 → 紧凑 id（未知回落 pen=1）。"""
    return _TOOL_IDS.get(tool, 1)


def tool_name(tool_id: int) -> str:
    """紧凑 id → 工具枚举（未知回落 pen）。"""
    return _TOOL_BY_ID.get(tool_id, "pen")


# 颜色 #RRGGBBAA → 4 字节 RGBA 整数
def _color_to_int(color: str) -> int:
    s = (color or "#000000FF").lstrip("#")
    if len(s) == 6:
        s += "FF"
    if len(s) != 8:
        return 0x000000FF
    try:
        return int(s, 16)
    except ValueError:
        return 0x000000FF


def _int_to_color(v: int) -> str:
    return f"#{v:08X}"


def encode_stroke(s: Stroke) -> bytes:
    """单条笔迹编码为紧凑二进制（等价 Stroke.proto + PointBuffer）。

    布局（大端）：
      id_len(uint8) + id(utf8) + tool(uint8) + color(uint32) +
      base_width_mm(float32) + created_at(int64) +
      point_count(uint16) + point_buffer(每点 8 字节)
    """
    raw_id = s.id.encode("utf-8")
    body = bytearray()
    body += struct.pack(">B", len(raw_id))
    body += raw_id
    body += struct.pack(">B", tool_id(s.tool))
    body += struct.pack(">I", _color_to_int(s.color))
    body += struct.pack(">f", s.base_width_mm)
    body += struct.pack(">q", s.created_at)
    pts = pack_points(s.points)
    body += struct.pack(">H", len(s.points))
    body += pts
    return bytes(body)


def decode_stroke(data: bytes) -> Stroke:
    """从紧凑二进制解码单条笔迹。"""
    if len(data) < 1:
        raise ValueError("空笔迹数据")
    pos = 0
    id_len = data[pos]
    pos += 1
    raw_id = data[pos:pos + id_len]
    pos += id_len
    tool = tool_name(data[pos])
    pos += 1
    color = _int_to_color(struct.unpack_from(">I", data, pos)[0])
    pos += 4
    base_width = struct.unpack_from(">f", data, pos)[0]
    pos += 4
    created_at = struct.unpack_from(">q", data, pos)[0]
    pos += 8
    count = struct.unpack_from(">H", data, pos)[0]
    pos += 2
    pts = unpack_points(data[pos:pos + count * 8])
    return Stroke(
        id=raw_id.decode("utf-8"),
        tool=tool,
        color=color,
        base_width_mm=base_width,
        points=pts,
        created_at=created_at,
    )


@dataclass
class StrokeChunk:
    """一个存储分块（stroke_chunk 表的一行，不含压缩后的 data 本身）。

    page_id   : 所属页
    chunk_no  : 块序号（从 0 递增）
    stroke_ids: 块内笔迹 id（按写入顺序）
    data      : 编码后（尚未 zstd）的块内容
    etag      : sha256(data)
    """
    page_id: str
    chunk_no: int
    stroke_ids: List[str]
    data: bytes
    etag: str


def sha256_hex(data: bytes) -> str:
    """块内容 sha256（契约 4.2 etag）。"""
    return hashlib.sha256(data).hexdigest()


def chunk_strokes(page_id: str, strokes: List[Stroke]) -> List[StrokeChunk]:
    """按 32 笔/块将一页笔迹切成存储块（后端 4.2）。

    最后一页不足 32 笔也单独成块；块不跨页。
    """
    chunks: List[StrokeChunk] = []
    for i in range(0, len(strokes), STROKES_PER_CHUNK):
        batch = strokes[i:i + STROKES_PER_CHUNK]
        data = b"".join(encode_stroke(s) for s in batch)
        chunks.append(StrokeChunk(
            page_id=page_id,
            chunk_no=i // STROKES_PER_CHUNK,
            stroke_ids=[s.id for s in batch],
            data=data,
            etag=sha256_hex(data),
        ))
    return chunks


def chunk_count(stroke_count: int, per_chunk: int = STROKES_PER_CHUNK) -> int:
    """存储块数 = ceil(strokeCount / 32)。"""
    if stroke_count <= 0:
        return 0
    return (stroke_count + per_chunk - 1) // per_chunk


def transfer_chunk_count(stroke_count: int,
                         per_chunk: int = STROKES_PER_TRANSFER_CHUNK) -> int:
    """传输块数 = ceil(strokeCount / 512)（契约 PageContentDTO.chunkCount）。"""
    if stroke_count <= 0:
        return 0
    return (stroke_count + per_chunk - 1) // per_chunk


@dataclass
class ChunkIndex:
    """stroke_chunk 的「块序号 → 笔迹」映射，供读取分块惰性解压（后端 4.4）。"""
    page_id: str
    chunks: List[StrokeChunk] = field(default_factory=list)

    @property
    def stroke_count(self) -> int:
        return sum(len(c.stroke_ids) for c in self.chunks)

    def chunk(self, chunk_no: int) -> Optional[StrokeChunk]:
        for c in self.chunks:
            if c.chunk_no == chunk_no:
                return c
        return None

    def strokes_in_chunk(self, chunk_no: int) -> List[str]:
        """块内笔迹 id（用于 loadStrokes 分块读取）。"""
        c = self.chunk(chunk_no)
        return c.stroke_ids if c else []


def serialize_chunks(chunks: List[StrokeChunk]) -> bytes:
    """将一页所有块编码为整体字节流（供存储层写入文件/表前压缩）。

    布局：chunk_count(uint16) + 逐块 [chunk_no(uint16) + id_count(uint16) +
          id_len(uint8)+id ... + data_len(uint32) + data]
    """
    out = bytearray()
    out += struct.pack(">H", len(chunks))
    for c in chunks:
        out += struct.pack(">H", c.chunk_no)
        out += struct.pack(">H", len(c.stroke_ids))
        for sid in c.stroke_ids:
            raw = sid.encode("utf-8")
            out += struct.pack(">B", len(raw))
            out += raw
        out += struct.pack(">I", len(c.data))
        out += c.data
    return bytes(out)


def deserialize_chunks(page_id: str, data: bytes) -> List[StrokeChunk]:
    """从 serialize_chunks 的整体字节流还原块列表。"""
    chunks: List[StrokeChunk] = []
    pos = 0
    count = struct.unpack_from(">H", data, pos)[0]
    pos += 2
    for _ in range(count):
        chunk_no = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        id_count = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        ids: List[str] = []
        for _ in range(id_count):
            l = data[pos]
            pos += 1
            ids.append(data[pos:pos + l].decode("utf-8"))
            pos += l
        data_len = struct.unpack_from(">I", data, pos)[0]
        pos += 4
        block = data[pos:pos + data_len]
        pos += data_len
        chunks.append(StrokeChunk(
            page_id=page_id, chunk_no=chunk_no, stroke_ids=ids,
            data=block, etag=sha256_hex(block),
        ))
    return chunks


def decode_strokes(data: bytes) -> List[Stroke]:
    """从一块的紧凑二进制解码为笔迹列表（按偏移逐条消费）。

    块内每条笔迹是自描述前缀（id_len 开头），无显式条数，故顺序解到
    字节耗尽为止。与 chunk_strokes 的 b"".join(encode_stroke(...)) 布局
    严格互逆，供存储层解压后还原。
    """
    strokes: List[Stroke] = []
    pos = 0
    n = len(data)
    while pos < n:
        s = decode_stroke(data[pos:])
        if s is None:
            raise ValueError(f"笔迹解码失败（offset={pos}）")
        strokes.append(s)
        pos += _stroke_encoded_len(s)
    return strokes


def _stroke_encoded_len(s: Stroke) -> int:
    """单条笔迹编码后的字节长度（与 encode_stroke 布局一致）。"""
    id_len = len(s.id.encode("utf-8"))
    # id_len(1) + id + tool(1) + color(4) + width(4) + ts(8) + count(2) + points(8*n)
    return 1 + id_len + 1 + 4 + 4 + 8 + 2 + len(s.points) * 8


def verify_etag(chunk: StrokeChunk) -> bool:
    """校验块内容未被篡改（还原校验步骤 3 的块级版本）。"""
    return chunk.etag == sha256_hex(chunk.data)


def base_etag(etags: List[str]) -> str:
    """库整体版本指纹（manifest.base_etag，后端 5.1）。

    对所有块 etag 排序后拼接再 sha256，得到与顺序无关的库指纹。
    """
    return sha256_hex("".join(sorted(etags)).encode("utf-8"))
