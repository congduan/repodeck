package com.congduan.repodeck.ui.markdown

/**
 * Small, dependency-free Markdown parser used to render GitHub content natively.
 * Produces a block/inline tree; rendering (and truncation) stays in Compose.
 */
sealed interface MdInline {
    data class Text(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strike: Boolean = false,
        val code: Boolean = false,
        val url: String? = null,
    ) : MdInline

    data class Image(val alt: String, val url: String, val link: String? = null) : MdInline
}

enum class MdAlign { Start, Center, End }

sealed interface MdBlock {
    data class Heading(val level: Int, val inline: List<MdInline>, val anchor: String = "") : MdBlock
    data class Paragraph(val inline: List<MdInline>) : MdBlock
    data class CodeBlock(val language: String?, val code: String, val truncated: Boolean = false) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class ListBlock(val items: List<MdListItem>) : MdBlock
    data class Table(
        val headers: List<List<MdInline>>,
        val rows: List<List<List<MdInline>>>,
        val aligns: List<MdAlign>,
    ) : MdBlock
    data class Images(val images: List<MdImage>) : MdBlock
    data object Rule : MdBlock
}

data class MdListItem(
    val depth: Int,
    val ordered: Boolean,
    val number: Int,
    val checked: Boolean?,
    val inline: List<MdInline>,
)

data class MdImage(val alt: String, val url: String, val link: String? = null)

data class ParsedMarkdown(val blocks: List<MdBlock>, val truncated: Boolean)

object MarkdownParser {
    const val DEFAULT_MAX_CHARS = 24_000

    fun parse(
        source: String,
        maxChars: Int = DEFAULT_MAX_CHARS,
        linkBase: String? = null,
        imageBase: String? = null,
    ): ParsedMarkdown {
        val normalized = source.replace("\r\n", "\n").replace('\r', '\n').trimStart('\uFEFF')
        val truncated = normalized.length > maxChars
        val slice = if (truncated) normalized.take(maxChars) else normalized
        val ctx = ParseContext(linkBase, imageBase)
        val lines = preprocess(slice, ctx)
        val blocks = BlockParser(ctx, inputTruncated = truncated).parse(lines)
        return ParsedMarkdown(assignHeadingAnchors(blocks, mutableMapOf()), truncated)
    }
}

/** Builds a GitHub-style heading slug: lowercase, keep letters/digits/`-`/`_`, whitespace to `-`. */
internal fun headingSlug(text: String): String {
    val sb = StringBuilder()
    var pendingDash = false
    for (ch in text.trim().lowercase()) {
        when {
            ch.isLetterOrDigit() || ch == '-' || ch == '_' -> {
                if (pendingDash && sb.isNotEmpty()) sb.append('-')
                pendingDash = false
                sb.append(ch)
            }
            ch.isWhitespace() -> if (sb.isNotEmpty()) pendingDash = true
            else -> Unit
        }
    }
    return sb.toString().ifEmpty { "section" }
}

private fun assignHeadingAnchors(blocks: List<MdBlock>, counts: MutableMap<String, Int>): List<MdBlock> =
    blocks.map { block ->
        when (block) {
            is MdBlock.Heading -> {
                val base = headingSlug(plainInline(block.inline))
                val seen = counts.getOrDefault(base, 0)
                counts[base] = seen + 1
                block.copy(anchor = if (seen == 0) base else "$base-$seen")
            }
            is MdBlock.Quote -> block.copy(blocks = assignHeadingAnchors(block.blocks, counts))
            else -> block
        }
    }

internal class ParseContext(val linkBase: String? = null, val imageBase: String? = null) {
    val links = mutableMapOf<String, String>()
}

private val EXPLICIT_SCHEME_RE = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

