package com.congduan.repodeck.ui.markdown

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle

@Immutable
data class CodePalette(
    val keyword: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val annotation: Color,
    val tag: Color,
    val attribute: Color,
    val key: Color,
    val literal: Color,
    val function: Color,
    val added: Color,
    val removed: Color,
    val hunk: Color,
)

private val LightCodePalette = CodePalette(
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

private val DarkCodePalette = CodePalette(
    keyword = Color(0xFFFF7B72),
    string = Color(0xFFA5D6FF),
    number = Color(0xFF79C0FF),
    comment = Color(0xFFA0AAB4),
    annotation = Color(0xFFD2A8FF),
    tag = Color(0xFF7EE787),
    attribute = Color(0xFF79C0FF),
    key = Color(0xFF79C0FF),
    literal = Color(0xFF79C0FF),
    function = Color(0xFFD2A8FF),
    added = Color(0xFF7EE787),
    removed = Color(0xFFFF7B72),
    hunk = Color(0xFF79C0FF),
)

@Composable
internal fun rememberCodePalette(): CodePalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (dark) DarkCodePalette else LightCodePalette
}

private fun styleFor(kind: CodeTokenKind, palette: CodePalette): SpanStyle = when (kind) {
    CodeTokenKind.KEYWORD -> SpanStyle(color = palette.keyword)
    CodeTokenKind.STRING -> SpanStyle(color = palette.string)
    CodeTokenKind.NUMBER -> SpanStyle(color = palette.number)
    CodeTokenKind.COMMENT -> SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic)
    CodeTokenKind.ANNOTATION -> SpanStyle(color = palette.annotation)
    CodeTokenKind.TAG -> SpanStyle(color = palette.tag)
    CodeTokenKind.ATTRIBUTE -> SpanStyle(color = palette.attribute)
    CodeTokenKind.KEY -> SpanStyle(color = palette.key)
    CodeTokenKind.LITERAL -> SpanStyle(color = palette.literal)
    CodeTokenKind.FUNCTION -> SpanStyle(color = palette.function)
    CodeTokenKind.ADDED -> SpanStyle(color = palette.added)
    CodeTokenKind.REMOVED -> SpanStyle(color = palette.removed)
    CodeTokenKind.HUNK -> SpanStyle(color = palette.hunk)
}

private fun buildHighlighted(text: String, tokens: List<CodeToken>, palette: CodePalette): AnnotatedString {
    if (tokens.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        tokens.forEach { token ->
            val start = token.start.coerceIn(0, text.length)
            val end = token.end.coerceIn(0, text.length)
            if (start < end) addStyle(styleFor(token.kind, palette), start, end)
        }
    }
}

data class HighlightedCode(
    val lines: List<AnnotatedString>,
    val totalLines: Int,
    val truncated: Boolean,
)

data class CodeDisplayLine(val lineNumber: Int?, val text: AnnotatedString)

/** Splits logical lines wider than maxChars into continuation rows; only the first chunk carries a line number. */
fun chunkCodeLines(lines: List<AnnotatedString>, maxChars: Int = 200): List<CodeDisplayLine> {
    if (lines.isEmpty()) return emptyList()
    val limit = maxChars.coerceAtLeast(1)
    val out = ArrayList<CodeDisplayLine>()
    lines.forEachIndexed { index, line ->
        val length = line.length
        if (length <= limit) {
            out += CodeDisplayLine(index + 1, line)
        } else {
            var start = 0
            var first = true
            while (start < length) {
                var end = minOf(start + limit, length)
                if (end < length && Character.isLowSurrogate(line[end])) {
                    val back = end - 1
                    if (back > start) {
                        end = back
                    } else {
                        // Cannot shrink without producing an empty chunk; include the low surrogate instead.
                        end = minOf(end + 1, length)
                    }
                }
                out += CodeDisplayLine(if (first) index + 1 else null, line.subSequence(start, end))
                start = end
                first = false
            }
        }
    }
    return out
}

/** Monospace width units: ASCII = 1, tab = 4, any non-ASCII char = 2. */
fun visualWidthUnits(text: CharSequence): Int {
    var units = 0
    for (ch in text) {
        units += when {
            ch == '\t' -> 4
            ch.code < 128 -> 1
            else -> 2
        }
    }
    return units
}

/** Pure, background-safe highlighting of a full file preview. Keeps at most [maxLines] lines. */
fun highlightCodeLines(
    content: String,
    language: String?,
    palette: CodePalette,
    maxLines: Int = 1500,
): HighlightedCode {
    val allLines = content.lines()
    val total = allLines.size
    val limit = maxLines.coerceAtLeast(0)
    val shown = allLines.take(limit)
    val truncated = total > limit
    if (shown.isEmpty()) return HighlightedCode(emptyList(), total, truncated)
    val preview = shown.joinToString("\n")
    val tokens = CodeHighlighter.tokenize(preview, language)
    val tokensByLine = CodeHighlighter.tokensByLine(preview, tokens)
    val lines = shown.mapIndexed { index, line ->
        buildHighlighted(line, tokensByLine.getOrNull(index).orEmpty(), palette)
    }
    return HighlightedCode(lines, total, truncated)
}

/** Plain, unhighlighted lines used as the immediate first frame before background highlighting finishes. */
fun plainCodeLines(content: String, maxLines: Int = 1500): HighlightedCode {
    val allLines = content.lines()
    val total = allLines.size
    val limit = maxLines.coerceAtLeast(0)
    val shown = allLines.take(limit)
    return HighlightedCode(shown.map { AnnotatedString(it) }, total, total > limit)
}

@Composable
fun rememberCodeText(code: String, language: String?): AnnotatedString {
    val palette = rememberCodePalette()
    return remember(code, language, palette) {
        buildHighlighted(code, CodeHighlighter.tokenize(code, language), palette)
    }
}

@Composable
fun rememberCodeLine(
    line: String,
    lineIndex: Int,
    tokensByLine: List<List<CodeToken>>,
    language: String?,
): AnnotatedString {
    val palette = rememberCodePalette()
    val lineTokens = tokensByLine.getOrNull(lineIndex)
    return remember(line, lineIndex, tokensByLine, language, palette) {
        buildHighlighted(line, lineTokens.orEmpty(), palette)
    }
}
