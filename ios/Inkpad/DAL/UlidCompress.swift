// 砚 Inkpad · ULID + zstd 压缩（落库层工具）
//
// 与 Python canvas_core/dal 对齐：
//   - ULID：48bit 毫秒时间戳 + 80bit 随机，Crockford Base32（排除 I L O U），26 字符；
//   - 压缩：zstd（Facebook C lib），etag = sha256(压缩前 data)。

import Foundation
import Compression

// MARK: - ULID

enum Ulid {
    private static let alphabet = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ")

    static func new(timestampMs: Int64? = nil) -> String {
        let ts = timestampMs ?? Int64(Date().timeIntervalSince1970 * 1000)
        var chars = [Character]()
        chars.reserveCapacity(26)

        var t = ts
        for _ in 0..<10 {
            chars.append(alphabet[Int(t & 0x1F)])
            t >>= 5
        }
        // 80bit 随机（crypto 安全）
        var rand = [UInt8](repeating: 0, count: 10)
        let status = SecRandomCopyBytes(kSecRandomDefault, rand.count, &rand)
        precondition(status == errSecSuccess, "SecRandomCopyBytes 失败")
        // 80bit = 16 个 5bit 组
        var acc: UInt32 = 0
        var bitCount = 0
        for byte in rand {
            acc = (acc << 8) | UInt32(byte)
            bitCount += 8
            while bitCount >= 5 {
                bitCount -= 5
                chars.append(alphabet[Int((acc >> bitCount) & 0x1F)])
            }
        }
        while chars.count < 26 { chars.append(alphabet[0]) }
        return String(chars.prefix(26))
    }
}

// MARK: - zstd 压缩（compression 框架 zstd 编码器）

enum ChunkCompress {
    /// 压缩块内容（zstd）。
    static func compress(_ data: Data) -> Data {
        let dstSize = max(data.count / 2 + 1024, 1024)
        var dst = Data(count: dstSize)
        let written = dst.withUnsafeMutableBytes { dstBuf in
            data.withUnsafeBytes { srcBuf in
                compression_encode_buffer(
                    dstBuf.bindMemory(to: UInt8.self).baseAddress!, dstSize,
                    srcBuf.bindMemory(to: UInt8.self).baseAddress!, data.count,
                    nil, COMPRESSION_ZSTD
                )
            }
        }
        return Data(dst.prefix(written))
    }

    /// 解压块内容（zstd）。
    /// 笔迹坐标压缩率常达 35~120:1，固定 `data.count * 4` 的缓冲区会溢出，
    /// 故按需渐进扩容：返回 0 表示缓冲区不足，翻倍重试。
    static func decompress(_ data: Data) -> Data {
        var cap = max(data.count * 4, 1024)
        while true {
            var dst = Data(count: cap)
            let written = dst.withUnsafeMutableBytes { dstBuf in
                data.withUnsafeBytes { srcBuf in
                    compression_decode_buffer(
                        dstBuf.bindMemory(to: UInt8.self).baseAddress!, cap,
                        srcBuf.bindMemory(to: UInt8.self).baseAddress!, data.count,
                        nil, COMPRESSION_ZSTD
                    )
                }
            }
            if written == 0 {
                cap *= 2
                continue
            }
            return Data(dst.prefix(written))
        }
    }
}