/** Resolves absolute and relative URLs against a base; rejects script/data schemes. */
internal fun resolveUrl(raw: String, base: String?, image: Boolean = false): String? {
    val dest = raw.trim().trim('<', '>').trim()
    if (dest.isEmpty()) return null
    cleanUrl(dest)?.let { return it }
    val lower = dest.lowercase()
    if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("vbscript:")) return null
    if (dest.startsWith("#")) {
        if (image) return null
        val frag = dest.substring(1)
        return if (frag.isEmpty()) null else "#$frag"
    }
    val schemeMatch = EXPLICIT_SCHEME_RE.find(dest)
    if (schemeMatch != null) {
        val scheme = schemeMatch.value.dropLast(1).lowercase()
        if (scheme != "http" && scheme != "https" && scheme != "mailto") return null
    }
    if (dest.startsWith("//")) return cleanUrl("https:$dest")
    val b = base ?: return null
    val suffixAt = dest.indexOfFirst { it == '?' || it == '#' }
    val pathPart = if (suffixAt < 0) dest else dest.substring(0, suffixAt)
    val suffix = if (suffixAt < 0) "" else dest.substring(suffixAt)
    val baseClean = b.substringBefore('#').substringBefore('?')
    val schemeIdx = baseClean.indexOf("://")
    val prefix: String
    val basePath: String
    if (schemeIdx >= 0) {
        val hostStart = schemeIdx + 3
        val hostEnd = baseClean.indexOf('/', hostStart).let { if (it < 0) baseClean.length else it }
        prefix = baseClean.substring(0, hostEnd)
        basePath = baseClean.substring(hostEnd)
    } else {
        prefix = ""
        basePath = baseClean
    }
    val segments = ArrayDeque<String>()
    basePath.split('/').forEach { if (it.isNotEmpty()) segments.addLast(it) }
    pathPart.split('/').forEach { seg ->
        when (seg) {
            "", "." -> Unit
            ".." -> if (segments.isNotEmpty()) segments.removeLast()
            else -> segments.addLast(seg)
        }
    }
    return "$prefix/${segments.joinToString("/")}$suffix"
}

internal fun isDangerousUrl(raw: String): Boolean {
    val lower = raw.trim().trim('<', '>').lowercase()
    return lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("vbscript:")
}

fun cleanUrl(raw: String): String? {
    var url = raw.trim().trim('<', '>').trim()
    if (url.isEmpty()) return null
    if (url.startsWith("//")) url = "https:$url"
    val lower = url.lowercase()
    return if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mailto:")) url else null
}

fun plainInline(inline: List<MdInline>): String = buildString {
    inline.forEach { node ->
        when (node) {
            is MdInline.Text -> append(node.text)
            is MdInline.Image -> append(node.alt)
        }
    }
}

