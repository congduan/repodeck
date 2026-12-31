@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.ui.text.ExperimentalTextApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package com.congduan.repodeck.ui.markdown

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import kotlinx.coroutines.launch
import java.net.URLDecoder

/** Optional handler so host screens can intercept links for in-app navigation. */
internal val LocalMarkdownLinkHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Heading anchor targets registered by the current Markdown card. */
private val LocalAnchorTargets = staticCompositionLocalOf<MutableMap<String, BringIntoViewRequester>> { mutableMapOf() }

/** Native Markdown card used for READMEs, issue/PR bodies and release notes. */
@Composable
fun MarkdownCard(
    source: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    linkBase: String? = null,
    imageBase: String? = null,
    onLinkClick: ((String) -> Unit)? = null,
) {
    val parsed = remember(source, linkBase, imageBase) { MarkdownParser.parse(source, linkBase = linkBase, imageBase = imageBase) }
    val scheme = MaterialTheme.colorScheme
    val anchorTargets = remember(parsed) { mutableMapOf<String, BringIntoViewRequester>() }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val wrappedLink: (String) -> Unit = { url ->
        if (url.startsWith("#")) {
            val raw = url.substring(1)
            val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            val candidates = listOf(raw, decoded)
            val target = candidates.firstNotNullOfOrNull { slug -> anchorTargets[slug] }
                ?: candidates.firstNotNullOfOrNull { slug ->
                    anchorTargets.entries.firstOrNull { it.key.equals(slug, ignoreCase = true) }?.value
                }
            if (target != null) scope.launch { target.bringIntoView() }
        } else {
            if (onLinkClick != null) onLinkClick(url) else uriHandler.openUri(url)
        }
    }
    CompositionLocalProvider(
        LocalMarkdownLinkHandler provides wrappedLink,
        LocalAnchorTargets provides anchorTargets,
    ) {
    Surface(
        modifier = modifier,
        color = if (compact) Color.Transparent else scheme.surface,
        shape = RoundedCornerShape(17.dp),
        border = if (compact) null else BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        SelectionContainer {
            Column(
                Modifier.fillMaxWidth().padding(if (compact) 0.dp else 17.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp),
            ) {
                parsed.blocks.forEach { block -> BlockView(block) }
                if (parsed.truncated) {
                    Text(
                        "Preview truncated. Open GitHub for the complete document.",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun BlockView(block: MdBlock) {
    val scheme = MaterialTheme.colorScheme
    when (block) {
        is MdBlock.Heading -> {
            val req = remember(block.anchor) { BringIntoViewRequester() }
            val targets = LocalAnchorTargets.current
            SideEffect {
                if (block.anchor.isNotEmpty()) targets[block.anchor] = req
            }
            Column(
                Modifier.bringIntoViewRequester(req),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val style = when (block.level) {
                    1 -> MaterialTheme.typography.headlineSmall
                    2 -> MaterialTheme.typography.titleLarge
                    3 -> MaterialTheme.typography.titleMedium
                    else -> MaterialTheme.typography.titleSmall
                }
                Text(
                    text = inlineText(block.inline),
                    style = style,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface,
                )
                if (block.level <= 2) HorizontalDivider(color = scheme.outlineVariant)
            }
        }

        is MdBlock.Paragraph -> Text(
            text = inlineText(block.inline),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
            lineHeight = 22.sp,
        )

        is MdBlock.CodeBlock -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(scheme.surfaceVariant).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    block.language?.takeIf { it.isNotBlank() } ?: "Text",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.primary,
                    modifier = Modifier.weight(1f),
                )
                if (block.truncated) {
                    Text(
                        "Partial preview",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                } else {
                    val context = LocalContext.current
                    val clipboard = LocalClipboardManager.current
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(block.code))
                            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code")
                    }
                }
            }
            val highlighted = rememberCodeText(block.code, block.language)
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Text(
                    highlighted,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurface,
                    softWrap = false,
                )
            }
        }

        is MdBlock.Quote -> Row(
            Modifier.height(IntrinsicSize.Min).padding(start = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.width(3.dp).fillMaxHeight()
                    .background(scheme.primary.copy(alpha = 0.55f), RoundedCornerShape(2.dp)),
            )
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                block.blocks.forEach { child -> BlockView(child) }
            }
        }

        is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            block.items.forEach { item -> ListItemRow(item) }
        }

        is MdBlock.Table -> {
            val widths = tableWidths(block)
            Column(
                Modifier.clip(RoundedCornerShape(10.dp))
                    .horizontalScroll(rememberScrollState()),
            ) {
                Row(Modifier.background(scheme.surfaceVariant)) {
                    block.headers.forEachIndexed { i, cell ->
                        TableCell(cell, widths.getOrElse(i) { 96.dp }, bold = true)
                    }
                }
                block.rows.forEach { row ->
                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
                    Row {
                        row.forEachIndexed { i, cell ->
                            TableCell(cell, widths.getOrElse(i) { 96.dp }, bold = false)
                        }
                    }
                }
            }
        }

        is MdBlock.Images -> FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            block.images.forEach { image -> MarkdownImage(image) }
        }

        MdBlock.Rule -> HorizontalDivider(color = scheme.outlineVariant)
    }
}

