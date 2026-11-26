// 砚 Inkpad · CanvasCore（Kotlin）—— 事件合并 + 设备参数表（M0-2）
// 纯计算，无 IO、无 UI。与 Python 参考实现 reference/canvas_core 保持一致。

package com.inkpad.canvas

// MARK: - 事件合并（前端 5.1）

/** 采样缓冲：聚合单帧内多点，按时间排序后一次性产出，减少绘制调用。 */
class InputSampler {

    private val buffer = ArrayList<CanvasPoint>()

    /** 收集一个事件点（系统事件按时间顺序投递）。 */
    fun collect(point: CanvasPoint) {
        buffer.add(point)
    }

    /** 取出并清空缓冲（稳定时间序）。预测点仅用于渲染，不落库、不进撤销栈。 */
    fun flush(): List<CanvasPoint> {
        val pts = ArrayList(buffer)
        buffer.clear()
        return pts
    }

    /** 对当前缓冲末尾做预测。 */
    fun predict(): CanvasPoint? = Sampling.predictNext(buffer)
}

// MARK: - 设备参数表（前端 6.7）

/** 设备参数。predictionFrames：60Hz 取 1，120Hz 取 1–2。 */
data class DeviceParams(
    val minCutoff: Double = 1.0,
    val beta: Double = 0.007,
    val dCutoff: Double = 1.0,
    val predictionFrames: Int = 1,
    val widthScale: Double = 1.0,
    val eraserRadiusScale: Double = 1.0,
    val palmAreaThreshold: Double = 1.2,
)

/** 按机型标识匹配设备参数；未命中回落默认档。 */
class DeviceParamsTable(
    private val entries: Map<String, DeviceParams> = emptyMap(),
) {

    private val defaultParams = DeviceParams()

    fun match(deviceId: String): DeviceParams {
        entries[deviceId]?.let { return it }
        // 前缀通配：key 以 "*" 结尾时按前缀匹配
        for ((key, value) in entries) {
            if (key.endsWith("*") && deviceId.startsWith(key.dropLast(1))) {
                return value
            }
        }
        return defaultParams
    }
}
