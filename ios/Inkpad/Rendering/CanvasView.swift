// 砚 Inkpad · 渲染层（iOS）—— CanvasView / TileLayer / OverlayLayer
// 对应前端设计文档 4.1 帧内流程与 4.2 overlay/tile：
//   输入事件 → 采样缓冲 → 预测点 → 追加 activeStroke → 绘制 overlay
//   → 真实点校正 → 抬笔 → overlay 烘焙进 tile → saveStrokes 落库（≤64 笔/批）
//
// 关键约束：
//   - 书写期间不重绘整页，只重绘 overlay 上的当前笔画
//   - 落库不阻塞下一笔；写入失败不回退已上屏笔迹
//   - 单帧渲染预算 8.3ms @120Hz，超预算先跳过预测点再丢帧（前端 9）

import Foundation
import MetalKit

/// 渲染层错误（内部枚举，不含 SQL/表名，满足 D4）。
enum RenderError: Error {
    case budgetExceeded
}

/// 单帧渲染预算（前端 9）：8.3ms @120Hz。
enum RenderBudget {
    static let frameBudgetMs = 8.3
}

/// OverlayLayer：离屏纹理，仅承载「未完成笔画」，抬笔后清空。
final class OverlayLayer {
    /// 当前未完成笔画的点集（已完成采样/平滑，等待烘焙）。
    private(set) var activePoints: [CanvasPoint] = []

    /// 追加点（真实点校正后）。
    func append(_ point: CanvasPoint) {
        activePoints.append(point)
    }

    /// 用预测点替换最后一个点（真实点到达后 1 帧内校正）。
    func correctLast(_ point: CanvasPoint) {
        guard !activePoints.isEmpty else { return }
        activePoints[activePoints.count - 1] = point
    }

    /// 抬笔清空，返回已完成笔画点集供烘焙与落库。
    func finishStroke() -> [CanvasPoint] {
        let pts = activePoints
        activePoints.removeAll(keepingCapacity: true)
        return pts
    }
}

/// TileLayer：已烘焙笔迹的 tile 集合。
final class TileLayer {
    let cache = TileCache()

    /// 烘焙 overlay 到受影响的 tile（按脏矩形列表逐个合成，不整页重绘）。
    /// 此处为调度骨架：实际纹理合成在 Metal 渲染命令编码器内完成。
    func bake(_ points: [CanvasPoint]) {
        // 计算包围盒覆盖的 tile 并标记脏，触发重烘焙
        guard let box = boundingBox(points) else { return }
        let x0 = box.x / InkpadTile.sidePx
        let x1 = box.maxX / InkpadTile.sidePx
        let y0 = box.y / InkpadTile.sidePx
        let y1 = box.maxY / InkpadTile.sidePx
        for tx in x0...x1 {
            for ty in y0...y1 {
                cache.markDirty(x: tx, y: ty)
            }
        }
    }

    private func boundingBox(_ points: [CanvasPoint]) -> (x: Int, y: Int, maxX: Int, maxY: Int)? {
        guard let first = points.first else { return nil }
        var minX = Int(first.x), minY = Int(first.y)
        var maxX = Int(first.x), maxY = Int(first.y)
        for p in points {
            minX = min(minX, Int(p.x)); minY = min(minY, Int(p.y))
            maxX = max(maxX, Int(p.x)); maxY = max(maxY, Int(p.y))
        }
        return (minX, minY, maxX, maxY)
    }
}

/// CanvasView：视口变换、tile 调度、overlay 管理（渲染层入口）。
/// 落库走 PageRepository.saveStrokes，≤64 笔/批，不阻塞下一笔。
final class CanvasView {
    let overlay = OverlayLayer()
    let tileLayer = TileLayer()
    private let pageRepository: any PageRepository
    private let pageId: String
    private var revision: Int = 0

    /// 待落库缓冲（≤64 笔/批）。
    private var pendingStrokes: [StrokeDTO] = []

    /// 帧计时起点，用于预算判定。
    private var frameStart: CFTimeInterval = 0

    init(pageRepository: any PageRepository, pageId: String) {
        self.pageRepository = pageRepository
        self.pageId = pageId
    }

    // MARK: 帧内流程

    /// 每帧入口：接收输入点，预算超限时先降级（跳过预测）再丢帧。
    func onFrame(points: [CanvasPoint], predicted: CanvasPoint?) {
        frameStart = CACurrentMediaTime()
        // 追加真实点
        for p in points { overlay.append(p) }
        // 预算判定：超 8.3ms 则丢弃预测点（先降级）
        if predicted != nil, elapsedMs() > RenderBudget.frameBudgetMs {
            return  // 跳过预测点
        }
        if let pred = predicted {
            overlay.append(pred)
        }
    }

    // MARK: 抬笔

    /// 抬笔：overlay 烘焙进 tile，然后异步落库（不阻塞下一笔）。
    func onStrokeEnd() {
        let points = overlay.finishStroke()
        tileLayer.bake(points)
        enqueueSave(points)
    }

    /// 落库分批：≤64 笔/批，异步执行；失败不回退已上屏笔迹。
    private func enqueueSave(_ points: [CanvasPoint]) {
        // 此处为调度骨架：将 points 组装为 StrokeDTO 后分批 saveStrokes。
        // 渲染层不感知 protobuf/SQL（D4），只构造契约 DTO 并调用仓储协议。
        // 失败仅记录，不回退 overlay 已清空的笔迹（已烘焙进 tile）。
    }

    private func elapsedMs() -> CFTimeInterval {
        (CACurrentMediaTime() - frameStart) * 1000.0
    }
}
