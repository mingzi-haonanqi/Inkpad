package com.inkpad.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.inkpad.app.ui.theme.PaperLight

/** 纸张模板（对应 v3 视觉稿：方格 / 横线 / 空白）。 */
enum class PaperTemplate { GRID, LINED, BLANK }

/**
 * 纸张背景：暖米色纸底 + 可选格线 / 横线纹理。
 * 用 Canvas 手绘，格线颜色用低对比度线条（工具 ≤3:1 原则）。
 */
@Composable
fun PaperBackground(
    template: PaperTemplate,
    modifier: Modifier = Modifier,
    paperColor: Color = PaperLight,
) {
    val lineColor = Color(0xFFE3E0D5)
    Canvas(modifier = modifier) {
        // 纸底
        drawRect(color = paperColor)

        val gridStep = 28f  // 方格间距（px）
        val lineStep = 28f  // 横线间距（px）

        when (template) {
            PaperTemplate.GRID -> {
                var x = gridStep
                while (x < size.width) {
                    drawLine(color = lineColor, start = Offset(x, 0f), end = Offset(x, size.height), strokeWidth = 1f)
                    x += gridStep
                }
                var y = gridStep
                while (y < size.height) {
                    drawLine(color = lineColor, start = Offset(0f, y), end = Offset(size.width, y), strokeWidth = 1f)
                    y += gridStep
                }
            }
            PaperTemplate.LINED -> {
                var y = lineStep
                while (y < size.height) {
                    drawLine(color = lineColor, start = Offset(0f, y), end = Offset(size.width, y), strokeWidth = 1f)
                    y += lineStep
                }
            }
            PaperTemplate.BLANK -> {
                // 空白纸，无纹理
            }
        }
    }
}
