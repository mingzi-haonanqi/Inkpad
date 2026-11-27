// 砚 Inkpad · 中文 bigram 切分（FTS5 检索预处理）
//
// 与 Python canvas_core/dal/bigram.py、Kotlin Bigram.kt 对齐（issue IKYLC8）：
//   - FTS5 unicode61 对中文整句不分词，trigram 又要求 ≥3 字符，
//     导致 2 字中文子串（最常见检索单位）失效；
//   - 方案：DAL 层在写 FTS / 查询前对中文做相邻 2 字切分，
//     保持 FTS5 unicode61 分词器与 schema 表结构不变，三端一致零依赖。

import Foundation

enum Bigram {
    private static func isCjk(_ ch: Character) -> Bool {
        guard let scalar = ch.unicodeScalars.first else { return false }
        return scalar.value >= 0x4E00 && scalar.value <= 0x9FFF
    }

    private static func isAsciiAlnum(_ ch: Character) -> Bool {
        guard let scalar = ch.unicodeScalars.first else { return false }
        return scalar.value < 128 && (scalar.value >= 48 && scalar.value <= 57 ||
            scalar.value >= 65 && scalar.value <= 90 || scalar.value >= 97 && scalar.value <= 122)
    }

    /// 将文本切分为 FTS 可检索的 token 串（空格连接）。入库与查询共用。
    static func tokenize(_ text: String) -> String {
        let chars = Array(text)
        var tokens: [String] = []
        var i = 0
        let n = chars.count
        while i < n {
            let ch = chars[i]
            if isCjk(ch) {
                var j = i
                while j < n && isCjk(chars[j]) { j += 1 }
                let seg = String(chars[i..<j])
                if seg.count == 1 {
                    tokens.append(seg)
                } else {
                    let segChars = Array(seg)
                    for k in 0..<(segChars.count - 1) {
                        tokens.append(String(segChars[k]) + String(segChars[k + 1]))
                    }
                }
                i = j
            } else if isAsciiAlnum(ch) {
                var j = i
                while j < n && isAsciiAlnum(chars[j]) { j += 1 }
                tokens.append(String(chars[i..<j]))
                i = j
            } else {
                i += 1
            }
        }
        return tokens.joined(separator: " ")
    }
}
