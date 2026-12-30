package com.congduan.repodeck.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF006C51), onPrimary = Color.White,
    primaryContainer = Color(0xFF9EF4D1), onPrimaryContainer = Color(0xFF002116),
    secondary = Color(0xFF4D635B), secondaryContainer = Color(0xFFCFE9DD),
    tertiary = Color(0xFF3E6478), tertiaryContainer = Color(0xFFC2E8FF),
    background = Color(0xFFF6F8F7), surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE0E8E3), onSurface = Color(0xFF14211B),
    onSurfaceVariant = Color(0xFF495950), outline = Color(0xFF79877E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF70E0B5), onPrimary = Color(0xFF003829),
    primaryContainer = Color(0xFF00513D), onPrimaryContainer = Color(0xFF9EF4D1),
    secondary = Color(0xFFB3CCC1), secondaryContainer = Color(0xFF354D43),
    tertiary = Color(0xFFA4CDE4), tertiaryContainer = Color(0xFF254C60),
    background = Color(0xFF101716), surface = Color(0xFF151E1C),
    surfaceVariant = Color(0xFF283630), onSurface = Color(0xFFE4F1EA),
    onSurfaceVariant = Color(0xFFBBCBC2), outline = Color(0xFF87978E),
)

@Composable
fun RepoDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
