// 砚 Inkpad · 笔迹存储：序列化、分块、etag（M2-1 数据层纯计算部分）。
//
// 对应《后端业务处理设计文档》第三、四节：
//   - stroke_chunk 表：32 笔/块，data = zstd(protobuf RepeatedStroke)
//   - etag = sha256(data)，用于备份比对与去重
//   - 分块粒度 32 笔，按写入顺序追加，最后一页不足 32 笔也单独成块
//
// 本模块为「数据层对象化编码」的纯计算部分，与 protobuf/zstd 真实库解耦：
//   - 序列化采用紧凑二进制（大端字段 + 变长点缓冲），语义等价契约 Stroke.proto
//     消息 + PointBuffer，供三端在无 protobuf 依赖下对齐编码一致性与 etag 校验。
//   - 压缩仅做接口位占位：分块返回编码字节与 etag，zstd 由业务层真实依赖在落盘时施加。
//   - etag 用 SHA-256（java.security.MessageDigest）。
//
// 约束（D3/D5）：不 import UI、不 import 数据库驱动，纯计算。

package com.inkpad.canvas

import java.io.ByteArrayOutputStream
import java.security.MessageDigest

// MARK: - 轻量笔迹结构（CanvasCore 层，供序列化使用）

/** 一条待落盘的笔迹（与契约 StrokeDTO 对应，CanvasCore 层表达）。 */
data class InkStroke(
    val id: String,
    val tool: String,          // pen/pencil/highlighter/laser/eraser
    val color: String,          // #RRGGBBAA
    val baseWidthMm: Double,
    val points: List<CanvasPoint>,
    val createdAt: Long,        // epoch 毫秒 UTC
)

/** 一个存储分块（stroke_chunk 表的一行，不含压缩后 data 本身）。 */
data class StrokeChunk(
    val pageId: String,
    val chunkNo: Int,
    val strokeIds: List<String>,
    val data: ByteArray,
    val etag: String,
) {
    override fun equals(other: Any?): Boolean =
        other is StrokeChunk && pageId == other.pageId && chunkNo == other.chunkNo &&
            strokeIds == other.strokeIds && data.contentEquals(other.data) && etag == other.etag

    override fun hashCode(): Int =
        31 * (31 * (31 * (31 * pageId.hashCode() + chunkNo) + strokeIds.hashCode()) +
            data.contentHashCode()) + etag.hashCode()
}

object StrokeStorage {
    /** 分块粒度：32 笔/块（后端 4.2）。 */
    const val STROKES_PER_CHUNK = 32

    /** 单次传输块：≤ 512 笔（契约 2.5）。 */
    const val STROKES_PER_TRANSFER_CHUNK = 512

    private val TOOL_IDS = mapOf(
        "pen" to 1, "pencil" to 2, "highlighter" to 3, "laser" to 4, "eraser" to 5,
    )
    private val TOOL_NAMES = mapOf(
        1 to "pen", 2 to "pencil", 3 to "highlighter", 4 to "laser", 5 to "eraser",
    )

    fun toolId(tool: String): Int = TOOL_IDS[tool] ?: 1
    fun toolName(id: Int): String = TOOL_NAMES[id] ?: "pen"

    private fun colorToInt(color: String): Int {
        var s = color.trimStart('#')
        if (s.length == 6) s += "FF"
        if (s.length != 8) return 0x000000FF.toInt()
        return s.toLongOrNull(16)?.toInt() ?: 0x000000FF.toInt()
    }

    private fun intToColor(v: Int): String {
        val hex = Integer.toHexString(v).uppercase().padStart(8, '0')
        return "#$hex"
    }

    // MARK: - 点缓冲编解码（8 字节/点）

    private fun packPoints(points: List<CanvasPoint>): ByteArray {
        val out = ByteArray(points.size * 8)
        points.forEachIndexed { i, p ->
            val off = i * 8
            val x = p.x.toShort()
            val y = p.y.toShort()
            // 与 Python struct.pack("<hhBB2x") 一致：小端 int16
            out[off] = x.toByte()
            out[off + 1] = (x.toInt() shr 8).toByte()
            out[off + 2] = y.toByte()
            out[off + 3] = (y.toInt() shr 8).toByte()
            out[off + 4] = p.pressure.coerceIn(0, 255).toByte()
            out[off + 5] = p.dtMs.coerceIn(0, 255).toByte()
            out[off + 6] = 0
            out[off + 7] = 0
        }
        return out
    }

    private fun unpackPoints(data: ByteArray, offset: Int, count: Int): List<CanvasPoint> {
        val pts = ArrayList<CanvasPoint>(count)
        for (i in 0 until count) {
            val off = offset + i * 8
            // 小端 int16
            val x = (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8)
            val y = (data[off + 2].toInt() and 0xFF) or ((data[off + 3].toInt() and 0xFF) shl 8)
            val pr = data[off + 4].toInt() and 0xFF
            val dt = data[off + 5].toInt() and 0xFF
            // 将 0..65535 的无符号 int16 还原为有符号语义
            pts.add(CanvasPoint(ushortToSigned(x), ushortToSigned(y), pr, dt))
        }
        return pts
    }

    private fun ushortToSigned(v: Int): Int = if (v >= 32768) v - 65536 else v

    /** 公开：点列表 → 8 字节对齐紧凑缓冲（PointBuffer.bytes）。 */
    fun packPointBuffer(points: List<CanvasPoint>): ByteArray = packPoints(points)

