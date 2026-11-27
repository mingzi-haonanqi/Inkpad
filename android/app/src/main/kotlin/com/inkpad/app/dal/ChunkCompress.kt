// 砚 Inkpad · 块压缩/解压（zstd，落库层）
//
// 与 Python canvas_core/dal/compress.py 对齐：
//   - etag = sha256(压缩前 data)，压缩只是落库传输格式；
//   - 压缩级别 3。

package com.inkpad.app.dal

import com.github.luben.zstd.Zstd

object ChunkCompress {
    const val LEVEL = 3

    fun compress(data: ByteArray): ByteArray = Zstd.compress(data, LEVEL)

    fun decompress(data: ByteArray): ByteArray =
        Zstd.decompress(data, data.size.toLong().let { it * 4 + 1024 }.toInt())
}
