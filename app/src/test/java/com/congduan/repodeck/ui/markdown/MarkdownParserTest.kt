package com.congduan.repodeck.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    private fun parse(md: String) = MarkdownParser.parse(md)

    private fun texts(inline: List<MdInline>): List<MdInline.Text> = inline.filterIsInstance<MdInline.Text>()

    @Test
    fun headingsAndInlineFormatting() {
        val blocks = parse("## Hello **bold** _italic_ `code` ~~gone~~ [docs](https://example.com)").blocks
        val heading = blocks.single() as MdBlock.Heading
        assertEquals(2, heading.level)
        assertTrue(texts(heading.inline).any { it.text == "bold" && it.bold })
        assertTrue(texts(heading.inline).any { it.text == "italic" && it.italic })
        assertTrue(texts(heading.inline).any { it.text == "code" && it.code })
        assertTrue(texts(heading.inline).any { it.text == "gone" && it.strike })
        assertTrue(texts(heading.inline).any { it.text == "docs" && it.url == "https://example.com" })
    }

    @Test
    fun fencedCodeKeepsRawContentAndLanguage() {
        val md = "```kotlin\nval a = 1 // # not a heading\n**not bold**\n```"
        val code = parse(md).blocks.single() as MdBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val a = 1 // # not a heading\n**not bold**", code.code)
    }

    @Test
    fun listsSupportNestingTasksAndOrdering() {
        val md = "- a\n  - b\n- [x] done\n- [ ] todo\n1. one\n2. two"
        val list = parse(md).blocks.single() as MdBlock.ListBlock
        assertEquals(6, list.items.size)
        assertEquals(listOf(0, 1, 0, 0, 0, 0), list.items.map { it.depth })
        assertNull(list.items[0].checked)
        assertEquals(true, list.items[2].checked)
        assertEquals(false, list.items[3].checked)
        assertTrue(list.items[4].ordered)
        assertEquals(1, list.items[4].number)
        assertEquals(2, list.items[5].number)
        assertEquals("b", plainInline(list.items[1].inline))
    }

    @Test
    fun imageBlocksAndLinkedBadges() {
        val md = "![logo](https://example.com/logo.png)\n\n[![badge](https://example.com/b.svg)](https://example.com/repo)"
        val blocks = parse(md).blocks
        val first = blocks[0] as MdBlock.Images
        assertEquals(MdImage("logo", "https://example.com/logo.png", null), first.images.single())
        val second = blocks[1] as MdBlock.Images
        assertEquals(
            MdImage("badge", "https://example.com/b.svg", "https://example.com/repo"),
            second.images.single(),
        )
    }

    @Test
    fun tablesParseHeadersRowsAndAlignment() {
        val md = "| Name | Qty |\n|:---|---:|\n| foo | 1 |\n| bar | 2 |"
        val table = parse(md).blocks.single() as MdBlock.Table
        assertEquals(listOf("Name", "Qty"), table.headers.map { plainInline(it) })
        assertEquals(2, table.rows.size)
        assertEquals(listOf("foo", "1"), table.rows[0].map { plainInline(it) })
        assertEquals(listOf("bar", "2"), table.rows[1].map { plainInline(it) })
        assertEquals(listOf(MdAlign.Start, MdAlign.End), table.aligns)
    }

    @Test
    fun quotesAreParsedRecursively() {
        val md = "> quoted **text**\n> more"
        val quote = parse(md).blocks.single() as MdBlock.Quote
        val paragraph = quote.blocks.single() as MdBlock.Paragraph
        assertEquals("quoted text more", plainInline(paragraph.inline))
        assertTrue(texts(paragraph.inline).any { it.text.contains("text") && it.bold })
    }

    @Test
    fun unsafeSchemesAreNotTurnedIntoLinks() {
        val blocks = parse("[x](javascript:alert(1)) ![img](data:image/png;base64,AAA)").blocks
        val inline = (blocks.single() as MdBlock.Paragraph).inline
        assertTrue(texts(inline).all { it.url == null })
        assertTrue(inline.none { it is MdInline.Image })
    }

    @Test
    fun frontMatterCommentsAndHtmlAreHandled() {
        val md = "---\ntitle: Demo\n---\n\n<!-- hidden -->\n# Title\n<details><summary>More</summary>\n\nBody\n</details>"
        val blocks = parse(md).blocks
        val heading = blocks.filterIsInstance<MdBlock.Heading>().single()
        assertEquals(1, heading.level)
        assertEquals("Title", plainInline(heading.inline))
        val allText = blocks.joinToString(" ") { block ->
            when (block) {
                is MdBlock.Paragraph -> plainInline(block.inline)
                is MdBlock.Heading -> plainInline(block.inline)
                else -> ""
            }
        }
        assertFalse(allText.contains("hidden"))
        assertFalse(allText.contains("title: Demo"))
        assertTrue(blocks.filterIsInstance<MdBlock.Paragraph>().any { p ->
            texts(p.inline).any { it.text.contains("More") && it.bold }
        })
    }

    @Test
    fun autolinksAndHtmlAnchorsBecomeLinks() {
        val md = "see <a href=\"https://example.com/a\">here</a> and https://example.com/b."
        val paragraph = parse(md).blocks.single() as MdBlock.Paragraph
        assertTrue(texts(paragraph.inline).any { it.text == "here" && it.url == "https://example.com/a" })
        assertTrue(texts(paragraph.inline).any { it.text == "https://example.com/b" && it.url == "https://example.com/b" })
    }

    @Test
    fun referenceLinksResolve() {
        val md = "Read [the guide][g].\n\n[g]: https://example.com/guide"
        val paragraph = parse(md).blocks.single() as MdBlock.Paragraph
        assertTrue(texts(paragraph.inline).any { it.text == "the guide" && it.url == "https://example.com/guide" })
    }

    @Test
    fun truncationFlagIsReported() {
        val parsed = MarkdownParser.parse("x".repeat(100), maxChars = 50)
        assertTrue(parsed.truncated)
        assertEquals(50, plainInline((parsed.blocks.single() as MdBlock.Paragraph).inline).length)
        assertNotNull(parsed.blocks)
    }

    @Test
    fun fencedCodeCutInsideOpenFenceIsMarkedPartial() {
        val md = "```kotlin\n" + "val a = 1\n".repeat(10) + "```"
        val parsed = MarkdownParser.parse(md, maxChars = 40)
        assertTrue(parsed.truncated)
        val code = parsed.blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertTrue(code.truncated)
        assertTrue(code.code.isNotEmpty())
    }

    @Test
    fun closedFenceBeforeTruncationIsNotMarkedPartial() {
        val md = "```kotlin\nval a = 1\n```\n\n" + "word ".repeat(50)
        val parsed = MarkdownParser.parse(md, maxChars = 60)
        assertTrue(parsed.truncated)
        val code = parsed.blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertFalse(code.truncated)
        assertEquals("val a = 1", code.code)
    }

    @Test
    fun fencedHtmlKeepsTagsWhileProseStripsThem() {
        val md = "<div class=\"a\">hi</div>\n\n```html\n<div class=\"a\">hi</div>\n```"
        val blocks = parse(md).blocks
        val paragraph = blocks[0] as MdBlock.Paragraph
        assertEquals("hi", plainInline(paragraph.inline).trim())
        val code = blocks[1] as MdBlock.CodeBlock
        assertEquals("html", code.language)
        assertEquals("<div class=\"a\">hi</div>", code.code)
    }

    @Test
    fun fencedCommentsAndReferenceDefinitionsStayVerbatim() {
        val md = "```\n<!-- comment -->\n[ref]: https://example.com/x\n```\n\n[link][ref]"
        val blocks = parse(md).blocks
        val code = blocks[0] as MdBlock.CodeBlock
        assertEquals("<!-- comment -->\n[ref]: https://example.com/x", code.code)
        val paragraph = blocks[1] as MdBlock.Paragraph
        assertTrue(texts(paragraph.inline).none { it.url == "https://example.com/x" })
    }

    @Test
    fun tildeFenceClosesAndKeepsRawContent() {
        val md = "~~~yaml\nkey: <tag>\n<!-- c -->\n~~~\nafter"
        val blocks = parse(md).blocks
        val code = blocks[0] as MdBlock.CodeBlock
        assertEquals("yaml", code.language)
        assertEquals("key: <tag>\n<!-- c -->", code.code)
        assertFalse(code.truncated)
        assertEquals("after", plainInline((blocks[1] as MdBlock.Paragraph).inline))
    }

    @Test
    fun quotedFenceCutByPreviewLimitIsMarkedPartial() {
        val md = "> ```kotlin\n" + "> val a = 1\n".repeat(10) + "> ```"
        val parsed = MarkdownParser.parse(md, maxChars = 40)
        assertTrue(parsed.truncated)
        val quote = parsed.blocks.filterIsInstance<MdBlock.Quote>().single()
        val code = quote.blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertTrue(code.truncated)
    }

    @Test
    fun quotedFenceEndingBeforeCutIsNotMarkedPartial() {
        val md = "> ```kotlin\n> val a = 1\n> ```\n\n" + "word ".repeat(50)
        val parsed = MarkdownParser.parse(md, maxChars = 60)
        assertTrue(parsed.truncated)
        val quote = parsed.blocks.filterIsInstance<MdBlock.Quote>().single()
        val code = quote.blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertFalse(code.truncated)
        assertEquals("val a = 1", code.code)
    }

    @Test
    fun quotedHtmlFenceKeepsTagsWhileQuotedProseStripsThem() {
        val md = "> <div class=\"a\">hi</div>\n>\n> ```html\n> <div class=\"a\">hi</div>\n> ```"
        val quote = parse(md).blocks.single() as MdBlock.Quote
        val paragraph = quote.blocks[0] as MdBlock.Paragraph
        assertEquals("hi", plainInline(paragraph.inline).trim())
        val code = quote.blocks[1] as MdBlock.CodeBlock
        assertEquals("html", code.language)
        assertEquals("<div class=\"a\">hi</div>", code.code)
    }

    @Test
    fun nestedQuotedFenceKeepsTags() {
        val md = "> > ```html\n> > <div>x</div>\n> > ```"
        val outer = parse(md).blocks.single() as MdBlock.Quote
        val inner = outer.blocks.single() as MdBlock.Quote
        val code = inner.blocks.single() as MdBlock.CodeBlock
        assertEquals("html", code.language)
        assertEquals("<div>x</div>", code.code)
    }

    @Test
    fun fencedCodePreservesTrailingWhitespace() {
        val md = "```\nline   \nnext\t\t\n```"
        val code = parse(md).blocks.single() as MdBlock.CodeBlock
        assertEquals("line   \nnext\t\t", code.code)
    }

    @Test
    fun multilineHtmlCommentWithFenceLinesIsHidden() {
        val md = "<!--\n~~~\nhidden\n~~~\n-->\n\nvisible"
        val blocks = parse(md).blocks
        assertTrue(blocks.none { it is MdBlock.CodeBlock })
        val paragraph = blocks.single() as MdBlock.Paragraph
        val text = plainInline(paragraph.inline)
        assertEquals("visible", text)
        assertFalse(text.contains("hidden"))
    }

    @Test
    fun quotedFenceCutAtNewlineBoundaryIsMarkedPartial() {
        val md = "> ~~~\n> x\n> y\n> ~~~\n"
        val parsed = MarkdownParser.parse(md, maxChars = "> ~~~\n> x\n".length)
        assertTrue(parsed.truncated)
        val quote = parsed.blocks.filterIsInstance<MdBlock.Quote>().single()
        val code = quote.blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertTrue(code.truncated)
        assertEquals("x", code.code)
    }

    @Test
    fun quotedFenceClosedBeforeCutIsNotMarkedPartial() {
        val md = "> ~~~\n> x\n> ~~~\n\n" + "word ".repeat(50)
        val parsed = MarkdownParser.parse(md, maxChars = 30)
        assertTrue(parsed.truncated)
        val quote = parsed.blocks.filterIsInstance<MdBlock.Quote>().single()
        val code = quote.blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertFalse(code.truncated)
        assertEquals("x", code.code)
    }

    @Test
    fun closedFenceInUntruncatedDocumentIsComplete() {
        val md = "```kotlin\nval a = 1\n```"
        val parsed = MarkdownParser.parse(md)
        assertFalse(parsed.truncated)
        val code = parsed.blocks.single() as MdBlock.CodeBlock
        assertFalse(code.truncated)
    }
    @Test
    fun relativeLinksAndImagesResolveAgainstRepositoryBases() {
        val md = "![logo](docs/assets/logo.png)\n\n[![badge](https://img.shields.io/b.svg)](LICENSE)\n\n[中文](docs/readme/README_zh.md)"
        val parsed = MarkdownParser.parse(md,
            linkBase = "https://github.com/o/r/blob/main",
            imageBase = "https://raw.githubusercontent.com/o/r/main")
        val image = (parsed.blocks[0] as MdBlock.Images).images.single()
        assertEquals("https://raw.githubusercontent.com/o/r/main/docs/assets/logo.png", image.url)
        val badge = (parsed.blocks[1] as MdBlock.Images).images.single()
        assertEquals("https://img.shields.io/b.svg", badge.url)
        assertEquals("https://github.com/o/r/blob/main/LICENSE", badge.link)
        val paragraph = parsed.blocks[2] as MdBlock.Paragraph
        assertTrue(paragraph.inline.filterIsInstance<MdInline.Text>().any {
            it.text == "中文" && it.url == "https://github.com/o/r/blob/main/docs/readme/README_zh.md"
        })
    }

    @Test
    fun relativeLinksWithoutBaseRenderLabelInsteadOfRawMarkup() {
        val paragraph = parse("![logo](docs/logo.png) and [guide](docs/guide.md)").blocks.single() as MdBlock.Paragraph
        val all = plainInline(paragraph.inline)
        assertFalse(all.contains("]("))
        assertTrue(paragraph.inline.none { it is MdInline.Image })
        assertTrue(paragraph.inline.filterIsInstance<MdInline.Text>().any { it.text == "guide" && it.url == null })
    }

    @Test
    fun disallowedSchemesAreRejectedAndPureAnchorsResolve() {
        val md = "[tel](tel:123) [file](file:///x) [content](content://x) [ftp](ftp://x) [anchor](#section)"
        val parsed = MarkdownParser.parse(md, linkBase = "https://github.com/o/r/blob/main")
        val paragraph = parsed.blocks.single() as MdBlock.Paragraph
        val links = texts(paragraph.inline).associate { it.text to it.url }
        assertNull(links["tel"])
        assertNull(links["file"])
        assertNull(links["content"])
        assertNull(links["ftp"])
        assertEquals("#section", links["anchor"])
        assertTrue(paragraph.inline.none { it is MdInline.Image })

        val withoutBase = parse("[anchor](#section)").blocks.single() as MdBlock.Paragraph
        assertTrue(texts(withoutBase.inline).any { it.text == "anchor" && it.url == "#section" })
    }

    @Test
    fun headingSlugsAreGeneratedAndDeduplicated() {
        assertEquals("hello-world", headingSlug("Hello, World!"))
        assertEquals("hello-bold-code", headingSlug("Hello **bold** `code`"))
        assertEquals("中文-标题", headingSlug("中文 标题!"))
        assertEquals("section", headingSlug("   "))

        val md = buildString {
            appendLine("# Hello, World!")
            appendLine()
            appendLine("## Hello **bold** `code`")
            appendLine()
            appendLine("### Hello, World!")
            appendLine()
            appendLine("#### Hello, World!")
            appendLine()
            appendLine("Setext")
            appendLine("======")
            appendLine()
            appendLine("> ## Quoted Heading")
        }
        val blocks = MarkdownParser.parse(md).blocks
        val headings = blocks.filterIsInstance<MdBlock.Heading>()
        assertEquals(listOf("hello-world", "hello-bold-code", "hello-world-1", "hello-world-2", "setext"),
            headings.map { it.anchor })
        val quote = blocks.filterIsInstance<MdBlock.Quote>().single()
        val quoted = quote.blocks.filterIsInstance<MdBlock.Heading>().single()
        assertEquals("quoted-heading", quoted.anchor)
    }

    @Test
    fun relativePathsNormalizeDotSegmentsAgainstDocumentDirectory() {
        val linkBase = "https://github.com/o/r/blob/main/docs"
        val imageBase = "https://raw.githubusercontent.com/o/r/main/docs"
        val md = "[up](../README.md) [same](./guide.md) [norm](../docs/../LICENSE) [deep](../../LICENSE) " +
            "[frag](guide.md#setup) [query](guide.md?plain=1#top) [abs](./a/b/../c.md) " +
            "![img](./img.png) ![up](../assets/x.png)"
        val parsed = MarkdownParser.parse(md, linkBase = linkBase, imageBase = imageBase)
        val paragraph = parsed.blocks.single() as MdBlock.Paragraph
        val links = texts(paragraph.inline).associate { it.text to it.url }
        assertEquals("https://github.com/o/r/blob/main/README.md", links["up"])
        assertEquals("https://github.com/o/r/blob/main/docs/guide.md", links["same"])
        assertEquals("https://github.com/o/r/blob/main/LICENSE", links["norm"])
        assertEquals("https://github.com/o/r/blob/LICENSE", links["deep"])
        assertEquals("https://github.com/o/r/blob/main/docs/guide.md#setup", links["frag"])
        assertEquals("https://github.com/o/r/blob/main/docs/guide.md?plain=1#top", links["query"])
        assertEquals("https://github.com/o/r/blob/main/docs/a/c.md", links["abs"])
        val images = paragraph.inline.filterIsInstance<MdInline.Image>().associate { it.alt to it.url }
        assertEquals("https://raw.githubusercontent.com/o/r/main/docs/img.png", images["img"])
        assertEquals("https://raw.githubusercontent.com/o/r/main/assets/x.png", images["up"])

        val root = MarkdownParser.parse(
            "[n](docs/../LICENSE)",
            linkBase = "https://github.com/o/r/blob/main",
        ).blocks.single() as MdBlock.Paragraph
        assertTrue(texts(root.inline).any { it.url == "https://github.com/o/r/blob/main/LICENSE" })
    }

    @Test
    fun allowedSchemesAndRelativeLinksStillResolve() {
        val md = "[a](docs/a.md) [b](./docs/a.md) [c](//example.com/x) [d](mailto:a@b.c) [e](https://example.com)"
        val parsed = MarkdownParser.parse(md, linkBase = "https://github.com/o/r/blob/main")
        val paragraph = parsed.blocks.single() as MdBlock.Paragraph
        val links = texts(paragraph.inline).associate { it.text to it.url }
        assertEquals("https://github.com/o/r/blob/main/docs/a.md", links["a"])
        assertEquals("https://github.com/o/r/blob/main/docs/a.md", links["b"])
        assertEquals("https://example.com/x", links["c"])
        assertEquals("mailto:a@b.c", links["d"])
        assertEquals("https://example.com", links["e"])
    }

    @Test
    fun quotedFenceKeepsTrailingWhitespace() {
        val md = "> ~~~\n>   x \t\n> ~~~"
        val quote = parse(md).blocks.single() as MdBlock.Quote
        val code = quote.blocks.single() as MdBlock.CodeBlock
        assertEquals("  x \t", code.code)
    }

    @Test
    fun nestedQuotedFenceKeepsInteriorWhitespace() {
        val md = "> > ~~~\n> >   y  \n> > ~~~"
        val outer = parse(md).blocks.single() as MdBlock.Quote
        val inner = outer.blocks.single() as MdBlock.Quote
        val code = inner.blocks.single() as MdBlock.CodeBlock
        assertEquals("  y  ", code.code)
    }

    @Test
    fun quotedFenceLazyContinuationKeepsIndentation() {
        // Lazy continuation line keeps its leading spaces.
        val md = "> ```\n> a\n  b\n> ```"
        val quote = parse(md).blocks.single() as MdBlock.Quote
        val code = quote.blocks.single() as MdBlock.CodeBlock
        assertEquals("a\n  b", code.code)
    }

    @Test
    fun quotedFenceLazyContinuationKeepsTrailingWhitespace() {
        val md = "> ~~~\n> a\n  b \t\n> ~~~"
        val quote = parse(md).blocks.single() as MdBlock.Quote
        val code = quote.blocks.single() as MdBlock.CodeBlock
        assertEquals("a\n  b \t", code.code)
    }

    @Test
    fun commentBeforeFenceOpenerKeepsFenceBodyRaw() {
        val md = "<!-- c -->~~~\n<div>keep</div>\n~~~"
        val code = parse(md).blocks.single() as MdBlock.CodeBlock
        assertEquals("<div>keep</div>", code.code)
        assertFalse(code.truncated)
    }

    @Test
    fun multilineCommentCloserBeforeFenceOpenerKeepsFenceBodyRaw() {
        val md = "<!--\nc\n-->~~~\n<div>x</div>\n~~~"
        val code = parse(md).blocks.single() as MdBlock.CodeBlock
        assertEquals("<div>x</div>", code.code)
    }

    @Test
    fun multilineCommentLineBeforeFenceOpenerKeepsFenceBodyRaw() {
        val md = "<!--\nc\n-->\n~~~\n<div>x</div>\n~~~"
        val code = parse(md).blocks.single() as MdBlock.CodeBlock
        assertEquals("<div>x</div>", code.code)
    }

    @Test
    fun tagStrippingExposesFenceOpener() {
        val md = "<span>~~~</span>\n<div>x</div>\n~~~"
        val code = parse(md).blocks.single() as MdBlock.CodeBlock
        assertEquals("<div>x</div>", code.code)
    }

    @Test
    fun quotedFenceEndingAtContainerBoundaryLeavesFollowingFenceVerbatim() {
        val md = "> ~~~\n> x\n~~~\n<div>keep</div>\n~~~"
        val blocks = parse(md).blocks
        val quote = blocks[0] as MdBlock.Quote
        val quotedCode = quote.blocks.single() as MdBlock.CodeBlock
        assertEquals("x", quotedCode.code)
        assertFalse(quotedCode.truncated)
        val topCode = blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertEquals("<div>keep</div>", topCode.code)
    }

    @Test
    fun proseAfterEndedQuotedFenceStillStripsTags() {
        val md = "> ~~~\n> x\n> ~~~\n\n<div>p</div>"
        val blocks = parse(md).blocks
        val quote = blocks[0] as MdBlock.Quote
        assertEquals("x", (quote.blocks.single() as MdBlock.CodeBlock).code)
        val paragraph = blocks[1] as MdBlock.Paragraph
        val text = plainInline(paragraph.inline)
        assertEquals("p", text)
        assertFalse(text.contains("div"))
    }

    @Test
    fun multilineHtmlAnchorWithPictureKeepsImageAndLinkTogether() {
        val md = """
            <p>
              <a href="https://depot.dev/x">
                <div>
                  <picture>
                    <source srcset="https://example.com/dark.svg">
                    <img width="180" src="https://example.com/light.svg" alt="Depot logo">
                  </picture>
                </div>
                <b>Fast remote builds</b>
              </a>
            </p>
        """.trimIndent()
        val blocks = parse(md).blocks
        assertEquals(1, blocks.size)
        val paragraph = blocks.single() as MdBlock.Paragraph
        val image = paragraph.inline.filterIsInstance<MdInline.Image>().single()
        assertEquals("Depot logo", image.alt)
        assertEquals("https://example.com/light.svg", image.url)
        assertEquals("https://depot.dev/x", image.link)
        val linkText = paragraph.inline.filterIsInstance<MdInline.Text>()
            .firstOrNull { it.text.contains("Fast remote builds") }
        assertNotNull(linkText)
        assertEquals("https://depot.dev/x", linkText!!.url)
        val all = plainInline(paragraph.inline)
        assertFalse(all.contains("]("))
        assertFalse(all.trim() == "[")
    }
}
