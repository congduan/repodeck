package com.congduan.repodeck.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeLinesTest {
    private val palette = CodePalette(
        keyword = Color(0xFFB31D28),
        string = Color(0xFF0A3069),
        number = Color(0xFF0550AE),
        comment = Color(0xFF57606A),
        annotation = Color(0xFF6639BA),
        tag = Color(0xFF116329),
        attribute = Color(0xFF0550AE),
        key = Color(0xFF0550AE),
        literal = Color(0xFF0550AE),
        function = Color(0xFF6639BA),
        added = Color(0xFF116329),
        removed = Color(0xFFB31D28),
        hunk = Color(0xFF0550AE),
    )

    @Test
    fun highlightKeepsLineCount() {
        val code = "val a = 1\nval b = 2\nfun main() {}"
        val result = highlightCodeLines(code, "kotlin", palette)
        assertEquals(3, result.lines.size)
        assertEquals(3, result.totalLines)
        assertFalse(result.truncated)
        assertEquals(code.lines(), result.lines.map { it.text })
    }

    @Test
    fun highlightTruncatesBeyondMaxLines() {
        val code = (1..20).joinToString("\n") { "val v$it = $it" }
        val result = highlightCodeLines(code, "kotlin", palette, maxLines = 5)
        assertEquals(5, result.lines.size)
        assertEquals(20, result.totalLines)
        assertTrue(result.truncated)
        assertEquals("val v5 = 5", result.lines[4].text)
    }

    @Test
    fun keywordAndCommentSpans() {
        val code = "val answer = 42\n// a comment\nfun greet() = \"hi\""
        val result = highlightCodeLines(code, "kotlin", palette)
        assertEquals(3, result.lines.size)
        assertTrue(result.lines[0].spanStyles.isNotEmpty())
        val commentSpans = result.lines[1].spanStyles
        assertTrue(commentSpans.isNotEmpty())
        assertTrue(commentSpans.any { it.item.fontStyle == FontStyle.Italic })
        assertTrue(result.lines[2].spanStyles.isNotEmpty())
    }

    @Test
    fun unknownLanguageAndEmptyContentFallBackToPlain() {
        val code = "plain text\nsecond line"
        val unknown = highlightCodeLines(code, "no-such-language", palette)
        assertEquals(2, unknown.lines.size)
        assertEquals(2, unknown.totalLines)
        assertFalse(unknown.truncated)
        assertTrue(unknown.lines.all { it.spanStyles.isEmpty() })
        assertEquals("plain text", unknown.lines[0].text)
        assertEquals("second line", unknown.lines[1].text)

        val empty = highlightCodeLines("", "kotlin", palette)
        assertEquals(1, empty.lines.size)
        assertEquals("", empty.lines[0].text)
        assertEquals(1, empty.totalLines)
        assertFalse(empty.truncated)
    }

    @Test
    fun plainCodeLinesMatchesInputWithoutStyles() {
        val code = "val a = 1\n\n// note"
        val plain = plainCodeLines(code)
        val expected = code.lines()
        assertEquals(expected.size, plain.lines.size)
        assertEquals(expected.size, plain.totalLines)
        assertFalse(plain.truncated)
        expected.forEachIndexed { index, line ->
            assertEquals(line, plain.lines[index].text)
            assertTrue(plain.lines[index].spanStyles.isEmpty())
        }

        val truncated = plainCodeLines(code, maxLines = 2)
        assertEquals(2, truncated.lines.size)
        assertEquals(3, truncated.totalLines)
        assertTrue(truncated.truncated)
    }

    @Test
    fun paletteIsConstructible() {
        val custom = palette.copy(keyword = Color(0xFF112233))
        assertEquals(Color(0xFF112233), custom.keyword)
        assertEquals(palette.comment, custom.comment)
    }

    @Test
    fun chunkCodeLinesKeepsShortLinesNumbered() {
        val lines = listOf(AnnotatedString("first"), AnnotatedString("second"), AnnotatedString(""))
        val rows = chunkCodeLines(lines, maxChars = 200)
        assertEquals(3, rows.size)
        assertEquals(listOf(1, 2, 3), rows.map { it.lineNumber })
        assertEquals(listOf("first", "second", ""), rows.map { it.text.text })
    }

    @Test
    fun chunkCodeLinesSplitsLongLinesAndRebasesSpans() {
        val original = "a".repeat(250)
        val styled = buildAnnotatedString {
            append(original)
            addStyle(SpanStyle(color = Color(0xFFFF0000)), 210, 220)
        }
        val rows = chunkCodeLines(listOf(AnnotatedString("head"), styled), maxChars = 100)
        assertEquals(4, rows.size)
        assertEquals(1, rows[0].lineNumber)
        assertEquals(2, rows[1].lineNumber)
        assertEquals(listOf(null, null), rows.drop(2).map { it.lineNumber })
        assertTrue(rows.all { it.text.length <= 100 })
        assertEquals(listOf(100, 100, 50), rows.drop(1).map { it.text.length })
        assertEquals(original, rows.drop(1).joinToString("") { it.text.text })
        val last = rows.last()
        val span = last.text.spanStyles.single { it.item.color == Color(0xFFFF0000) }
        assertEquals(10, span.start)
        assertEquals(20, span.end)
    }

    @Test(timeout = 5_000)
    fun chunkCodeLinesCoercesNonPositiveMaxChars() {
        val lines = listOf(AnnotatedString("abc"), AnnotatedString(""))
        val zero = chunkCodeLines(lines, maxChars = 0)
        assertEquals(listOf(1, null, null, 2), zero.map { it.lineNumber })
        assertEquals("abc", zero.take(3).joinToString("") { it.text.text })
        val negative = chunkCodeLines(lines, maxChars = -7)
        assertEquals("abc", negative.take(3).joinToString("") { it.text.text })
        assertTrue(chunkCodeLines(emptyList()).isEmpty())
    }

    @Test
    fun chunkCodeLinesDoesNotSplitSurrogatePairs() {
        val original = "😀".repeat(5)
        val rows = chunkCodeLines(listOf(AnnotatedString(original)), maxChars = 3)
        assertTrue(rows.size > 1)
        assertEquals(original, rows.joinToString("") { it.text.text })
        assertTrue(rows.all { it.text.text.isNotEmpty() })
        assertTrue(rows.none { Character.isHighSurrogate(it.text.text.last()) })
        assertTrue(rows.all { it.text.length <= 3 })

        val single = chunkCodeLines(listOf(AnnotatedString(original)), maxChars = 1)
        assertEquals(original, single.joinToString("") { it.text.text })
        assertTrue(single.none { Character.isHighSurrogate(it.text.text.last()) })
    }

    @Test
    fun chunkCodeLinesKeepsPairIntactWhenBoundaryFallsOnHighSurrogate() {
        val original = "ab😀cd😀ef"
        assertTrue(Character.isHighSurrogate(original[2]))
        assertTrue(Character.isHighSurrogate(original[6]))
        val rows = chunkCodeLines(listOf(AnnotatedString(original)), maxChars = 2)
        assertEquals(listOf("ab", "😀", "cd", "😀", "ef"), rows.map { it.text.text })
        assertEquals(original, rows.joinToString("") { it.text.text })
        rows.forEach { row ->
            val s = row.text.text
            assertTrue(s.isNotEmpty())
            assertFalse(Character.isHighSurrogate(s.last()))
            assertFalse(Character.isLowSurrogate(s.first()))
        }
    }

    @Test
    fun chunkCodeLinesBoundsVeryLongDiffLineRows() {
        val longLine = "+" + "x".repeat(10_000)
        val patch = "@@ -1 +1 @@\n-old\n$longLine"
        val highlighted = highlightCodeLines(patch, "diff", palette, maxLines = 1500)
        assertEquals(3, highlighted.lines.size)
        val rows = chunkCodeLines(highlighted.lines)
        assertEquals(listOf(1, 2, 3), rows.take(3).map { it.lineNumber })
        assertTrue(rows.drop(3).all { it.lineNumber == null })
        assertTrue(rows.all { it.text.length <= 200 })
        assertTrue(rows.all { visualWidthUnits(it.text.text) <= 400 })
        assertEquals(longLine, rows.drop(2).joinToString("") { it.text.text })
        assertTrue(rows.drop(2).all { row -> row.text.spanStyles.any { it.item.color == palette.added } })
    }

    @Test
    fun visualWidthUnitsWeightsAsciiTabsAndNonAscii() {
        assertEquals(3, visualWidthUnits("abc"))
        assertEquals(4, visualWidthUnits("\t"))
        assertEquals(6, visualWidthUnits("a\tb"))
        assertEquals(4, visualWidthUnits("中文"))
        assertEquals(7, visualWidthUnits("a中\t"))
        assertEquals(0, visualWidthUnits(""))
    }

    @Test
    fun lineEndingsAndTrailingNewlineMatchStringLinesSemantics() {
        val crlf = highlightCodeLines("a\r\nb", "kotlin", palette)
        assertEquals(listOf("a", "b"), crlf.lines.map { it.text })
        assertEquals(2, crlf.totalLines)
        assertEquals(listOf("a", "b"), plainCodeLines("a\rb").lines.map { it.text })
        assertEquals(listOf("a", "b"), plainCodeLines("a\r\nb").lines.map { it.text })

        val trailing = highlightCodeLines("a\n", "kotlin", palette)
        assertEquals(listOf("a", ""), trailing.lines.map { it.text })
        assertEquals(2, trailing.totalLines)
        assertFalse(trailing.truncated)
        assertEquals(listOf("a", ""), plainCodeLines("a\n").lines.map { it.text })
    }

    @Test
    fun nonPositiveMaxLinesProducesNoRows() {
        val code = "a\nb"
        val zero = highlightCodeLines(code, "kotlin", palette, maxLines = 0)
        assertTrue(zero.lines.isEmpty())
        assertEquals(2, zero.totalLines)
        assertTrue(zero.truncated)
        val negative = plainCodeLines(code, maxLines = -3)
        assertTrue(negative.lines.isEmpty())
        assertEquals(2, negative.totalLines)
        assertTrue(negative.truncated)
        val zeroPlain = plainCodeLines(code, maxLines = 0)
        assertTrue(zeroPlain.lines.isEmpty())
        assertTrue(zeroPlain.truncated)
    }
}
