package com.example.carwithin.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 晨雾配色：浅绿灰底 + 纯白内嵌分组 + 翠绿强调（2026-12 视觉改版）。
 *
 * 为什么改成浅色：这个 App 主要在白天车边使用，浅底在强光下对比更稳；深色只保留给
 * 全屏投屏预览页的视频底，不做主题切换，避免出现「投屏时一半深一半浅」。
 */
private val Mist = lightColorScheme(
    primary = Color(0xFF00A87E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9F5EC),
    onPrimaryContainer = Color(0xFF00382A),
    secondary = Color(0xFF55635B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9EFEA),
    onSecondaryContainer = Color(0xFF2A3630),
    tertiary = Color(0xFFB26A00),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF3F5F3),
    onBackground = Color(0xFF12211C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF12211C),
    surfaceVariant = Color(0xFFF7F9F7),
    onSurfaceVariant = Color(0xFF63706A),
    outline = Color(0xFFCBD5CE),
    outlineVariant = Color(0xFFE7EDE9),
    error = Color(0xFFD92D20),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE4E2),
    onErrorContainer = Color(0xFF7A271A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9FBFA),
    surfaceContainer = Color(0xFFF3F5F3),
    surfaceContainerHigh = Color(0xFFEEF2EF),
    surfaceContainerHighest = Color(0xFFE9EEEB),
    inverseSurface = Color(0xFF2A3630),
    inverseOnSurface = Color(0xFFF3F5F3),
)

@Composable
fun CarWithinTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Mist,
        typography = Typography,
        content = content,
    )
}