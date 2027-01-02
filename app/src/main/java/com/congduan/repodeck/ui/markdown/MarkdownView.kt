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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import java.util.concurrent.atomic.AtomicInteger

/** Optional handler so host screens can intercept links for in-app navigation. */
internal val LocalMarkdownLinkHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Heading anchor targets registered by the current Markdown card. */
private val LocalAnchorTargets = staticCompositionLocalOf<MutableMap<String, BringIntoViewRequester>> { mutableMapOf() }

private val nextCardId = AtomicInteger(0)

internal const val MARKDOWN_BADGE_HEIGHT_DP = 28f
internal const val MARKDOWN_BADGE_MIN_TOUCH_DP = 48f

/** Returns the rendered badge height for a wide, short image, or null for a regular image. */
internal fun markdownBadgeHeight(width: Float, height: Float): Float? =
    if (width > 0f && height > 0f && height <= 140f && width / height >= 2.2f) {
        MARKDOWN_BADGE_HEIGHT_DP
    } else {
        null
    }

/** One card-shaped slice of a lazy Markdown card; only the outer edges are rounded. */
internal data class CardSegment(val roundedTop: Boolean, val roundedBottom: Boolean)

/**
 * Splits a Markdown card into per-block segments so each top-level block can be a lazy list item.
 * A truncated document gets an extra trailing segment for the notice.
 */
internal fun markdownCardSegments(blockCount: Int, truncated: Boolean): List<CardSegment> {
    val contentCount = when {
        blockCount > 0 -> blockCount
        truncated -> 1
        else -> 0
    }
    val total = contentCount + if (truncated) 1 else 0
    if (total == 0) return listOf(CardSegment(roundedTop = true, roundedBottom = true))
    return List(total) { index ->
        CardSegment(roundedTop = index == 0, roundedBottom = index == total - 1)
    }
}

/** A heading found anywhere in a document: its top-level block index and canonical anchor. */
internal data class HeadingAnchor(val blockIndex: Int, val anchor: String)

private fun collectHeadingAnchors(block: MdBlock, topIndex: Int, out: MutableList<HeadingAnchor>) {
    when (block) {
        is MdBlock.Heading -> out += HeadingAnchor(topIndex, block.anchor)
        is MdBlock.Quote -> block.blocks.forEach { collectHeadingAnchors(it, topIndex, out) }
        else -> Unit
    }
}

/**
 * Finds the heading matching [rawAnchor] anywhere in [blocks], including headings nested inside
 * quotes, and returns its top-level block index plus canonical anchor.
 */
internal fun findHeadingAnchor(blocks: List<MdBlock>, rawAnchor: String): HeadingAnchor? {
    val decoded = runCatching { URLDecoder.decode(rawAnchor, "UTF-8") }.getOrDefault(rawAnchor)
    val candidates = listOf(rawAnchor, decoded)
    val headings = mutableListOf<HeadingAnchor>()
    blocks.forEachIndexed { index, block -> collectHeadingAnchors(block, index, headings) }
    candidates.forEach { candidate ->
        headings.firstOrNull { it.anchor == candidate }?.let { return it }
    }
    candidates.forEach { candidate ->
        headings.firstOrNull { it.anchor.equals(candidate, ignoreCase = true) }?.let { return it }
    }
    return null
}

/** Top-level block index of the heading matching [rawAnchor], if any. */
internal fun headingIndexForAnchor(blocks: List<MdBlock>, rawAnchor: String): Int? =
    findHeadingAnchor(blocks, rawAnchor)?.blockIndex

/**
 * Slot height a card segment reports to its host list after it absorbs [gap] dp of list spacing.
 * A segment shorter than [gap] still fills the gap it overlaps so the card stays seamless.
 */
internal fun segmentSlotHeight(measuredHeight: Int, gap: Int): Int =
    (measuredHeight.coerceAtLeast(gap) - gap).coerceAtLeast(0)

