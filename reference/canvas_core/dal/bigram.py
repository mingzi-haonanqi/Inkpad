"""中文 bigram 切分（FTS5 检索预处理）。

解决 FTS5 unicode61 对中文整句不分词的问题（issue IKYLC8）：
  - unicode61 按空格/标点分词，中文连续字符被当作单一 token，
    导致「泰勒」无法命中「今天学了泰勒展开」；
  - trigram 要求 ≥3 字符，2 字词（中文最常见检索单位）失效；
  - 方案：DAL 层在写 FTS / 查询前对中文做 bigram 切分（相邻 2 字一 token），
    保持 FTS5 unicode61 分词器与 schema 表结构不变，三端一致零依赖。

规则（三端对齐）：
  - 连续中文字符段（U+4E00–U+9FFF）按相邻 2 字切分；
    单字段直接保留（避免丢失单个汉字）；
  - 非中文（ASCII 字母数字）按原样保留，由 unicode61 再分词；
  - 其余字符（标点/空白/emoji 等）作为分隔符丢弃。
"""
from __future__ import annotations


def _is_cjk(ch: str) -> bool:
    return "\u4e00" <= ch <= "\u9fff"


def bigram(text: str) -> str:
    """将文本切分为 FTS 可检索的 token 串（空格连接）。

    入库与查询共用同一函数，保证「写入 token」与「查询 token」同构，
    从而 2 字中文子串可命中。
    """
    if not text:
        return ""
    tokens: list[str] = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if _is_cjk(ch):
            # 连续中文段
            j = i
            while j < n and _is_cjk(text[j]):
                j += 1
            seg = text[i:j]
            if len(seg) == 1:
                tokens.append(seg)
            else:
                for k in range(len(seg) - 1):
                    tokens.append(seg[k:k + 2])
            i = j
        elif ch.isascii() and ch.isalnum():
            # ASCII 字母数字：累积为一个词（由 unicode61 再处理）
            j = i
            while j < n and text[j].isascii() and text[j].isalnum():
                j += 1
            tokens.append(text[i:j])
            i = j
        else:
            # 分隔符（标点/空白/其它）丢弃
            i += 1
    return " ".join(tokens)
