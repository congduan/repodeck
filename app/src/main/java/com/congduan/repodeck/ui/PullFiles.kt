package com.congduan.repodeck.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.congduan.repodeck.data.PullFile
import com.congduan.repodeck.ui.markdown.chunkCodeLines
import com.congduan.repodeck.ui.markdown.highlightCodeLines
import com.congduan.repodeck.ui.markdown.plainCodeLines
import com.congduan.repodeck.ui.markdown.rememberCodePalette
import com.congduan.repodeck.ui.markdown.visualWidthUnits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PullSectionBar(section: PullSection, fileCount: Int, onSelect: (PullSection) -> Unit) {
    val options = listOf(
        PullSection.Discussion to "Discussion",
        PullSection.Files to if (fileCount > 0) "Files changed ($fileCount)" else "Files changed",
    )
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (target, label) ->
            val selected = section == target
            Surface(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).selectable(
                    selected = selected,
                    onClick = { onSelect(target) },
                    role = Role.Tab,
                ),
                shape = MaterialTheme.shapes.medium,
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun PullFilesLoadingCard() {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                text = "Loading changed files…",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun pullFileStatusLabel(status: String): String = when (status.lowercase()) {
    "added" -> "Added"
    "removed" -> "Removed"
    "modified" -> "Modified"
    "renamed" -> "Renamed"
    "copied" -> "Copied"
    "changed" -> "Changed"
    "unchanged" -> "Unchanged"
    else -> status.trim().replaceFirstChar { it.uppercaseChar() }.ifBlank { "Changed" }
}

@Composable
fun PullFileCard(
    file: PullFile,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    val palette = rememberCodePalette()
    val status = file.status.lowercase()
    val badgeColor = when (status) {
        "added" -> palette.added
        "removed" -> palette.removed
        "modified", "changed" -> palette.hunk
        "renamed", "copied" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val displayName = if ((status == "renamed" || status == "copied") &&
        !file.previousFilename.isNullOrBlank() && file.previousFilename != file.filename
    ) {
        "${file.previousFilename} → ${file.filename}"
    } else {
        file.filename.ifBlank { "(unknown file)" }
    }
    val patch = file.patch
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                    contentDescription = if (expanded) "Collapse diff" else "Expand diff",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Surface(
                    color = badgeColor.copy(alpha = 0.14f),
                    shape = MaterialTheme.shapes.extraSmall,
                ) {
                    Text(
                        text = pullFileStatusLabel(file.status),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        maxLines = 1,
                    )
                }
                Text(
                    text = displayName,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "+${file.additions}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.added,
                        maxLines = 1,
                    )
                    Text(
                        text = "−${file.deletions}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.removed,
                        maxLines = 1,
                    )
                }
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (patch != null) {
                    val initial = remember(patch) { plainCodeLines(patch, maxLines = 1500) }
                    var highlighted by remember(patch) { mutableStateOf(initial) }
                    LaunchedEffect(patch, palette) {
                        highlighted = withContext(Dispatchers.Default) {
                            highlightCodeLines(patch, "diff", palette, maxLines = 1500)
                        }
                    }
                    val sharedScroll = remember(patch) { ScrollState(0) }
                    val codeStyle = MaterialTheme.typography.bodySmall
                    val codeTextStyle = codeStyle.copy(fontFamily = FontFamily.Monospace)
                    val measurer = rememberTextMeasurer()
                    val density = LocalDensity.current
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
                    val rows = remember(highlighted) { chunkCodeLines(highlighted.lines) }
                    val maxUnits = remember(rows) {
                        rows.maxOfOrNull { visualWidthUnits(it.text.text) } ?: 0
                    }
                    val rowWidth = charAdvance * maxUnits + 24.dp
                    SelectionContainer {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                            contentPadding = PaddingValues(bottom = 8.dp),
                        ) {
                            items(rows.size) { index ->
                                Box(Modifier.fillMaxWidth().horizontalScroll(sharedScroll)) {
                                    Text(
                                        text = rows[index].text,
                                        modifier = Modifier.width(rowWidth)
                                            .padding(horizontal = 12.dp, vertical = 1.dp),
                                        fontFamily = FontFamily.Monospace,
                                        style = codeStyle,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        softWrap = false,
                                    )
                                }
                            }
                            if (highlighted.truncated) {
                                item {
                                    Column(
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = "Preview limited to 1500 lines.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        OutlinedButton(
                                            onClick = onOpenExternal,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text("Open on GitHub") }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "No diff preview available (binary or too large file).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onOpenExternal,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Open on GitHub") }
                    }
                }
            }
        }
    }
}
