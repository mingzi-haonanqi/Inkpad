// 砚 Inkpad · ULID 主键生成器（26 位，可排序，含时间前缀）
//
// 与 Python canvas_core/dal/ulid.py 对齐：
//   前 10 字节 = 48bit 毫秒时间戳（大端）+ 后 16 字节 = 80bit 随机，
//   Crockford Base32（排除 I L O U）编码 26 字符。

package com.inkpad.app.dal

import java.security.SecureRandom

object Ulid {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val random = SecureRandom()

    fun new(timestampMs: Long = System.currentTimeMillis()): String {
        val sb = StringBuilder(26)
        // 48bit 时间戳 → 前 10 字符
        var ts = timestampMs
        for (i in 0 until 10) {
            sb.append(ALPHABET[(ts and 0x1F).toInt()])
            ts = ts shr 5
        }
        // 80bit 随机 → 后 16 字符
        for (i in 0 until 16) {
            sb.append(ALPHABET[random.nextInt(32)])
        }
        return sb.toString()
    }
}
