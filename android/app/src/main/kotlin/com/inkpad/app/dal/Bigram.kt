// 砚 Inkpad · 中文 bigram 切分（FTS5 检索预处理）
//
// 与 Python canvas_core/dal/bigram.py 对齐（issue IKYLC8）：
//   - FTS5 unicode61 对中文整句不分词，trigram 又要求 ≥3 字符，
//     导致 2 字中文子串（最常见检索单位）失效；
//   - 方案：DAL 层在写 FTS / 查询前对中文做相邻 2 字切分，
//     保持 FTS5 unicode61 分词器与 schema 表结构不变，三端一致零依赖。

package com.inkpad.app.dal

object Bigram {
    private fun isCjk(ch: Char): Boolean = ch in '\u4e00'..'\u9fff'
    private fun isAsciiAlnum(ch: Char): Boolean = ch.code in 0..127 && ch.isLetterOrDigit()

    /** 将文本切分为 FTS 可检索的 token 串（空格连接）。入库与查询共用。 */
    fun tokenize(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder()
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            when {
                isCjk(ch) -> {
                    // 连续中文段
                    var j = i
                    while (j < n && isCjk(text[j])) j++
                    val seg = text.substring(i, j)
                    if (seg.length == 1) {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append(seg)
                    } else {
                        for (k in 0 until seg.length - 1) {
                            if (sb.isNotEmpty()) sb.append(' ')
                            sb.append(seg[k]).append(seg[k + 1])
                        }
                    }
                    i = j
                }
                isAsciiAlnum(ch) -> {
                    // ASCII 字母数字：累积为一个词
                    var j = i
                    while (j < n && isAsciiAlnum(text[j])) j++
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(text.substring(i, j))
                    i = j
                }
                else -> i++ // 分隔符丢弃
            }
        }
        return sb.toString()
    }
}