private val COMMENT_RE = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val IMG_TAG_RE = Regex("<img\\b([^>]*)>", RegexOption.IGNORE_CASE)
private val A_TAG_RE = Regex(
    "<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val SUMMARY_RE = Regex("<summary[^>]*>(.*?)</summary>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val BR_RE = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val AUTOLINK_HTML_RE = Regex("<((?:https?|mailto):[^>\\s]+)>", RegexOption.IGNORE_CASE)
private val TAG_RE = Regex("</?[a-zA-Z][^>]*>")
private val REF_DEF_RE = Regex("^\\s{0,3}\\[([^\\]]+)]:\\s*(\\S+)(?:\\s+[\"'(].*)?\\s*$")
private val NEWLINE_GAP_RE = Regex("\\s*\\n+\\s*")
private val SRC_ATTR_RE = Regex("src\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val ALT_ATTR_RE = Regex("alt\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)

private fun imgTagMarkdown(attrs: String): String? {
    val src = SRC_ATTR_RE.find(attrs)?.groupValues?.get(1) ?: return null
    val alt = ALT_ATTR_RE.find(attrs)?.groupValues?.get(1).orEmpty()
    return "![$alt]($src)"
}

private fun preprocess(source: String, ctx: ParseContext): List<String> {
    val raw = source.split('\n')
    var start = 0
    if (raw.isNotEmpty() && raw[0].trim() == "---") {
        var end = 1
        while (end < raw.size && raw[end].trim() != "---") end++
        if (end < raw.size) start = end + 1
    }
    val out = ArrayList<String>(raw.size)
    val prose = ArrayList<String>()
    fun flushProse() {
        if (prose.isEmpty()) return
        out += transformProse(prose.joinToString("\n"), ctx)
        prose.clear()
    }
    var fenceMarker: String? = null
    var fenceQuoteDepth = 0
    var quotePrevBlank = false
    var inComment = false
    var i = start
    while (i < raw.size) {
        val line = raw[i]
        val marker = fenceMarker
        if (marker == null) {
            val (visibleRaw, nextComment) = stripHtmlComments(line, inComment)
            inComment = nextComment
            val visible = transformInlineMarkup(visibleRaw)
            val (stripped, depth) = stripQuoteMarkers(visible)
            val open = FENCE_RE.matchEntire(stripped.trim())
            if (open != null) {
                flushProse()
                fenceMarker = open.groupValues[1]
                fenceQuoteDepth = depth
                quotePrevBlank = false
                out += visible.trimEnd(' ', '\t')
            } else {
                prose += visibleRaw
            }
            i++
        } else {
            val (stripped, depth) = stripQuoteMarkers(line, fenceQuoteDepth)
            if (depth >= fenceQuoteDepth) {
                if (isFenceClose(stripped.trim(), marker)) {
                    out += line.trimEnd(' ', '\t')
                    fenceMarker = null
                    fenceQuoteDepth = 0
                    quotePrevBlank = false
                } else {
                    out += line
                    quotePrevBlank = stripped.isBlank()
                }
                i++
            } else {
                val trimmed = stripped.trim()
                if (trimmed.isNotEmpty() && !isBlockStartLine(trimmed) && !quotePrevBlank) {
                    out += line
                    quotePrevBlank = false
                    i++
                } else {
                    fenceMarker = null
                    fenceQuoteDepth = 0
                    quotePrevBlank = false
                }
            }
        }
    }
    flushProse()
    return out
}

/** Strips up to [maxDepth] leading blockquote markers (`>` plus one optional space). */
private fun stripQuoteMarkers(line: String, maxDepth: Int = Int.MAX_VALUE): Pair<String, Int> {
    var s = line
    var depth = 0
    while (depth < maxDepth) {
        var i = 0
        while (i < s.length && s[i].isWhitespace()) i++
        if (i < s.length && s[i] == '>') {
            var next = i + 1
            if (next < s.length && s[next] == ' ') next++
            s = s.substring(next)
            depth++
        } else {
            break
        }
    }
    return s to depth
}

/** Removes HTML comment spans from [line], returning the visible text and the comment state at end of line. */
private fun stripHtmlComments(line: String, open: Boolean): Pair<String, Boolean> {
    val sb = StringBuilder(line.length)
    var state = open
    var i = 0
    while (i < line.length) {
        if (!state) {
            val idx = line.indexOf("<!--", i)
            if (idx < 0) {
                sb.append(line, i, line.length)
                break
            }
            sb.append(line, i, idx)
            state = true
            i = idx + 4
        } else {
            val idx = line.indexOf("-->", i)
            if (idx < 0) break
            state = false
            i = idx + 3
        }
    }
    return sb.toString() to state
}

private fun transformInlineMarkup(text: String): String {
    var result = COMMENT_RE.replace(text, "")
    result = IMG_TAG_RE.replace(result) { m -> imgTagMarkdown(m.groupValues[1])?.let { "\n$it\n" } ?: "" }
    result = A_TAG_RE.replace(result) { m ->
        // Anchors often wrap an <img> and copy across several lines (e.g. sponsor logos).
        // Collapse to one line so the generated Markdown link stays intact as a single paragraph.
        val label = m.groupValues[2].replace(NEWLINE_GAP_RE, " ").trim()
        val href = m.groupValues[1].trim()
        if (label.isEmpty() || href.isEmpty()) "" else "[$label]($href)"
    }
    result = SUMMARY_RE.replace(result) { m -> "**${m.groupValues[1].trim()}**" }
    result = BR_RE.replace(result, "\n\n")
    result = AUTOLINK_HTML_RE.replace(result) { m -> val u = m.groupValues[1]; "[$u]($u)" }
    result = TAG_RE.replace(result, "")
    return result
}

private fun transformProse(chunk: String, ctx: ParseContext): List<String> {
    val text = transformInlineMarkup(chunk)

    val lines = text.split('\n')
    val out = ArrayList<String>(lines.size)
    for (rawLine in lines) {
        val line = rawLine.trimEnd(' ', '\t')
        val ref = REF_DEF_RE.matchEntire(line)
        if (ref != null) {
            val url = cleanUrl(ref.groupValues[2])
            if (url != null) ctx.links[ref.groupValues[1].trim().lowercase()] = url
            continue
        }
        out += line
    }
    return out
}

private fun isFenceClose(candidate: String, marker: String): Boolean =
    candidate.length >= marker.length && candidate.all { it == marker[0] }

private val FENCE_RE = Regex("^(`{3,}|~{3,})\\s*([^`]*)$")
private val HEADING_RE = Regex("^(#{1,6})\\s+(.*)$")
private val CLOSING_HASHES_RE = Regex("\\s+#+\\s*$")
private val RULE_RE = Regex("^([-*_])(\\s*\\1){2,}$")
private val SETEXT_RE = Regex("^(=+|-+)$")
private val LIST_RE = Regex("^([ \\t]*)([-*+]|\\d{1,9}[.)])\\s+(?:\\[([ xX])]\\s+)?(.*)$")
private val TABLE_SEP_RE = Regex("^\\s*\\|?\\s*:?-{1,}:?\\s*(\\|\\s*:?-{1,}:?\\s*)+\\|?\\s*$")

private fun isBlockStartLine(trimmed: String): Boolean =
    FENCE_RE.matches(trimmed) || HEADING_RE.matches(trimmed) || RULE_RE.matches(trimmed) ||
        trimmed.startsWith(">") || LIST_RE.matches(trimmed)

private class BlockParser(
    private val ctx: ParseContext,
    private val inputTruncated: Boolean = false,
) {
    private val inline = InlineParser(ctx)

    fun parse(lines: List<String>): List<MdBlock> {
        val out = mutableListOf<MdBlock>()
        var idx = 0
        while (idx < lines.size) {
            val rawLine = lines[idx]
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                idx++
                continue
            }

            val fence = FENCE_RE.matchEntire(trimmed)
            if (fence != null) {
                val marker = fence.groupValues[1]
                val lang = fence.groupValues[2].trim().ifEmpty { null }
                idx++
                val code = mutableListOf<String>()
                while (idx < lines.size && !isFenceClose(lines[idx].trim(), marker)) {
                    code += lines[idx]
                    idx++
                }
                var closed = false
                if (idx < lines.size) {
                    idx++
                    closed = true
                }
                out += MdBlock.CodeBlock(
                    lang,
                    code.joinToString("\n"),
                    truncated = inputTruncated && !closed,
                )
                continue
            }

            val heading = HEADING_RE.matchEntire(trimmed)
            if (heading != null) {
                val level = heading.groupValues[1].length.coerceIn(1, 6)
                val content = heading.groupValues[2].replace(CLOSING_HASHES_RE, "").trim()
                out += MdBlock.Heading(level, inline.parse(content))
                idx++
                continue
            }

            if (RULE_RE.matches(trimmed)) {
                out += MdBlock.Rule
                idx++
                continue
            }

            if (trimmed.startsWith(">")) {
                val quoted = mutableListOf<String>()
                while (idx < lines.size) {
                    val rawLine = lines[idx]
                    val t = rawLine.trim()
                    if (t.startsWith(">")) {
                        quoted += stripQuoteMarkers(rawLine, 1).first
                        idx++
                    } else if (t.isNotEmpty() && !isBlockStart(t) && quoted.isNotEmpty() && quoted.last().isNotBlank()) {
                        quoted += rawLine
                        idx++
                    } else {
                        break
                    }
                }
                val quoteEndsDocument = idx >= lines.size ||
                    (inputTruncated && (idx until lines.size).all { lines[it].isBlank() })
                out += MdBlock.Quote(
                    BlockParser(ctx, inputTruncated = inputTruncated && quoteEndsDocument).parse(quoted),
                )
                continue
            }

            if (trimmed.contains('|') && idx + 1 < lines.size && TABLE_SEP_RE.matches(lines[idx + 1].trim())) {
                val (table, next) = parseTable(lines, idx)
                out += table
                idx = next
                continue
            }

            val nextTrimmed = lines.getOrNull(idx + 1)?.trim()
            if (nextTrimmed != null && SETEXT_RE.matches(nextTrimmed) && !RULE_RE.matches(trimmed) &&
                !LIST_RE.matches(rawLine) && !trimmed.contains('|')
            ) {
                val level = if (nextTrimmed.startsWith("=")) 1 else 2
                out += MdBlock.Heading(level, inline.parse(trimmed))
                idx += 2
                continue
            }

            if (LIST_RE.matches(rawLine)) {
                val (list, next) = parseList(lines, idx)
                out += list
                idx = next
                continue
            }

            val para = mutableListOf<String>()
            while (idx < lines.size) {
                val t = lines[idx].trim()
                if (t.isEmpty()) break
                if (para.isNotEmpty() && isBlockStart(t)) break
                para += t
                idx++
            }
            val parsedInline = inline.parse(para.joinToString(" "))
            val images = parsedInline.filterIsInstance<MdInline.Image>()
            val onlyImages = images.isNotEmpty() && parsedInline.all {
                it is MdInline.Image || (it is MdInline.Text && it.text.isBlank())
            }
            out += if (onlyImages) {
                MdBlock.Images(images.map { MdImage(it.alt, it.url, it.link) })
            } else {
                MdBlock.Paragraph(parsedInline)
            }
        }
        return out
    }

    private fun isBlockStart(trimmed: String): Boolean = isBlockStartLine(trimmed)

    private fun parseList(lines: List<String>, start: Int): Pair<MdBlock, Int> {
        val items = mutableListOf<MdListItem>()
        var idx = start
        while (idx < lines.size) {
            val raw = lines[idx]
            if (raw.isBlank()) {
                var look = idx + 1
                while (look < lines.size && lines[look].isBlank()) look++
                if (look < lines.size && LIST_RE.matches(lines[look])) {
                    idx = look
                    continue
                }
                break
            }
            val m = LIST_RE.matchEntire(raw)
            if (m != null) {
                val indent = m.groupValues[1].replace("\t", "    ").length
                val marker = m.groupValues[2]
                val ordered = marker.first().isDigit()
                val number = if (ordered) marker.dropLast(1).toIntOrNull() ?: 1 else 1
                val checked = when (m.groupValues[3].lowercase()) {
                    "x" -> true
                    " " -> false
                    else -> null
                }
                val depth = (indent / 2).coerceIn(0, 4)
                items += MdListItem(depth, ordered, number, checked, inline.parse(m.groupValues[4].trim()))
                idx++
            } else if (raw.startsWith("  ") && items.isNotEmpty() && !isBlockStart(raw.trim())) {
                val prev = items.removeAt(items.size - 1)
                val joined = plainInline(prev.inline) + " " + raw.trim()
                items += prev.copy(inline = inline.parse(joined))
                idx++
            } else {
                break
            }
        }
        return MdBlock.ListBlock(items) to idx
    }

    private fun parseTable(lines: List<String>, start: Int): Pair<MdBlock, Int> {
        val headerCells = splitRow(lines[start])
        val sepCells = splitRow(lines[start + 1])
        val aligns = sepCells.map { cell ->
            val t = cell.trim()
            when {
                t.startsWith(":") && t.endsWith(":") -> MdAlign.Center
                t.endsWith(":") -> MdAlign.End
                else -> MdAlign.Start
            }
        }
        val rows = mutableListOf<List<List<MdInline>>>()
        var idx = start + 2
        while (idx < lines.size) {
            val t = lines[idx].trim()
            if (t.isEmpty() || !t.contains('|')) break
            val cells = splitRow(lines[idx])
            rows += headerCells.indices.map { c -> inline.parse(cells.getOrElse(c) { "" }.trim()) }
            idx++
        }
        val headers = headerCells.map { inline.parse(it.trim()) }
        return MdBlock.Table(headers, rows, aligns) to idx
    }

    private fun splitRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
        val cells = mutableListOf<String>()
        val sb = StringBuilder()
        var inCode = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < s.length && s[i + 1] == '|' -> {
                    sb.append('|')
                    i += 2
                }
                c == '`' -> {
                    inCode = !inCode
                    sb.append(c)
                    i++
                }
                c == '|' && !inCode -> {
                    cells += sb.toString()
                    sb.setLength(0)
                    i++
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        cells += sb.toString()
        return cells
    }
}

