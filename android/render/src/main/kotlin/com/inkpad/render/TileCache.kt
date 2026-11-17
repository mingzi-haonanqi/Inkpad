// 砚 Inkpad · 渲染层（Android）—— Tile 缓存管理
// 对应前端设计文档 4.2 / 4.3：
//   - 页面按 512×512 切 tile，每块缓存一份位图纹理，带脏标记与 LRU 序号
//   - tile 位图倍率 2x（约 1MB/tile），缓存上限 96MB，LRU 淘汰
//   - 超限先降采样至 1x，仍超限再淘汰
//
// 说明：本文件为 Vulkan / OpenGL ES 渲染层的 tile 调度骨架。真实纹理
// 由 GPU 纹理承载，此处以逻辑结构 + LRU 序号管理生命周期。渲染与落库
// 解耦：抬笔后触发 saveStrokes（走 PageRepository，不直接接触存储）。

package com.inkpad.render

/** 单个 tile 的逻辑描述。 */
class InkpadTile(
    val x: Int,
    val y: Int,
    var scale: Int,      // 1 或 2
    var dirty: Boolean,
    var lruTick: Long,
) {
    companion object {
        const val SIDE_PX = 512
        const val BYTES_AT_2X = 1 shl 20  // 约 1MB
        const val BYTES_AT_1X = 1 shl 18  // 约 256KB
    }
}

/** LRU tile 缓存管理器。 */
class TileCache {

    private val tiles = LinkedHashMap<String, InkpadTile>()
    private var tick = 0L
    var usedBytes = 0
        private set

    /** 访问 tile（命中刷新 LRU，未命中插入 2x）。 */
    fun touch(x: Int, y: Int): InkpadTile {
        val key = "$x-$y"
        tick++
        tiles[key]?.let { t ->
            t.lruTick = tick
            return t
        }
        val t = InkpadTile(x, y, scale = 2, dirty = false, lruTick = tick)
        usedBytes += InkpadTile.BYTES_AT_2X
        tiles[key] = t
        evictIfNeeded()
        return t
    }

    /** 标记脏：内容变更后调用，触发重烘焙。 */
    fun markDirty(x: Int, y: Int) {
        tiles["$x-$y"]?.dirty = true
    }

    /** 超限策略：先降采样（2x→1x），仍超限按 LRU 淘汰。 */
    private fun evictIfNeeded() {
        if (usedBytes <= CAPACITY_BYTES) return

        // 第一步：2x → 1x
        for (t in tiles.values.sortedBy { it.lruTick }) {
            if (usedBytes <= CAPACITY_BYTES) break
            if (t.scale == 2) {
                t.scale = 1
                usedBytes -= (InkpadTile.BYTES_AT_2X - InkpadTile.BYTES_AT_1X)
            }
        }

        // 第二步：仍超限，LRU 淘汰
        while (usedBytes > CAPACITY_BYTES && tiles.isNotEmpty()) {
            val oldestKey = tiles.values.minByOrNull { it.lruTick }?.let { "${it.x}-${it.y}" } ?: break
            val t = tiles.remove(oldestKey) ?: break
            usedBytes -= if (t.scale == 2) InkpadTile.BYTES_AT_2X else InkpadTile.BYTES_AT_1X
        }
    }

    companion object {
        const val CAPACITY_BYTES = 96 * 1024 * 1024  // 96MB
    }
}
