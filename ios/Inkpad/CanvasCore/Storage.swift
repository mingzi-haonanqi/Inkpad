import Foundation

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
//   - etag 用 SHA256（CryptoKit，仅在可用时；回退见 sha256 实现）。
//
// 约束（D3/D5）：不 import UI、不 import 数据库驱动，纯计算。

// MARK: - 轻量笔迹结构（CanvasCore 层，供序列化使用）

/// 一条待落盘的笔迹（与契约 StrokeDTO 对应，CanvasCore 层表达）。
public struct InkStroke: Equatable, Sendable {
    public var id: String
    public var tool: StrokeTool
    public var color: String          // #RRGGBBAA
    public var baseWidthMm: Double
    public var points: [CanvasPoint]
    public var createdAt: Int64

    public init(id: String, tool: StrokeTool, color: String,
                baseWidthMm: Double, points: [CanvasPoint], createdAt: Int64) {
        self.id = id
        self.tool = tool
        self.color = color
        self.baseWidthMm = baseWidthMm
        self.points = points
        self.createdAt = createdAt
    }
}

/// 一个存储分块（stroke_chunk 表的一行，不含压缩后 data 本身）。
public struct StrokeChunk: Equatable, Sendable {
    public var pageId: String
    public var chunkNo: Int
    public var strokeIds: [String]
    public var data: Data
    public var etag: String

    public init(pageId: String, chunkNo: Int, strokeIds: [String], data: Data, etag: String) {
        self.pageId = pageId
        self.chunkNo = chunkNo
        self.strokeIds = strokeIds
        self.data = data
        self.etag = etag
    }
}

public enum StrokeStorage {
    /// 分块粒度：32 笔/块（后端 4.2）。
    public static let strokesPerChunk = 32

    /// 单次传输块：≤ 512 笔（契约 2.5）。
    public static let strokesPerTransferChunk = 512

    // MARK: - 工具编码

    static func toolId(_ tool: StrokeTool) -> UInt8 {
        switch tool {
        case .pen: return 1
        case .pencil: return 2
        case .highlighter: return 3
        case .laser: return 4
        case .eraser: return 5
        }
    }

    static func toolName(_ id: UInt8) -> StrokeTool {
        switch id {
        case 1: return .pen
        case 2: return .pencil
        case 3: return .highlighter
        case 4: return .laser
        case 5: return .eraser
        default: return .pen
        }
    }

    // MARK: - 颜色编解码

    static func colorToInt(_ color: String) -> UInt32 {
        var s = color.trimmingCharacters(in: CharacterSet(charactersIn: "#"))
        if s.count == 6 { s += "FF" }
        guard s.count == 8, let v = UInt32(s, radix: 16) else { return 0x0000_00FF }
        return v
    }

    static func intToColor(_ v: UInt32) -> String {
        String(format: "#%08X", v)
    }

    // MARK: - 点缓冲编解码（8 字节/点）

    static func packPoints(_ points: [CanvasPoint]) -> Data {
        var out = Data(capacity: points.count * 8)
        for p in points {
            // 与 Python struct.pack("<hhBB2x") 一致：小端 int16
            let x = Int16(clamping: Int(p.x))
            let y = Int16(clamping: Int(p.y))
            let pr = UInt8(clamping: Int(p.pressure))
            let dt = UInt8(clamping: Int(p.dtMs))
            var buf = Data()
            var xLE = x.littleEndian
            var yLE = y.littleEndian
            withUnsafeBytes(of: &xLE) { buf.append(contentsOf: $0) }
            withUnsafeBytes(of: &yLE) { buf.append(contentsOf: $0) }
            buf.append(pr)
            buf.append(dt)
            buf.append(contentsOf: [0, 0]) // 2 字节对齐填充
            out.append(buf)
        }
        return out
    }

    static func unpackPoints(_ data: Data) -> [CanvasPoint] {
        var pts: [CanvasPoint] = []
        let step = 8
        var i = 0
        while i + step <= data.count {
            let x = Int16(littleEndian: data.subdata(in: i..<i + 2).withUnsafeBytes { $0.load(as: Int16.self) })
            let y = Int16(littleEndian: data.subdata(in: i + 2..<i + 4).withUnsafeBytes { $0.load(as: Int16.self) })
            let pr = data[i + 4]
            let dt = data[i + 5]
            pts.append(CanvasPoint(x: Int32(x), y: Int32(y), pressure: pr, dtMs: dt))
            i += step
        }
        return pts
    }