private val IMAGE_INLINE_RE = Regex("^!\\[([^\\]]*)]\\(([^)\\s]+)(?:\\s+.*)?\\)$")
private val BARE_URL_RE = Regex("https?://[^\\s<>()\\[\\]\"']+")
private val NUM_ENTITY_RE = Regex("&#(x?)([0-9a-fA-F]+);")

private class InlineParser(private val ctx: ParseContext) {
    fun parse(
        text: String,
        bold: Boolean = false,
        italic: Boolean = false,
        strike: Boolean = false,
        url: String? = null,
    ): List<MdInline> {
        val out = mutableListOf<MdInline>()
        val sb = StringBuilder()
        fun flush() {
            if (sb.isNotEmpty()) {
                out += MdInline.Text(decodeEntities(sb.toString()), bold, italic, strike, false, url)
                sb.setLength(0)
            }
        }
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < n && !text[i + 1].isLetterOrDigit() -> {
                    sb.append(text[i + 1])
                    i += 2
                }

                c == '`' -> {
                    var run = 1
                    while (i + run < n && text[i + run] == '`') run++
                    val fence = "`".repeat(run)
                    val end = text.indexOf(fence, i + run)
                    if (end > 0) {
                        var content = text.substring(i + run, end).replace('\n', ' ')
                        if (content.length > 1 && content.startsWith(" ") && content.endsWith(" ")) {
                            content = content.substring(1, content.length - 1)
                        }
                        flush()
                        out += MdInline.Text(content, bold, italic, strike, code = true, url = url)
                        i = end + run
                    } else {
                        sb.append(fence)
                        i += run
                    }
                }

                c == '!' && i + 1 < n && text[i + 1] == '[' -> {
                    val link = parseLinkAt(text, i + 1)
                    val safe = link?.let { resolveUrl(it.destination, ctx.imageBase, image = true) }
                    if (link != null && safe != null) {
                        flush()
                        out += MdInline.Image(plainText(link.label).ifBlank { "image" }, safe, link = url)
                        i = link.end
                    } else if (link != null && !isDangerousUrl(link.destination)) {
                        // Relative image without a base: show its alt text instead of raw markup.
                        flush()
                        sb.append(plainText(link.label).ifBlank { "image" })
                        i = link.end
                    } else {
                        sb.append(c)
                        i++
                    }
                }

                c == '[' -> {
                    val link = parseLinkAt(text, i)
                    val dest = link?.let { resolveUrl(it.destination, ctx.linkBase) }
                    if (link != null && dest != null) {
                        flush()
                        val imageOnly = IMAGE_INLINE_RE.matchEntire(link.label.trim())
                        if (imageOnly != null) {
                            val imgUrl = resolveUrl(imageOnly.groupValues[2], ctx.imageBase, image = true)
                            if (imgUrl != null) {
                                out += MdInline.Image(
                                    imageOnly.groupValues[1].ifBlank { "image" }, imgUrl, link = dest,
                                )
                            } else {
                                out += parse(link.label, bold, italic, strike, dest)
                            }
                        } else {
                            out += parse(link.label, bold, italic, strike, dest)
                        }
                        i = link.end
                    } else if (link != null && !isDangerousUrl(link.destination)) {
                        // Relative link without a base: render its label as plain formatted text.
                        flush()
                        out += parse(link.label, bold, italic, strike, url)
                        i = link.end
                    } else {
                        sb.append(c)
                        i++
                    }
                }

                c == '~' && i + 1 < n && text[i + 1] == '~' -> {
                    val end = text.indexOf("~~", i + 2)
                    if (end > i + 2) {
                        flush()
                        out += parse(text.substring(i + 2, end), bold, italic, true, url)
                        i = end + 2
                    } else {
                        sb.append(c)
                        i++
                    }
                }

                (c == '*' || c == '_') -> {
                    val prev = if (i > 0) text[i - 1] else ' '
                    val nextCh = if (i + 1 < n) text[i + 1] else ' '
                    if (c == '_' && prev.isLetterOrDigit() && nextCh.isLetterOrDigit()) {
                        sb.append(c)
                        i++
                    } else {
                        val triple = c == '*' && i + 2 < n && text[i + 1] == '*' && text[i + 2] == '*'
                        val double = !triple && i + 1 < n && text[i + 1] == c
                        val marker = when {
                            triple -> "***"
                            double -> "$c$c"
                            else -> c.toString()
                        }
                        val contentStart = i + marker.length
                        if (contentStart < n && !text[contentStart].isWhitespace()) {
                            val end = findClosing(text, marker, contentStart)
                            if (end > contentStart) {
                                flush()
                                val inner = text.substring(contentStart, end)
                                out += when {
                                    triple -> parse(inner, true, true, strike, url)
                                    double -> parse(inner, true, italic, strike, url)
                                    else -> parse(inner, bold, true, strike, url)
                                }
                                i = end + marker.length
                            } else {
                                sb.append(marker)
                                i += marker.length
                            }
                        } else {
                            sb.append(marker)
                            i += marker.length
                        }
                    }
                }

                (c == 'h' || c == 'w') && isBareUrlStart(text, i) -> {
                    val m = BARE_URL_RE.matchAt(text, i)
                    if (m != null) {
                        var link = m.value
                        while (link.isNotEmpty() && link.last() in ".,;:!?") link = link.dropLast(1)
                        if (link.endsWith(")")) {
                            val opens = link.count { it == '(' }
                            val closes = link.count { it == ')' }
                            if (closes > opens) link = link.dropLast(closes - opens)
                        }
                        val safe = cleanUrl(link)
                        if (safe != null) {
                            flush()
                            out += MdInline.Text(decodeEntities(link), bold, italic, strike, false, safe)
                            i += link.length
                        } else {
                            sb.append(c)
                            i++
                        }
                    } else {
                        sb.append(c)
                        i++
                    }
                }

                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        flush()
        return out
    }

