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
)

@Composable
private fun rememberCodePalette(): CodePalette {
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