    // MARK: - 笔迹编解码

    /// 单条笔迹编码为紧凑二进制（等价 Stroke.proto + PointBuffer）。
    public static func encodeStroke(_ s: InkStroke) -> Data {
        var body = Data()
        let rawId = Array(s.id.utf8)
        body.append(UInt8(rawId.count))
        body.append(contentsOf: rawId)
        body.append(toolId(s.tool))
        var color = colorToInt(s.color).bigEndian
        withUnsafeBytes(of: &color) { body.append(contentsOf: $0) }
        let w = Float(s.baseWidthMm).bitPattern.bigEndian   // float32 大端
        withUnsafeBytes(of: w) { body.append(contentsOf: $0) }
        var ts = s.createdAt.bigEndian
        withUnsafeBytes(of: &ts) { body.append(contentsOf: $0) }
        var count = UInt16(s.points.count).bigEndian
        withUnsafeBytes(of: &count) { body.append(contentsOf: $0) }
        body.append(packPoints(s.points))
        return body
    }

    /// 从紧凑二进制解码单条笔迹。
    public static func decodeStroke(_ data: Data) -> InkStroke? {
        var pos = 0
        guard pos < data.count else { return nil }
        let idLen = Int(data[pos]); pos += 1
        guard pos + idLen <= data.count else { return nil }
        let rawId = data.subdata(in: pos..<pos + idLen); pos += idLen
        let tool = toolName(data[pos]); pos += 1
        let colorVal = data.subdata(in: pos..<pos + 4).withUnsafeBytes { $0.load(as: UInt32.self) }.bigEndian
        pos += 4
        let wBits = data.subdata(in: pos..<pos + 4).withUnsafeBytes { $0.load(as: UInt32.self) }.bigEndian
        let w = Float(bitPattern: wBits)
        pos += 4
        let ts = data.subdata(in: pos..<pos + 8).withUnsafeBytes { $0.load(as: Int64.self) }.bigEndian
        pos += 8
        let count = Int(data.subdata(in: pos..<pos + 2).withUnsafeBytes { $0.load(as: UInt16.self) }.bigEndian)
        pos += 2
        let pts = unpackPoints(data.subdata(in: pos..<pos + count * 8))
        return InkStroke(
            id: String(bytes: rawId, encoding: .utf8) ?? "",
            tool: tool, color: intToColor(colorVal),
            baseWidthMm: Double(w), points: pts, createdAt: ts
        )
    }

    /// 从一块的紧凑二进制解码为笔迹列表（按偏移逐条消费，与 Python/Kotlin decodeStrokes 对齐）。
    public static func decodeStrokes(_ data: Data) -> [InkStroke] {
        var strokes: [InkStroke] = []
        var pos = 0
        while pos < data.count {
            guard let s = decodeStroke(data.subdata(in: pos..<data.count)) else { break }
            strokes.append(s)
            pos += encodedLen(s)
        }
        return strokes
    }

    private static func encodedLen(_ s: InkStroke) -> Int {
        let idLen = s.id.utf8.count
        return 1 + idLen + 1 + 4 + 4 + 8 + 2 + s.points.count * 8
    }

    /// 公开：点列表 → 8 字节对齐紧凑缓冲（PointBuffer.bytes）。
    public static func packPointBuffer(_ points: [CanvasPoint]) -> Data {
        packPoints(points)
    }

    /// 公开：8 字节对齐紧凑缓冲 → 点列表（PointBuffer.bytes 还原）。
    public static func unpackPointBuffer(_ bytes: Data) -> [CanvasPoint] {
        unpackPoints(bytes)
    }

    // MARK: - etag

