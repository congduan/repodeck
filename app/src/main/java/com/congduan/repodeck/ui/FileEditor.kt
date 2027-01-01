@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.congduan.repodeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.congduan.repodeck.ui.markdown.CodeHighlighter
import com.congduan.repodeck.ui.markdown.markdownCard
import com.congduan.repodeck.ui.markdown.rememberMarkdownCardState

internal enum class FilePreviewKind { Markdown, Code }

/** .md / .markdown (case-insensitive, judged by the final path segment) → Markdown; everything else → Code. */
internal fun filePreviewKind(path: String?): FilePreviewKind {
    val name = path?.substringAfterLast('/')?.lowercase().orEmpty()
    return if (name.endsWith(".md") || name.endsWith(".markdown")) {
        FilePreviewKind.Markdown
    } else {
        FilePreviewKind.Code
    }
}

/** True when the content differs from its initial value in any way, including surrounding whitespace. */
internal fun hasUnsavedFileChanges(initial: String, current: String): Boolean = current != initial

/** Matches the old dialog's commit-button rule: !busy && current.isNotBlank() && current != initial. */
@Suppress("UNUSED_PARAMETER")
internal fun canCommitFile(initial: String, current: String, message: String, busy: Boolean): Boolean =
    !busy && current.isNotBlank() && current != initial

@Composable
internal fun FileEditorScreen(
    title: String,
    path: String?,
    initial: String,
    mono: Boolean,
    busy: Boolean,
    placeholderMessage: String,
    branchHint: String,
    linkBase: String?,
    imageBase: String?,
    onLinkClick: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    var message by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var pendingLink by remember { mutableStateOf<String?>(null) }
    val dirty = hasUnsavedFileChanges(initial, text)
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    val requestClose: () -> Unit = {
        if (!busy) {
            if (dirty) confirmDiscard = true else onDismiss()
        }
    }

    Dialog(
        onDismissRequest = requestClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            windowInsets = WindowInsets(0, 0, 0, 0),
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background,
                            ),
                            navigationIcon = {
                                IconButton(onClick = requestClose) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = "Close editor",
                                    )
                                }
                            },
                            title = {
                                Text(
                                    title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold,
                                )
                            },
                            actions = {
                                TextButton(
                                    onClick = {
                                        if (canCommitFile(initial, text, message, busy)) onSave(text, message)
                                    },
                                    enabled = canCommitFile(initial, text, message, busy),
                                ) {
                                    if (busy) {
                                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text("Commit")
                                    }
                                }
                            },
                        )
                    },
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    containerColor = MaterialTheme.colorScheme.background,
                ) { inner ->
                    Column(Modifier.fillMaxSize().padding(inner)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = !preview,
                                onClick = { preview = false },
                                label = { Text("Edit") },
                            )
                            FilterChip(
                                selected = preview,
                                onClick = {
                                    if (!preview) focusManager.clearFocus()
                                    preview = true
                                },
                                label = { Text("Preview") },
                            )
                        }
                        if (!preview) {
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = message,
                                    onValueChange = { message = it },
                                    label = { Text("Commit message") },
                                    placeholder = { Text(placeholderMessage) },
                                    singleLine = true,
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = text,
                                    onValueChange = { text = it },
                                    label = { Text("Content") },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 280.dp),
                                    textStyle = TextStyle(
                                        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                                        fontSize = 14.sp,
                                    ),
                                )
                                Text(
                                    branchHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            PreviewContent(
                                text = text,
                                path = path,
                                linkBase = linkBase,
                                imageBase = imageBase,
                                onLinkClick = { url ->
                                    if (!busy) {
                                        if (dirty) pendingLink = url else {
                                            onDismiss()
                                            onLinkClick(url)
                                        }
                                    }
                                },
                                listState = listState,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDiscard || pendingLink != null) {
        AlertDialog(
            onDismissRequest = {
                confirmDiscard = false
                pendingLink = null
            },
            title = { Text("Discard changes?") },
            text = { Text("Your edits have not been committed and will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    val link = pendingLink
                    confirmDiscard = false
                    pendingLink = null
                    if (link != null) {
                        onDismiss()
                        onLinkClick(link)
                    } else {
                        onDismiss()
                    }
                }) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    pendingLink = null
                }) { Text("Keep editing") }
            },
        )
    }
}

@Composable
private fun PreviewContent(
    text: String,
    path: String?,
    linkBase: String?,
    imageBase: String?,
    onLinkClick: (String) -> Unit,
    listState: LazyListState,
) {
    if (text.isBlank()) {
        Text(
            "Nothing to preview.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        return
    }
    when (filePreviewKind(path)) {
        FilePreviewKind.Markdown -> {
            val mdState = rememberMarkdownCardState(
                source = text,
                linkBase = linkBase,
                imageBase = imageBase,
                onLinkClick = onLinkClick,
                listState = listState,
                segmentGap = 12.dp,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                markdownCard(mdState, segmentGap = 12.dp)
            }
        }

        FilePreviewKind.Code -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp),
            ) {
                item {
                    CodeFileCard(
                        text,
                        CodeHighlighter.languageForFileName(path?.substringAfterLast('/')),
                    )
                }
            }
        }
    }
}