/**
 * Finds the absolute item index of the first segment of the card that owns [cardId] among the
 * currently visible lazy items. Returns null when no segment of the card is visible.
 */
internal fun markdownCardStartIndex(cardId: String, visible: List<Pair<Int, String?>>): Int? {
    val prefix = "repodeck.md:$cardId#"
    for ((absoluteIndex, contentType) in visible) {
        if (contentType == null || !contentType.startsWith(prefix)) continue
        val relativeIndex = contentType.removePrefix(prefix).toIntOrNull() ?: continue
        return absoluteIndex - relativeIndex
    }
    return null
}

/** State shared by all lazy segments of one Markdown card. */
@Stable
class MarkdownCardState internal constructor(
    val parsed: ParsedMarkdown,
    val anchors: MutableMap<String, BringIntoViewRequester>,
    val cardId: String,
    val onLink: (String) -> Unit,
)

/**
 * Builds the shared state for a lazy Markdown card. Must be called from a composable scope outside
 * the target `LazyColumn` so the parsed blocks survive segment recycling.
 */
@Composable
fun rememberMarkdownCardState(
    source: String,
    linkBase: String? = null,
    imageBase: String? = null,
    onLinkClick: ((String) -> Unit)? = null,
    listState: LazyListState? = null,
    segmentGap: Dp = 0.dp,
): MarkdownCardState {
    val parsed = remember(source, linkBase, imageBase) {
        MarkdownParser.parse(source, linkBase = linkBase, imageBase = imageBase)
    }
    val anchors = remember(parsed) { mutableMapOf<String, BringIntoViewRequester>() }
    val cardId = remember { "card-${nextCardId.incrementAndGet()}" }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val currentOnLinkClick = rememberUpdatedState(onLinkClick)
    val currentListState = rememberUpdatedState(listState)
    // Non-first segments are drawn `segmentGap` above their slot (see markdownCard), so a plain
    // scroll-to-index would clip the heading; push the target down by the gap plus breathing room.
    val density = LocalDensity.current
    val anchorScrollOffset = remember(density, segmentGap) {
        -with(density) { (segmentGap + 8.dp).roundToPx() }
    }
    val onLink: (String) -> Unit = remember(parsed, anchors, cardId, scope, uriHandler, anchorScrollOffset) {
        { url ->
            if (url.startsWith("#")) {
                val raw = url.substring(1)
                val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
                val candidates = listOf(raw, decoded)
                val target = candidates.firstNotNullOfOrNull { slug -> anchors[slug] }
                    ?: candidates.firstNotNullOfOrNull { slug ->
                        anchors.entries.firstOrNull { it.key.equals(slug, ignoreCase = true) }?.value
                    }
                if (target != null) {
                    scope.launch { target.bringIntoView() }
                } else {
                    val state = currentListState.value
                    if (state != null) {
                        val headingIndex = findHeadingAnchor(parsed.blocks, raw)?.blockIndex
                        val start = markdownCardStartIndex(
                            cardId,
                            state.layoutInfo.visibleItemsInfo.map { it.index to it.contentType as? String },
                        )
                        if (headingIndex != null && start != null) {
                            val index = (start + headingIndex).coerceAtLeast(0)
                            scope.launch {
                                state.animateScrollToItem(index, anchorScrollOffset)
                            }
                        }
                    }
                }
            } else {
                val click = currentOnLinkClick.value
                if (click != null) click(url) else uriHandler.openUri(url)
            }
        }
    }
    return remember(parsed, anchors, cardId, onLink) {
        MarkdownCardState(parsed = parsed, anchors = anchors, cardId = cardId, onLink = onLink)
    }
}

