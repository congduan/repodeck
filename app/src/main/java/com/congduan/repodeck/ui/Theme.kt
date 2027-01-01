package com.congduan.repodeck.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

/** Unified Material 3 shape tokens used across every screen. */
val RepoDeckShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val BaseTypography = Typography()

/** Material 3 type scale with readable body/code text (>= 14sp) and compact labels. */
val RepoDeckTypography = BaseTypography.copy(
    headlineMedium = BaseTypography.headlineMedium.copy(fontSize = 28.sp, lineHeight = 34.sp),
    headlineSmall = BaseTypography.headlineSmall.copy(fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = BaseTypography.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = BaseTypography.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = BaseTypography.titleSmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = BaseTypography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = BaseTypography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = BaseTypography.bodySmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = BaseTypography.labelLarge.copy(fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = BaseTypography.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = BaseTypography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
)

@Composable
fun RepoDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        shapes = RepoDeckShapes,
        typography = RepoDeckTypography,
        content = content,
    )
}
