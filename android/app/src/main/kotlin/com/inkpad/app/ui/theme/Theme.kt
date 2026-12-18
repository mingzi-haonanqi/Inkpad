package com.inkpad.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 砚 Inkpad · 设计 Token（对应 canvas/DesignSystem.kt 的色值）
// 纸墨美学：墨 ≥12:1，工具 ≤3:1，主色蓝 #2F6BFF 仅作点缀。

// 纸（画布背景）
val PaperLight = Color(0xFFFBF9F2)
val PaperDark = Color(0xFF1B1D21)

// 墨（笔迹）
val InkLight = Color(0xFF1A1C21)
val InkDark = Color(0xFFEDEFF2)

// 表面（浮层/面板）
val SurfaceLight = Color(0xFFF4F2EA)
val SurfaceDark = Color(0xFF232529)

// 主色（功能强调，仅少量点缀）
val PrimaryLight = Color(0xFF2F6BFF)
val PrimaryDark = Color(0xFF5B8CFF)

// 危险
val DangerLight = Color(0xFFE5484D)
val DangerDark = Color(0xFFFF6B6E)

// 辅助色（文字层级）
val MutedLight = Color(0xFF8A8B84)
val MutedDark = Color(0xFF9BA0AA)

// 线条
val LineLight = Color(0xFFE3E0D5)
val LineDark = Color(0xFF3A3D45)

// 墨色板（笔迹颜色，不受主题影响）
val InkPaletteDefault = listOf(
    Color(0xFF16181D), Color(0xFF2F6BFF), Color(0xFFE5484D),
    Color(0xFF2FBF71), Color(0xFFF5A623),
)
val InkPaletteFull = listOf(
    Color(0xFF16181D), Color(0xFF5A5A66), Color(0xFF2F6BFF), Color(0xFF00A6A6),
    Color(0xFF2FBF71), Color(0xFFF5A623), Color(0xFFE5484D), Color(0xFFE8457A),
    Color(0xFF9B5DE5), Color(0xFFF15BB5), Color(0xFF8B5A2B), Color(0xFFFFFFFF),
)

private val LightColors = lightColorScheme(
    primary = PrimaryLight,
    onPrimary = Color.White,
    secondary = PrimaryLight,
    background = PaperLight,
    onBackground = InkLight,
    surface = SurfaceLight,
    onSurface = InkLight,
    error = DangerLight,
    outline = LineLight,
)

private val DarkColors = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = Color.White,
    secondary = PrimaryDark,
    background = PaperDark,
    onBackground = InkDark,
    surface = SurfaceDark,
    onSurface = InkDark,
    error = DangerDark,
    outline = LineDark,
)

@Composable
fun InkpadTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}
