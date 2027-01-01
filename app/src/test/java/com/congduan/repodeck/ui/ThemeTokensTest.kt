package com.congduan.repodeck.ui

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTokensTest {

    private fun cornerDp(size: CornerSize): Float =
        size.toPx(Size(100f, 100f), Density(1f))

    @Test
    fun shapesUseUnifiedCornerTokens() {
        assertEquals(8f, cornerDp(RepoDeckShapes.extraSmall.topStart), 0.01f)
        assertEquals(12f, cornerDp(RepoDeckShapes.small.topStart), 0.01f)
        assertEquals(16f, cornerDp(RepoDeckShapes.medium.topStart), 0.01f)
        assertEquals(20f, cornerDp(RepoDeckShapes.large.topStart), 0.01f)
        assertEquals(28f, cornerDp(RepoDeckShapes.extraLarge.topStart), 0.01f)
    }

    @Test
    fun typographyKeepsBodyReadableAndLabelsCompact() {
        val type = RepoDeckTypography
        assertTrue(type.bodyMedium.fontSize.value >= 14f)
        assertTrue(type.bodySmall.fontSize.value >= 14f)
        assertTrue(type.bodyLarge.fontSize.value >= 14f)
        assertTrue(type.labelLarge.fontSize.value >= 14f)
        assertEquals(12f, type.labelMedium.fontSize.value, 0.01f)
        assertEquals(11f, type.labelSmall.fontSize.value, 0.01f)
        assertEquals(24f, type.headlineSmall.fontSize.value, 0.01f)
        assertTrue(type.bodyMedium.lineHeight.value >= 20f)
        assertTrue(type.labelMedium.fontSize.value < type.bodyMedium.fontSize.value)
    }
}
