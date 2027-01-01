package com.congduan.repodeck.ui

import android.widget.Toast
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.congduan.repodeck.ui.markdown.chunkCodeLines
import com.congduan.repodeck.ui.markdown.highlightCodeLines
import com.congduan.repodeck.ui.markdown.plainCodeLines
import com.congduan.repodeck.ui.markdown.rememberCodePalette
import com.congduan.repodeck.ui.markdown.visualWidthUnits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Virtualized source file viewer with background syntax highlighting and a copy action. */
@Composable
fun CodeFileCard(content: String, language: String?, modifier: Modifier = Modifier) {
    val palette = rememberCodePalette()
    val initial = remember(content) { plainCodeLines(content) }
    var highlighted by remember(content, language) { mutableStateOf(initial) }
    LaunchedEffect(content, language, palette) {
        highlighted = withContext(Dispatchers.Default) {
            highlightCodeLines(content, language, palette)
        }
    }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val codeStyle = MaterialTheme.typography.bodySmall
    val codeTextStyle = codeStyle.copy(fontFamily = FontFamily.Monospace)
    val lineNumberStyle = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val gutterWidth = with(density) {
        measurer.measure(
            text = AnnotatedString("0000"),
            style = lineNumberStyle.copy(fontFamily = FontFamily.Monospace),
            softWrap = false,
        ).size.width.toDp()
    } + 12.dp
    val rows = remember(highlighted) { chunkCodeLines(highlighted.lines) }
    val maxUnits = remember(rows) {
        rows.maxOfOrNull { visualWidthUnits(it.text.text) } ?: 0
    }
    val charAdvance = remember(codeTextStyle, density) {
        with(density) {
            measurer.measure(
                text = AnnotatedString("M"),
                style = codeTextStyle,
                softWrap = false,
                maxLines = 1,
            ).size.width.toDp()
        }
    }
    val widestRows = remember(rows, maxUnits) {
        rows.map { it to visualWidthUnits(it.text.text) }
            .filter { (_, units) -> units * 2 >= maxUnits }
            .sortedByDescending { (_, units) -> units }
            .take(16)
            .map { it.first }
    }
    val measuredCodeWidth = with(density) {
        widestRows.maxOfOrNull { row ->
            measurer.measure(
                text = row.text,
                style = codeTextStyle,
                softWrap = false,
                maxLines = 1,
            ).size.width.toDp()
        } ?: 0.dp
    }
    val codeWidth = maxOf(charAdvance * maxUnits, measuredCodeWidth)
    val contentWidth = gutterWidth + codeWidth + 16.dp
    val sharedScroll = remember(content) { ScrollState(0) }
    val listState = remember(content) { LazyListState() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = language?.takeIf { it.isNotBlank() }?.uppercase() ?: "Text",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(content))
                        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code",
                        modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SelectionContainer {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    items(rows.size) { index ->
                        val row = rows[index]
                        Box(Modifier.fillMaxWidth().horizontalScroll(sharedScroll)) {
                            Row(Modifier.width(contentWidth), verticalAlignment = Alignment.Top) {
                                Text(
                                    text = row.lineNumber?.toString()?.padStart(4).orEmpty(),
                                    modifier = Modifier.width(gutterWidth),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace,
                                    style = lineNumberStyle,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Text(
                                    text = row.text,
                                    fontFamily = FontFamily.Monospace,
                                    style = codeStyle,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    if (highlighted.truncated) {
                        item {
                            Text(
                                text = "Preview limited to 1500 lines.",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