    private fun findClosing(text: String, marker: String, from: Int): Int {
        var idx = text.indexOf(marker, from)
        while (idx > 0) {
            val escaped = idx > 0 && text[idx - 1] == '\\'
            val surrounded = marker == "*" && idx + 1 < text.length && text[idx + 1] == '*'
            if (!escaped && !surrounded && idx > from) return idx
            idx = text.indexOf(marker, idx + marker.length)
        }
        return -1
    }

    private fun isBareUrlStart(text: String, i: Int): Boolean {
        if (i == 0) return true
        val prev = text[i - 1]
        return prev.isWhitespace() || prev in "([<\"'"
    }

    private fun parseLinkAt(text: String, start: Int): LinkMatch? {
        var depth = 0
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '[') depth++
            else if (c == ']') {
                depth--
                if (depth == 0) break
            }
            i++
        }
        if (i >= text.length || depth != 0) return null
        val close = i
        val label = text.substring(start + 1, close)
        val next = close + 1
        if (next < text.length && text[next] == '(') {
            var pd = 0
            var j = next
            while (j < text.length) {
                val c = text[j]
                if (c == '\\') {
                    j += 2
                    continue
                }
                if (c == '(') pd++
                else if (c == ')') {
                    pd--
                    if (pd == 0) break
                }
                j++
            }
            if (j < text.length && pd == 0) {
                val rawDest = text.substring(next + 1, j).trim()
                val dest = if (rawDest.startsWith("<")) {
                    rawDest.substringAfter("<").substringBefore(">").trim()
                } else {
                    rawDest.split(Regex("\\s+")).firstOrNull().orEmpty()
                }
                return LinkMatch(label, dest, j + 1)
            }
            return null
        }
        if (next < text.length && text[next] == '[') {
            val refEnd = text.indexOf(']', next + 1)
            if (refEnd > next) {
                val ref = text.substring(next + 1, refEnd).trim().ifEmpty { label.trim() }
                val dest = ctx.links[ref.lowercase()] ?: return null
                return LinkMatch(label, dest, refEnd + 1)
            }
        }
        val dest = ctx.links[label.trim().lowercase()] ?: return null
        return LinkMatch(label, dest, close + 1)
    }

    private fun plainText(label: String): String =
        label.replace(Regex("[*_`~]"), "").trim()

    private fun decodeEntities(raw: String): String {
        var s = raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&copy;", "©")
        if (s.contains("&#")) {
            s = NUM_ENTITY_RE.replace(s) { m ->
                val radix = if (m.groupValues[1].isEmpty()) 10 else 16
                val code = m.groupValues[2].toIntOrNull(radix)
                if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else m.value
            }
        }
        return s
    }
}

private data class LinkMatch(val label: String, val destination: String, val end: Int)