    /// 块内容 SHA256（契约 4.2 etag）。
    public static func sha256Hex(_ data: Data) -> String {
        var hasher = Sha256()
        hasher.update(data)
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    // MARK: - 分块

    /// 按 32 笔/块将一页笔迹切成存储块。
    public static func chunkStrokes(pageId: String, strokes: [InkStroke]) -> [StrokeChunk] {
        var chunks: [StrokeChunk] = []
        var i = 0
        while i < strokes.count {
            let batch = Array(strokes[i..<min(i + strokesPerChunk, strokes.count)])
            let data = batch.reduce(into: Data()) { $0.append(encodeStroke($1)) }
            chunks.append(StrokeChunk(
                pageId: pageId,
                chunkNo: i / strokesPerChunk,
                strokeIds: batch.map { $0.id },
                data: data,
                etag: sha256Hex(data)
            ))
            i += strokesPerChunk
        }
        return chunks
    }

    /// 存储块数 = ceil(strokeCount / 32)。
    public static func chunkCount(strokeCount: Int, perChunk: Int = strokesPerChunk) -> Int {
        guard strokeCount > 0 else { return 0 }
        return (strokeCount + perChunk - 1) / perChunk
    }

    /// 传输块数 = ceil(strokeCount / 512)（契约 PageContentDTO.chunkCount）。
    public static func transferChunkCount(strokeCount: Int, perChunk: Int = strokesPerTransferChunk) -> Int {
        guard strokeCount > 0 else { return 0 }
        return (strokeCount + perChunk - 1) / perChunk
    }

    /// 校验块内容未被篡改。
    public static func verifyEtag(_ chunk: StrokeChunk) -> Bool {
        chunk.etag == sha256Hex(chunk.data)
    }

    /// 库整体版本指纹（manifest.base_etag），与顺序无关。
    public static func baseEtag(_ etags: [String]) -> String {
        sha256Hex(Data(etags.sorted().joined().utf8))
    }
}

// MARK: - 极简 SHA256（避免依赖 CryptoKit，保持纯 Foundation 可移植）

private struct Sha256 {
    private var h: [UInt32] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
        0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ]
    private var buffer = Data()
    private var totalLength: UInt64 = 0

    private static let k: [UInt32] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ]

    mutating func update(_ data: Data) {
        buffer.append(data)
        totalLength &+= UInt64(data.count)
        while buffer.count >= 64 {
            let block = buffer.subdata(in: 0..<64)
            buffer.removeSubrange(0..<64)
            process(block)
        }
    }

    mutating func finalize() -> [UInt8] {
        let bitLength = totalLength &* 8
        var padding = Data([0x80])
        let padLen = (56 - (buffer.count + 1) % 64 + 64) % 64
        padding.append(Data(repeating: 0, count: padLen))
        var lenBytes = Data()
        var bigLen = bitLength.bigEndian
        withUnsafeBytes(of: &bigLen) { lenBytes.append(contentsOf: $0) }
        update(padding)
        update(lenBytes)
        var out = Data()
        for v in h {
            var be = v.bigEndian
            withUnsafeBytes(of: &be) { out.append(contentsOf: $0) }
        }
        return Array(out)
    }

    private mutating func process(_ block: Data) {
        var w = [UInt32](repeating: 0, count: 64)
        for i in 0..<16 {
            w[i] = block.subdata(in: i * 4..<i * 4 + 4).withUnsafeBytes { $0.load(as: UInt32.self) }.bigEndian
        }
        for i in 16..<64 {
            let s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3)
            let s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10)
            w[i] = w[i - 16] &+ s0 &+ w[i - 7] &+ s1
        }
        var a = h[0], b = h[1], c = h[2], d = h[3]
        var e = h[4], f = h[5], g = h[6], hh = h[7]
        for i in 0..<64 {
            let S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)
            let ch = (e & f) ^ ((~e) & g)
            let temp1 = hh &+ S1 &+ ch &+ Sha256.k[i] &+ w[i]
            let S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)
            let maj = (a & b) ^ (a & c) ^ (b & c)
            let temp2 = S0 &+ maj
            hh = g; g = f; f = e; e = d &+ temp1
            d = c; c = b; b = a; a = temp1 &+ temp2
        }
        h[0] &+= a; h[1] &+= b; h[2] &+= c; h[3] &+= d
        h[4] &+= e; h[5] &+= f; h[6] &+= g; h[7] &+= hh
    }

    private func rotr(_ v: UInt32, _ n: UInt32) -> UInt32 {
        (v >> n) | (v << (32 - n))
    }
}