    /** 公开：8 字节对齐紧凑缓冲 → 点列表（PointBuffer.bytes 还原）。 */
    fun unpackPointBuffer(bytes: ByteArray): List<CanvasPoint> =
        unpackPoints(bytes, 0, bytes.size / 8)

    // MARK: - 笔迹编解码

    /** 单条笔迹编码为紧凑二进制（等价 Stroke.proto + PointBuffer）。 */
    fun encodeStroke(s: InkStroke): ByteArray {
        val rawId = s.id.toByteArray(Charsets.UTF_8)
        val pts = packPoints(s.points)
        val out = ByteArrayOutputStream()
        out.write(rawId.size)
        out.write(rawId)
        out.write(toolId(s.tool))
        val color = colorToInt(s.color)
        out.write((color shr 24) and 0xFF)
        out.write((color shr 16) and 0xFF)
        out.write((color shr 8) and 0xFF)
        out.write(color and 0xFF)
        val wBits = java.lang.Float.floatToIntBits(s.baseWidthMm.toFloat())
        out.write((wBits shr 24) and 0xFF)
        out.write((wBits shr 16) and 0xFF)
        out.write((wBits shr 8) and 0xFF)
        out.write(wBits and 0xFF)
        val ts = s.createdAt
        for (shift in 56 downTo 0 step 8) out.write((ts shr shift).toInt() and 0xFF)
        out.write((s.points.size shr 8) and 0xFF)
        out.write(s.points.size and 0xFF)
        out.write(pts)
        return out.toByteArray()
    }

    /** 从紧凑二进制解码单条笔迹。 */
    fun decodeStroke(data: ByteArray): InkStroke? {
        if (data.isEmpty()) return null
        var pos = 0
        val idLen = data[pos].toInt() and 0xFF; pos++
        if (pos + idLen > data.size) return null
        val id = String(data, pos, idLen, Charsets.UTF_8); pos += idLen
        val tool = toolName(data[pos].toInt() and 0xFF); pos++
        var color = 0
        for (i in 0 until 4) { color = (color shl 8) or (data[pos + i].toInt() and 0xFF) }
        pos += 4
        var wBits = 0
        for (i in 0 until 4) { wBits = (wBits shl 8) or (data[pos + i].toInt() and 0xFF) }
        val w = java.lang.Float.intBitsToFloat(wBits).toDouble()
        pos += 4
        var ts = 0L
        for (i in 0 until 8) { ts = (ts shl 8) or (data[pos + i].toLong() and 0xFF) }
        pos += 8
        val count = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
        pos += 2
        val pts = unpackPoints(data, pos, count)
        return InkStroke(id, tool, intToColor(color), w, pts, ts)
    }

    /** 从一块的紧凑二进制解码为笔迹列表（按偏移逐条消费，与 Python decode_strokes 对齐）。 */
    fun decodeStrokes(data: ByteArray): List<InkStroke> {
        val strokes = ArrayList<InkStroke>()
        var pos = 0
        while (pos < data.size) {
            val s = decodeStroke(data.copyOfRange(pos, data.size)) ?: break
            strokes.add(s)
            pos += encodedLen(s)
        }
        return strokes
    }

    private fun encodedLen(s: InkStroke): Int {
        val idLen = s.id.toByteArray(Charsets.UTF_8).size
        return 1 + idLen + 1 + 4 + 4 + 8 + 2 + s.points.size * 8
    }

    // MARK: - etag

    /** 块内容 SHA-256（契约 4.2 etag）。 */
    fun sha256Hex(data: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(data)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val hex = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[hex shr 4])
            sb.append("0123456789abcdef"[hex and 0x0F])
        }
        return sb.toString()
    }

    // MARK: - 分块

    /** 按 32 笔/块将一页笔迹切成存储块。 */
    fun chunkStrokes(pageId: String, strokes: List<InkStroke>): List<StrokeChunk> {
        val chunks = ArrayList<StrokeChunk>()
        var i = 0
        while (i < strokes.size) {
            val batch = strokes.subList(i, minOf(i + STROKES_PER_CHUNK, strokes.size))
            val out = ByteArrayOutputStream()
            batch.forEach { out.write(encodeStroke(it)) }
            val data = out.toByteArray()
            chunks.add(StrokeChunk(pageId, i / STROKES_PER_CHUNK, batch.map { it.id }, data, sha256Hex(data)))
            i += STROKES_PER_CHUNK
        }
        return chunks
    }

    /** 存储块数 = ceil(strokeCount / 32)。 */
    fun chunkCount(strokeCount: Int, perChunk: Int = STROKES_PER_CHUNK): Int {
        if (strokeCount <= 0) return 0
        return (strokeCount + perChunk - 1) / perChunk
    }

    /** 传输块数 = ceil(strokeCount / 512)（契约 PageContentDTO.chunkCount）。 */
    fun transferChunkCount(strokeCount: Int, perChunk: Int = STROKES_PER_TRANSFER_CHUNK): Int {
        if (strokeCount <= 0) return 0
        return (strokeCount + perChunk - 1) / perChunk
    }

    /** 校验块内容未被篡改。 */
    fun verifyEtag(chunk: StrokeChunk): Boolean = chunk.etag == sha256Hex(chunk.data)

    /** 库整体版本指纹（manifest.base_etag），与顺序无关。 */
    fun baseEtag(etags: List<String>): String =
        sha256Hex(etags.sorted().joinToString("").toByteArray(Charsets.UTF_8))
}
