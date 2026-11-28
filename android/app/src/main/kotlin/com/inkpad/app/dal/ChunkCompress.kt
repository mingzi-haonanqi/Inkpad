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

    fun decompress(data: ByteArray): ByteArray {
        // 用帧头记录的原始大小分配目标缓冲区（笔迹坐标压缩率常达 35~120:1，
        // 不能用「压缩后 × 4 + 1024」猜测，否则必然溢出）。
        // getFrameContentSize 是 decompressedSize 的非 deprecated 替代（语义等价）。
        val size = Zstd.getFrameContentSize(data)
        if (size < 0) {
            // 帧头未知原始大小（不应出现于完整帧），回退到宽松估算
            return Zstd.decompress(data, data.size.toLong().let { it * 4 + 1024 }.toInt())
        }
        return Zstd.decompress(data, size.toInt())
    }
}
