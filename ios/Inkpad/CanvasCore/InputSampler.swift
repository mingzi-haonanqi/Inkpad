// 砚 Inkpad · CanvasCore（Swift）—— 事件合并 + 设备参数表（M0-2）
// 纯计算，无 IO、无 UI。与 Python 参考实现 reference/canvas_core 保持一致。

import Foundation

// MARK: - 事件合并（前端 5.1）

/// 采样缓冲：聚合单帧内多点，按时间排序后一次性产出，减少绘制调用。
public final class InputSampler {
    private var buffer: [CanvasPoint] = []

    public init() {}

    /// 收集一个事件点（系统事件按时间顺序投递）。
    public func collect(_ point: CanvasPoint) {
        buffer.append(point)
    }

    /// 取出并清空缓冲（稳定时间序）。预测点仅用于渲染，不落库、不进撤销栈。
    public func flush() -> [CanvasPoint] {
        let pts = buffer
        buffer.removeAll(keepingCapacity: true)
        return pts
    }

    /// 对当前缓冲末尾做预测。
    public func predict() -> CanvasPoint? {
        Sampling.predictNext(buffer)
    }
}

// MARK: - 设备参数表（前端 6.7）

/// 设备参数。predictionFrames：60Hz 取 1，120Hz 取 1–2。
public struct DeviceParams: Sendable, Equatable {
    public var minCutoff: Double
    public var beta: Double
    public var dCutoff: Double
    public var predictionFrames: Int
    public var widthScale: Double
    public var eraserRadiusScale: Double
    public var palmAreaThreshold: Double

    public static let `default` = DeviceParams(
        minCutoff: 1.0, beta: 0.007, dCutoff: 1.0,
        predictionFrames: 1, widthScale: 1.0,
        eraserRadiusScale: 1.0, palmAreaThreshold: 1.2
    )
}

/// 按机型标识匹配设备参数；未命中回落默认档。
/// 数据源为随包内置 JSON（contract-cases/device_params.json 的端侧等价物）。
public struct DeviceParamsTable: Sendable {
    private let entries: [String: DeviceParams]

    /// 用机型 → 参数映射构造。平台层从内置 JSON 加载后注入。
    public init(entries: [String: DeviceParams]) {
        self.entries = entries
    }

    public func match(_ deviceId: String) -> DeviceParams {
        if let exact = entries[deviceId] { return exact }
        // 前缀通配：key 以 "*" 结尾时按前缀匹配
        for (key, val) in entries where key.hasSuffix("*") {
            if deviceId.hasPrefix(String(key.dropLast())) { return val }
        }
        return .default
    }
}