/** Renders a Markdown card as one lazy item per top-level block. */
fun LazyListScope.markdownCard(
    state: MarkdownCardState,
    compact: Boolean = false,
    segmentGap: Dp = 0.dp,
) {
    val blockCount = state.parsed.blocks.size
    val segments = markdownCardSegments(blockCount, state.parsed.truncated)
    segments.forEachIndexed { index, segment ->
        item(contentType = "repodeck.md:${state.cardId}#$index") {
            // The outer LazyColumn already inserts `segmentGap` between items; pull non-first
            // segments up and shrink their reported height so card segments stay seamless.
            val gapModifier = if (index > 0 && segmentGap.value > 0f) {
                Modifier.layout { measurable, constraints ->
                    val gap = segmentGap.roundToPx()
                    // Short segments (a divider, an empty paragraph) must still cover the gap they
                    // overlap, otherwise the card background shows a hole where segments join.
                    val placeable = measurable.measure(
                        constraints.copy(minHeight = maxOf(constraints.minHeight, gap.coerceAtMost(constraints.maxHeight))),
                    )
                    layout(placeable.width, segmentSlotHeight(placeable.height, gap)) {
                        placeable.place(0, -gap)
                    }
                }
            } else {
                Modifier
            }
            MarkdownSegment(segment = segment, compact = compact, modifier = gapModifier) {
                val isHint = state.parsed.truncated && index == segments.lastIndex
                val block = if (isHint) null else state.parsed.blocks.getOrNull(index)
                when {
                    isHint -> Text(
                        "Preview truncated. Open GitHub for the complete document.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    block != null -> CompositionLocalProvider(
                        LocalMarkdownLinkHandler provides state.onLink,
                        LocalAnchorTargets provides state.anchors,
                    ) {
                        SelectionContainer { BlockView(block) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownSegment(
    segment: CardSegment,
    compact: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    if (compact) {
        Box(modifier.fillMaxWidth()) { content() }
        return
    }
    // Derive the segment radius from the medium shape token so background and stroke match.
    val density = LocalDensity.current
    val radius = with(density) {
        MaterialTheme.shapes.medium.topStart.toPx(Size(0f, 0f), density).toDp()
    }
    val shape = RoundedCornerShape(
        topStart = if (segment.roundedTop) radius else 0.dp,
        topEnd = if (segment.roundedTop) radius else 0.dp,
        bottomStart = if (segment.roundedBottom) radius else 0.dp,
        bottomEnd = if (segment.roundedBottom) radius else 0.dp,
    )
    val borderColor = scheme.outlineVariant
    val strokeWidth = 1.dp
    val padding = PaddingValues(
        start = 17.dp,
        end = 17.dp,
        top = if (segment.roundedTop) 17.dp else 5.dp,
        bottom = if (segment.roundedBottom) 17.dp else 5.dp,
    )
    Box(
        modifier
            .fillMaxWidth()
            .background(scheme.surface, shape)
            .drawBehind {
                val stroke = strokeWidth.toPx()
                val half = stroke / 2f
                val r = radius.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
                val left = half
                val right = size.width - half
                val top = half
                val bottom = size.height - half
                val path = Path()
                if (segment.roundedTop && segment.roundedBottom) {
                    val corner = CornerRadius(r, r)
                    path.addRoundRect(
                        RoundRect(
                            left = left, top = top, right = right, bottom = bottom,
                            topLeftCornerRadius = corner, topRightCornerRadius = corner,
                            bottomRightCornerRadius = corner, bottomLeftCornerRadius = corner,
                        ),
                    )
                } else if (segment.roundedTop) {
                    // Joining (bottom) edge is drawn flush so adjacent segments meet without a break.
                    path.moveTo(left, size.height)
                    path.lineTo(left, top + r)
                    path.arcTo(Rect(left, top, left + 2 * r, top + 2 * r), 180f, 90f, false)
                    path.lineTo(right - r, top)
                    path.arcTo(Rect(right - 2 * r, top, right, top + 2 * r), 270f, 90f, false)
                    path.lineTo(right, size.height)
                } else if (segment.roundedBottom) {
                    path.moveTo(left, 0f)
                    path.lineTo(left, bottom - r)
                    path.arcTo(Rect(left, bottom - 2 * r, left + 2 * r, bottom), 180f, -90f, false)
                    path.lineTo(right - r, bottom)
                    path.arcTo(Rect(right - 2 * r, bottom - 2 * r, right, bottom), 90f, -90f, false)
                    path.lineTo(right, 0f)
                } else {
                    path.moveTo(left, 0f)
                    path.lineTo(left, size.height)
                    path.moveTo(right, 0f)
                    path.lineTo(right, size.height)
                }
                drawPath(path, color = borderColor, style = Stroke(stroke))
            }
            .padding(padding),
    ) {
        content()
    }
}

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
            val found = findHeadingAnchor(parsed.blocks, raw)
            val target = found?.anchor?.let { anchorTargets[it] }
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
        shape = MaterialTheme.shapes.medium,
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
            DisposableEffect(block.anchor, targets) {
                if (block.anchor.isNotEmpty()) targets[block.anchor] = req
                onDispose {
                    if (block.anchor.isNotEmpty() && targets[block.anchor] === req) targets.remove(block.anchor)
                }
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

        is MdBlock.Paragraph -> ParagraphContent(block.inline)

        is MdBlock.CodeBlock -> Column(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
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
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code",
                            modifier = Modifier.size(17.dp), tint = scheme.onSurfaceVariant)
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
                Modifier.clip(MaterialTheme.shapes.extraSmall)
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
    val badgeHeight = intrinsic?.let { markdownBadgeHeight(it.width, it.height) }
    val target = image.link
    val openLink: (() -> Unit)? = target?.let { link ->
        { if (handler != null) handler(link) else uriHandler.openUri(link) }
    }
    val shape = MaterialTheme.shapes.extraSmall
    val base = Modifier
        .clip(shape)
        .then(if (openLink != null) Modifier.clickable(onClick = openLink) else Modifier)

    when {
        state is AsyncImagePainter.State.Error -> Box(
            base
                .then(
                    if (openLink != null) {
                        Modifier.sizeIn(
                            minWidth = MARKDOWN_BADGE_MIN_TOUCH_DP.dp,
                            minHeight = MARKDOWN_BADGE_MIN_TOUCH_DP.dp,
                        )
                    } else {
                        Modifier
                    },
                )
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = image.alt.ifBlank { "Image" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        badgeHeight != null && ratio != null -> {
            if (openLink != null) {
                Box(
                    modifier = Modifier
                        .sizeIn(
                            minWidth = MARKDOWN_BADGE_MIN_TOUCH_DP.dp,
                            minHeight = MARKDOWN_BADGE_MIN_TOUCH_DP.dp,
                        )
                        .clip(shape)
                        .clickable(onClick = openLink),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painter,
                        contentDescription = image.alt,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.clip(shape).height(badgeHeight.dp).aspectRatio(ratio),
                    )
                }
            } else {
                Image(
                    painter = painter,
                    contentDescription = image.alt,
                    contentScale = ContentScale.Fit,
                    modifier = base.height(badgeHeight.dp).aspectRatio(ratio),
                )
            }
        }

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
private fun ParagraphContent(inline: List<MdInline>) {
    val scheme = MaterialTheme.colorScheme
    if (inline.none { it is MdInline.Image }) {
        Text(
            text = inlineText(inline),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
            lineHeight = 22.sp,
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val texts = mutableListOf<MdInline>()
        val images = mutableListOf<MdInline.Image>()
        @Composable
        fun flushText() {
            if (texts.isEmpty()) return
            Text(
                text = inlineText(texts.toList()),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
                lineHeight = 22.sp,
            )
            texts.clear()
        }
        @Composable
        fun flushImages() {
            if (images.isEmpty()) return
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                images.forEach { image -> MarkdownImage(MdImage(image.alt, image.url, image.link)) }
            }
            images.clear()
        }
        inline.forEach { node ->
            if (node is MdInline.Image) {
                flushText()
                images += node
            } else {
                flushImages()
                texts += node
            }
        }
        flushText()
        flushImages()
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
