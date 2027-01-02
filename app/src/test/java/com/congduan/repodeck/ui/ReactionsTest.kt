package com.congduan.repodeck.ui

import com.congduan.repodeck.data.REACTION_CONTENTS
import com.congduan.repodeck.data.ReactionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionsTest {
    @Test fun countForMapsEverySupportedContent() {
        val summary = ReactionSummary(
            totalCount = 36,
            plusOne = 1,
            minusOne = 2,
            laugh = 3,
            hooray = 4,
            confused = 5,
            heart = 6,
            rocket = 7,
            eyes = 8,
        )
        assertEquals(1, summary.countFor("+1"))
        assertEquals(2, summary.countFor("-1"))
        assertEquals(3, summary.countFor("laugh"))
        assertEquals(4, summary.countFor("hooray"))
        assertEquals(5, summary.countFor("confused"))
        assertEquals(6, summary.countFor("heart"))
        assertEquals(7, summary.countFor("rocket"))
        assertEquals(8, summary.countFor("eyes"))
        assertEquals(0, summary.countFor("sparkles"))
    }

    @Test fun visibleReactionsUsesCanonicalOrderAndSkipsZero() {
        val summary = ReactionSummary(totalCount = 5, eyes = 1, plusOne = 2, heart = 2)
        assertEquals(listOf("+1" to 2, "heart" to 2, "eyes" to 1), visibleReactions(summary))
        assertEquals(emptyList<Pair<String, Int>>(), visibleReactions(ReactionSummary()))
        assertEquals(emptyList<Pair<String, Int>>(), visibleReactions(null))
    }

    @Test fun emojiAndNamesCoverAllSupportedContents() {
        val emojis = listOf("👍", "👎", "😄", "🎉", "😕", "❤️", "🚀", "👀")
        val names = listOf("Thumbs up", "Thumbs down", "Laugh", "Hooray", "Confused", "Heart", "Rocket", "Eyes")
        REACTION_CONTENTS.forEachIndexed { index, content ->
            assertEquals(emojis[index], reactionEmoji(content))
            assertEquals(names[index], reactionName(content))
        }
        assertEquals("?", reactionEmoji("sparkles"))
    }

    @Test fun toggleMineAddsRemovesAndIsIdempotent() {
        val added = toggleMine(emptySet(), "heart", added = true)
        assertEquals(setOf("heart"), added)
        assertEquals(setOf("heart"), toggleMine(added, "heart", added = true))
        assertEquals(emptySet<String>(), toggleMine(added, "heart", added = false))
        assertEquals(emptySet<String>(), toggleMine(emptySet(), "heart", added = false))
        val two = toggleMine(added, "+1", added = true)
        assertEquals(setOf("heart", "+1"), two)
        assertTrue("heart" in two)
        assertFalse("-1" in two)
    }
}
