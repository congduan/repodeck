package com.congduan.repodeck.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownCardTest {

    @Test
    fun segmentsForEmptyAndSingleBlock() {
        assertEquals(listOf(CardSegment(true, true)), markdownCardSegments(0, false))
        assertEquals(listOf(CardSegment(true, true)), markdownCardSegments(1, false))
        assertEquals(listOf(CardSegment(true, true)), markdownCardSegments(-1, false))
    }

    @Test
    fun segmentsForMultipleBlocks() {
        assertEquals(
            listOf(CardSegment(true, false), CardSegment(false, true)),
            markdownCardSegments(2, false),
        )
        assertEquals(
            listOf(CardSegment(true, false), CardSegment(false, false), CardSegment(false, true)),
            markdownCardSegments(3, false),
        )
    }

    @Test
    fun segmentsWithTruncationAddTrailingNotice() {
        assertEquals(
            listOf(CardSegment(true, false), CardSegment(false, true)),
            markdownCardSegments(1, true),
        )
        assertEquals(
            listOf(
                CardSegment(true, false),
                CardSegment(false, false),
                CardSegment(false, true),
            ),
            markdownCardSegments(2, true),
        )
        assertEquals(
            listOf(
                CardSegment(true, false),
                CardSegment(false, false),
                CardSegment(false, false),
                CardSegment(false, true),
            ),
            markdownCardSegments(3, true),
        )
    }

    @Test
    fun segmentsForEmptyTruncatedDocumentKeepPlaceholderAndNotice() {
        assertEquals(
            listOf(CardSegment(true, false), CardSegment(false, true)),
            markdownCardSegments(0, true),
        )
        assertEquals(
            listOf(CardSegment(true, false), CardSegment(false, true)),
            markdownCardSegments(-2, true),
        )
    }

    @Test
    fun headingIndexMatchesExactAnchor() {
        val blocks = MarkdownParser.parse("# Intro\n\n## Usage").blocks
        assertEquals(0, headingIndexForAnchor(blocks, "intro"))
        assertEquals(1, headingIndexForAnchor(blocks, "usage"))
    }

    @Test
    fun headingIndexDecodesPercentEncodedAnchor() {
        val blocks = MarkdownParser.parse("## Café & Tea\n\nBody").blocks
        assertEquals(0, headingIndexForAnchor(blocks, "caf%C3%A9-tea"))
    }

    @Test
    fun headingIndexIsCaseInsensitive() {
        val blocks = MarkdownParser.parse("# Intro\n\n## Usage").blocks
        assertEquals(1, headingIndexForAnchor(blocks, "USAGE"))
    }

    @Test
    fun headingIndexReturnsNullForUnknownAnchor() {
        val blocks = MarkdownParser.parse("# Intro\n\n## Usage").blocks
        assertNull(headingIndexForAnchor(blocks, "missing"))
    }

    @Test
    fun headingIndexUsesDuplicateHeadingSuffix() {
        val blocks = MarkdownParser.parse("## Setup\n\n## Setup\n\n## Setup\n\ntext").blocks
        assertEquals(0, headingIndexForAnchor(blocks, "setup"))
        assertEquals(1, headingIndexForAnchor(blocks, "setup-1"))
        assertEquals(2, headingIndexForAnchor(blocks, "setup-2"))
    }

    @Test
    fun headingIndexCountsNonHeadingBlocks() {
        val blocks = MarkdownParser.parse("# A\n\nparagraph\n\n## B").blocks
        assertEquals(2, headingIndexForAnchor(blocks, "b"))
    }

    @Test
    fun headingIndexFindsHeadingInsideQuote() {
        val blocks = MarkdownParser.parse("> ## Quoted Title\n\nparagraph").blocks
        assertEquals(0, headingIndexForAnchor(blocks, "quoted-title"))
    }

    @Test
    fun findHeadingAnchorReturnsCanonicalAnchorForNestedHeading() {
        val blocks = MarkdownParser.parse("intro\n\n> ### Deep Heading").blocks
        val found = findHeadingAnchor(blocks, "deep-heading")
        assertEquals(1, found?.blockIndex)
        assertEquals("deep-heading", found?.anchor)
        assertNull(findHeadingAnchor(blocks, "absent"))
    }

    @Test
    fun segmentSlotHeightAbsorbsGapAndNeverGoesNegative() {
        assertEquals(0, segmentSlotHeight(12, 12))
        assertEquals(0, segmentSlotHeight(8, 12))
        assertEquals(0, segmentSlotHeight(8, 16))
        assertEquals(28, segmentSlotHeight(40, 12))
        assertEquals(24, segmentSlotHeight(40, 16))
    }

    @Test
    fun cardStartIndexWhenFirstSegmentVisible() {
        val visible = listOf(
            3 to "repodeck.md:card-7#0",
            4 to "repodeck.md:card-7#1",
        )
        assertEquals(3, markdownCardStartIndex("card-7", visible))
    }

    @Test
    fun cardStartIndexWhenLaterSegmentVisible() {
        val visible = listOf(
            10 to "repodeck.md:card-7#2",
            11 to "repodeck.md:card-7#3",
        )
        assertEquals(8, markdownCardStartIndex("card-7", visible))
    }

    @Test
    fun cardStartIndexReturnsNullWhenCardMissing() {
        val visible = listOf(
            0 to "repodeck.md:card-8#0",
            1 to "repodeck.md:card-8#1",
        )
        assertNull(markdownCardStartIndex("card-7", visible))
        assertNull(markdownCardStartIndex("card-7", emptyList()))
    }

    @Test
    fun cardStartIndexIgnoresUnrelatedContentTypes() {
        val visible = listOf(
            0 to "repodeck.md:card-70#0",
            1 to null,
            2 to "header",
            5 to "repodeck.md:card-7#2",
        )
        assertEquals(3, markdownCardStartIndex("card-7", visible))
    }
}
