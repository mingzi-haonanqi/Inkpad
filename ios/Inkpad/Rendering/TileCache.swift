// 砚 Inkpad · 渲染层（iOS）—— Tile 缓存管理
// 对应前端设计文档 4.2 / 4.3：
//   - 页面按 512×512 切 tile，每块缓存一份位图纹理，带脏标记与 LRU 序号
//   - tile 位图倍率 2x（约 1MB/tile），缓存上限 96MB，LRU 淘汰
//   - 超限先降采样至 1x，仍超限再淘汰
//
// 说明：本文件为 Metal 渲染层的 tile 调度骨架。真实纹理由 MTLTexture
// 承载，此处以逻辑结构 + LRU 序号管理生命周期；脏标记驱动按需重烘焙。
// 渲染与落库解耦：抬笔后由渲染层回调触发 saveStrokes（走 PageRepository，
// 不直接接触存储）。

import Foundation

/// 单个 tile 的逻辑描述。
struct InkpadTile {
    let x: Int          // 页内 tile 列索引
    let y: Int          // 页内 tile 行索引
    var scale: Int      // 1 或 2（2x 优先，超限降 1x）
    var dirty: Bool     // 脏标记：内容变更后置位，需要重烘焙
    var lruTick: UInt64 // LRU 序号，最近访问越大

    static let sidePx = 512
    static let bytesAt2x = 1 << 20  // 约 1MB/tile @2x
    static let bytesAt1x = 1 << 18  // 约 256KB/tile @1x
}

/// LRU tile 缓存管理器（Metal 纹理的生命周期调度）。
final class TileCache {
    static let capacityBytes = 96 * 1024 * 1024  // 96MB 上限

    private var tiles: [String: InkpadTile] = [:]  // key: "\(x)-\(y)"
    private var tick: UInt64 = 0
    private(set) var usedBytes = 0

    /// 访问 tile（命中则刷新 LRU，未命中则插入 2x）。
    func touch(x: Int, y: Int) -> InkpadTile {
        let key = "\(x)-\(y)"
        tick &+= 1
        if var t = tiles[key] {
            t.lruTick = tick
            tiles[key] = t
            return t
        }
        var t = InkpadTile(x: x, y: y, scale: 2, dirty: false, lruTick: tick)
        usedBytes += InkpadTile.bytesAt2x
        tiles[key] = t
        evictIfNeeded()
        return t
    }

    /// 标记脏：内容变更后调用，触发重烘焙。
    func markDirty(x: Int, y: Int) {
        let key = "\(x)-\(y)"
        if var t = tiles[key] {
            t.dirty = true
            tiles[key] = t
        }
    }

    /// 超限策略：先降采样（2x→1x），仍超限按 LRU 淘汰。
    private func evictIfNeeded() {
        guard usedBytes > Self.capacityBytes else { return }

        // 第一步：2x → 1x 降采样
        for key in tiles.keys.sorted(by: { tiles[$0]!.lruTick < tiles[$1]!.lruTick }) {
            guard usedBytes > Self.capacityBytes else { break }
            guard var t = tiles[key], t.scale == 2 else { continue }
            t.scale = 1
            tiles[key] = t
            usedBytes -= (InkpadTile.bytesAt2x - InkpadTile.bytesAt1x)
        }

        // 第二步：仍超限，按 LRU 淘汰（移除 tile）
        while usedBytes > Self.capacityBytes, let oldestKey = tiles.keys.min(by: { tiles[$0]!.lruTick < tiles[$1]!.lruTick }) {
            guard let t = tiles.removeValue(forKey: oldestKey) else { break }
            usedBytes -= (t.scale == 2 ? InkpadTile.bytesAt2x : InkpadTile.bytesAt1x)
        }
    }
}
