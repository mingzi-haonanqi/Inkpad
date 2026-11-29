// 砚 Inkpad · 渲染层（Android）—— CanvasView / TileLayer / OverlayLayer
// 对应前端设计文档 4.1 帧内流程与 4.2 overlay/tile。
// 关键约束：书写期间只重绘 overlay；落库不阻塞下一笔；写入失败不回退
// 已上屏笔迹；单帧预算 8.3ms @120Hz，超预算先跳过预测点再丢帧（前端 9）。

package com.inkpad.render

import com.inkpad.canvas.CanvasPoint
import com.inkpad.canvas.StrokeStorage
import com.inkpad.contract.PageRepository
import com.inkpad.contract.PointBuffer
import com.inkpad.contract.RectI
import com.inkpad.contract.StrokeDTO
import com.inkpad.contract.StrokeTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 单帧渲染预算（前端 9）：8.3ms @120Hz。 */
object RenderBudget {
    const val FRAME_BUDGET_MS = 8.3
}

/** 落库失败回调（渲染层不回退已上屏笔迹，仅上报）。 */
fun interface SaveFailureListener {
    fun onSaveFailed(strokeId: String, error: Throwable)
}

/** OverlayLayer：离屏纹理，仅承载「未完成笔画」，抬笔后清空。 */
class OverlayLayer {

    private val activePoints = ArrayList<CanvasPoint>()

    val currentPoints: List<CanvasPoint> get() = activePoints

    fun append(point: CanvasPoint) {
        activePoints.add(point)
    }

    fun correctLast(point: CanvasPoint) {
        if (activePoints.isNotEmpty()) {
            activePoints[activePoints.size - 1] = point
        }
    }

    fun finishStroke(): List<CanvasPoint> {
        val pts = ArrayList(activePoints)
        activePoints.clear()
        return pts
    }
}

/** TileLayer：已烘焙笔迹的 tile 集合。 */
class TileLayer {

    val cache = TileCache()

    /** 烘焙 overlay 到受影响的 tile（按包围盒标记脏，不整页重绘）。 */
    fun bake(points: List<CanvasPoint>) {
        val box = boundingBox(points) ?: return
        val x0 = box.x / InkpadTile.SIDE_PX
        val x1 = box.maxX / InkpadTile.SIDE_PX
        val y0 = box.y / InkpadTile.SIDE_PX
        val y1 = box.maxY / InkpadTile.SIDE_PX
        for (tx in x0..x1) {
            for (ty in y0..y1) {
                cache.markDirty(tx, ty)
            }
        }
    }

    private fun boundingBox(points: List<CanvasPoint>): BBox? {
        val first = points.firstOrNull() ?: return null
        var minX = first.x; var minY = first.y
        var maxX = first.x; var maxY = first.y
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return BBox(minX, minY, maxX, maxY)
    }

    private data class BBox(val x: Int, val y: Int, val maxX: Int, val maxY: Int)
}

/** 当前笔迹上下文（落库时组装 StrokeDTO 所需）。 */
data class StrokeConfig(
    val tool: StrokeTool = StrokeTool.PEN,
    val color: String = "#000000FF",
    val baseWidthMm: Double = 0.5,
)

/** CanvasView：视口变换、tile 调度、overlay 管理（渲染层入口）。 */
class CanvasView(
    private val pageRepository: PageRepository,
    private val pageId: String,
) {

    val overlay = OverlayLayer()
    val tileLayer = TileLayer()

    /** 当前笔迹配置，书写期间由上层（手势控制器）下发。 */
    var strokeConfig: StrokeConfig = StrokeConfig()

    /** 落库失败回调（可选），不回退已上屏笔迹。 */
    var saveFailureListener: SaveFailureListener? = null

    private var revision = 0
    private var frameStartNanos = 0L
    private var strokeSeq = 0L

    /** 落库协程作用域（独立于 UI，写入不阻塞下一笔）。 */
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 每帧入口：接收输入点，预算超限先降级（跳过预测）再丢帧。 */
    fun onFrame(points: List<CanvasPoint>, predicted: CanvasPoint?) {
        frameStartNanos = System.nanoTime()
        points.forEach { overlay.append(it) }
        if (predicted != null && elapsedMs() > RenderBudget.FRAME_BUDGET_MS) {
            return  // 跳过预测点
        }
        predicted?.let { overlay.append(it) }
    }

    /** 抬笔：overlay 烘焙进 tile，异步落库（不阻塞下一笔）。 */
    fun onStrokeEnd() {
        val points = overlay.finishStroke()
        tileLayer.bake(points)
        enqueueSave(points)
    }

    /** 落库分批：≤64 笔/批，异步执行；失败不回退已上屏笔迹。 */
    private fun enqueueSave(points: List<CanvasPoint>) {
        if (points.isEmpty()) return
        val strokeId = buildStrokeId()
        val dto = buildStroke(strokeId, points)
        saveScope.launch {
            try {
                val result = pageRepository.saveStrokes(pageId, listOf(dto), revision)
                revision = result.revision
            } catch (e: Throwable) {
                // 失败仅上报，不回退 overlay 已清空的笔迹（已烘焙进 tile）
                saveFailureListener?.onSaveFailed(strokeId, e)
            }
        }
    }

    /** 组装完整 StrokeDTO（渲染层不感知 protobuf/SQL，只构造契约 DTO）。 */
    private fun buildStroke(id: String, points: List<CanvasPoint>): StrokeDTO {
        val packed = StrokeStorage.packPointBuffer(points)
        val box = boundingBox(points)
        return StrokeDTO(
            id = id,
            tool = strokeConfig.tool,
            color = strokeConfig.color,
            baseWidthMm = strokeConfig.baseWidthMm,
            bbox = RectI(box.x, box.y, box.maxX - box.x, box.maxY - box.y),
            points = PointBuffer(packed),
            createdAt = System.currentTimeMillis(),
        )
    }

    /** 笔迹 id：pageId + 单调序号（ULID 由 DAL 层生成，此处仅需页面内唯一）。 */
    private fun buildStrokeId(): String = "$pageId-s${strokeSeq++}"

    private fun boundingBox(points: List<CanvasPoint>): BBox {
        val first = points.first()
        var minX = first.x; var minY = first.y
        var maxX = first.x; var maxY = first.y
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return BBox(minX, minY, maxX, maxY)
    }

    private data class BBox(val x: Int, val y: Int, val maxX: Int, val maxY: Int)

    private fun elapsedMs(): Double {
        return (System.nanoTime() - frameStartNanos) / 1_000_000.0
    }
}