@Composable
private fun ListItemRow(item: MdListItem) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.padding(start = (item.depth * 14).dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        when {
            item.checked != null -> Icon(
                imageVector = if (item.checked) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                contentDescription = if (item.checked) "Done" else "Not done",
                tint = scheme.primary,
                modifier = Modifier.size(18.dp).padding(top = 2.dp),
            )
            item.ordered -> Text(
                "${item.number}.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.width(20.dp),
            )
            else -> Text(
                if (item.depth % 2 == 0) "•" else "◦",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.primary,
                modifier = Modifier.width(14.dp),
            )
        }
        Text(
            text = inlineText(item.inline),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
            lineHeight = 21.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun TableCell(cell: List<MdInline>, width: Dp, bold: Boolean) {
    Text(
        text = inlineText(cell),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = if (bold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.width(width).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

private fun tableWidths(table: MdBlock.Table): List<Dp> =
    table.headers.indices.map { c ->
        var maxLen = plainInline(table.headers[c]).length.coerceAtLeast(3)
        table.rows.forEach { row ->
            val cell = row.getOrNull(c) ?: return@forEach
            maxLen = maxOf(maxLen, plainInline(cell).length)
        }
        (maxLen * 7 + 24).coerceIn(76, 240).dp
    }

@Composable
private fun MarkdownImage(image: MdImage) {
    val uriHandler = LocalUriHandler.current
    val handler = LocalMarkdownLinkHandler.current
    val painter = rememberAsyncImagePainter(model = image.url)
    val state = painter.state
    val intrinsic = (state as? AsyncImagePainter.State.Success)?.painter?.intrinsicSize
    val ratio = if (intrinsic != null && intrinsic.width > 0f && intrinsic.height > 0f) {
        intrinsic.width / intrinsic.height
    } else {
        null
    }
    val badge = intrinsic != null && ratio != null && intrinsic.height <= 140f && ratio >= 2.2f
    val target = image.link
    val base = Modifier
        .clip(RoundedCornerShape(6.dp))
        .then(if (target != null) Modifier.clickable {
            if (handler != null) handler(target) else uriHandler.openUri(target)
        } else Modifier)

    when {
        state is AsyncImagePainter.State.Error -> Box(
            base.background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = image.alt.ifBlank { "Image" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        badge -> Image(
            painter = painter,
            contentDescription = image.alt,
            contentScale = ContentScale.Fit,
            modifier = base.height(28.dp).aspectRatio(ratio!!),
        )

        ratio != null -> Image(
            painter = painter,
            contentDescription = image.alt,
            contentScale = ContentScale.Fit,
            modifier = base.fillMaxWidth().aspectRatio(ratio.coerceIn(0.5f, 4f)),
        )

        else -> Box(
            base.fillMaxWidth().height(110.dp).background(MaterialTheme.colorScheme.surfaceVariant),
        )
    }
}

@Composable
private fun inlineText(inline: List<MdInline>): AnnotatedString {
    val scheme = MaterialTheme.colorScheme
    val codeBg = scheme.surfaceVariant
    val linkColor = scheme.primary
    val handler = LocalMarkdownLinkHandler.current
    val builder = AnnotatedString.Builder()
    inline.forEach { node ->
        when (node) {
            is MdInline.Text -> {
                val span = SpanStyle(
                    fontWeight = if (node.bold) FontWeight.Bold else null,
                    fontStyle = if (node.italic) FontStyle.Italic else null,
                    fontFamily = if (node.code) FontFamily.Monospace else null,
                    background = if (node.code) codeBg else Color.Unspecified,
                    color = if (node.url != null) linkColor else Color.Unspecified,
                    textDecoration = when {
                        node.url != null && node.strike -> TextDecoration.combine(
                            listOf(TextDecoration.Underline, TextDecoration.LineThrough),
                        )
                        node.url != null -> TextDecoration.Underline
                        node.strike -> TextDecoration.LineThrough
                        else -> null
                    },
                )
                if (node.url != null) {
                    val link = LinkAnnotation.Url(
                        url = node.url!!,
                        styles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                        linkInteractionListener = handler?.let { h ->
                            LinkInteractionListener { h(node.url) }
                        },
                    )
                    builder.withLink(link) {
                        withStyle(span) { append(node.text) }
                    }
                } else {
                    builder.withStyle(span) { append(node.text) }
                }
            }

            is MdInline.Image -> {
                val target = node.link ?: node.url
                val link = LinkAnnotation.Url(
                    url = target,
                    styles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                    linkInteractionListener = handler?.let { h ->
                        LinkInteractionListener { h(target) }
                    },
                )
                builder.withLink(link) {
                    withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                        append(if (node.alt.isBlank()) "[image]" else "[${node.alt}]")
                    }
                }
            }
        }
    }
    return builder.toAnnotatedString()
}
