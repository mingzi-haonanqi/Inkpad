package com.inkpad.render

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PDF 背景与批注对齐（前端 4.5，R4/R5，P3）。
 *
 * PDF 作为「纸上的印刷内容」，笔迹为「墨」。批注与印刷内容永久对齐，
 * 缩放/分屏/切主题均不漂移。对齐靠「页面原点与 PDF 页原点重合」实现，
 * 不做裁白边、不做重排。
 *
 * 关键规格（前端 4.5）：
 *   - 渲染分辨率：长边 2048px（等比缩放短边）
 *   - 缓存：当前页 + 前后各 1 页，其余释放
 *   - 缩放：超过 200% 时按需生成该区域高清切片
 *   - 对齐：页面原点与 PDF 页原点重合，坐标体系不变（0–32767 定点）
 *
 * 背景资源由 PageRepository.backgroundUrl(pageId) 返回本地文件 URL，
 * 前端只负责解码与绘制，不解析 PDF 原文件、不读取备份包内部结构。
 */
object PdfBackground {
    const val MAX_EDGE_PX = 2048
    const val HI_RES_SCALE_THRESHOLD = 2.0
    const val CACHE_WINDOW = 1

    /** PDF 页面物理尺寸（pt）。 */
    data class PdfPageSize(val widthPt: Double, val heightPt: Double)

    /** 按长边 2048px 计算渲染分辨率，等比缩放短边。 */
    fun renderResolution(widthPt: Double, heightPt: Double, maxEdge: Int = MAX_EDGE_PX): Pair<Int, Int> {
        val longEdge = max(widthPt, heightPt)
        if (longEdge <= 0.0) return 1 to 1
        val ratio = maxEdge / longEdge
        val w = max(1, (widthPt * ratio).roundToInt())
        val h = max(1, (heightPt * ratio).roundToInt())
        return w to h
    }

    /** 缩放是否超过 200%（需生成高清切片）。 */
    fun needsHiRes(scale: Double, threshold: Double = HI_RES_SCALE_THRESHOLD): Boolean =
        scale > threshold

    /** 高清切片区域（页面坐标）。 */
    data class HiResRegion(val x: Int, val y: Int, val w: Int, val h: Int)

    /** 缩放超过 200% 时，计算当前视口对应的页面区域。 */
    fun hiResRegion(
        viewportScale: Double, pageW: Int, pageH: Int,
        viewportX: Int, viewportY: Int, screenW: Int, screenH: Int,
    ): HiResRegion? {
        if (!needsHiRes(viewportScale)) return null
        val x0 = max(0, viewportX)
        val y0 = max(0, viewportY)
        val x1 = min(pageW, (viewportX + screenW / viewportScale).roundToInt())
        val y1 = min(pageH, (viewportY + screenH / viewportScale).roundToInt())
        if (x1 <= x0 || y1 <= y0) return null
        return HiResRegion(x0, y0, x1 - x0, y1 - y0)
    }

    /** PDF 坐标 → 归一化页面坐标（比例 0–1），页面原点与 PDF 页原点重合。 */
    fun alignPageOrigin(pdfX: Double, pdfY: Double, pdfWpt: Double, pdfHpt: Double): Pair<Double, Double> {
        if (pdfWpt <= 0.0 || pdfHpt <= 0.0) return 0.0 to 0.0
        return (pdfX / pdfWpt) to (pdfY / pdfHpt)
    }

    /** 背景页缓存窗口（当前页 + 前后各 window 页）。 */
    class BackgroundCache(var currentPage: Int = 0, val window: Int = CACHE_WINDOW) {

        fun shouldCache(pageIndex: Int): Boolean = abs(pageIndex - currentPage) <= window

        fun windowPages(totalPages: Int): List<Int> {
            if (totalPages <= 0) return emptyList()
            val lo = max(0, currentPage - window)
            val hi = min(totalPages - 1, currentPage + window)
            return (lo..hi).toList()
        }

        fun setCurrent(pageIndex: Int) {
            currentPage = pageIndex
        }
    }
}
