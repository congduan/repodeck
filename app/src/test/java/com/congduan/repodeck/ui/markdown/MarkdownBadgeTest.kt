package com.congduan.repodeck.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownBadgeTest {

    @Test
    fun wideShortImagesUseBadgeHeight() {
        assertEquals(MARKDOWN_BADGE_HEIGHT_DP, markdownBadgeHeight(200f, 40f)!!, 0f)
        assertEquals(MARKDOWN_BADGE_HEIGHT_DP, markdownBadgeHeight(300f, 100f)!!, 0f)
        assertEquals(28f, markdownBadgeHeight(200f, 40f)!!, 0f)
        assertEquals(28f, markdownBadgeHeight(350f, 140f)!!, 0f)
    }

    @Test
    fun squareTallAndZeroDimensionsAreNotBadges() {
        assertNull(markdownBadgeHeight(100f, 100f))
        assertNull(markdownBadgeHeight(40f, 200f))
        assertNull(markdownBadgeHeight(0f, 40f))
        assertNull(markdownBadgeHeight(200f, 0f))
        assertNull(markdownBadgeHeight(0f, 0f))
        assertNull(markdownBadgeHeight(-200f, 40f))
        assertNull(markdownBadgeHeight(200f, 141f))
        assertNull(markdownBadgeHeight(219f, 100f))
    }

    @Test
    fun badgeTouchTargetMeetsMinimum() {
        assertTrue(MARKDOWN_BADGE_HEIGHT_DP < MARKDOWN_BADGE_MIN_TOUCH_DP)
        assertTrue(MARKDOWN_BADGE_MIN_TOUCH_DP >= 48f)
        assertEquals(48f, MARKDOWN_BADGE_MIN_TOUCH_DP, 0f)
    }
}
