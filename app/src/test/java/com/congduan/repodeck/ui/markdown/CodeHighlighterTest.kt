package com.congduan.repodeck.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeHighlighterTest {
    private fun assertInvariants(code: String, tokens: List<CodeToken>) {
        var prevEnd = 0
        for (t in tokens) {
            assertTrue("start >= 0", t.start >= 0)
            assertTrue("start < end", t.start < t.end)
            assertTrue("end <= length", t.end <= code.length)
            assertTrue("sorted and non-overlapping", t.start >= prevEnd)
            prevEnd = t.end
        }
    }

    private fun kinds(code: String, language: String, text: String): List<CodeTokenKind> {
        val tokens = CodeHighlighter.tokenize(code, language)
        return tokens.filter { code.substring(it.start, it.end) == text }.map { it.kind }
    }

    @Test
    fun kotlinTokens() {
        val code = """
            @Composable
            fun greet(name: String): String {
                // return "fake"
                val msg = "hello \"world\" if"
                /* for while */
                val n = 0x1F + 1_000 + 3.14e-2f
                println(msg)
                return msg
            }
        """.trimIndent()
        val tokens = CodeHighlighter.tokenize(code, "kotlin")
        assertInvariants(code, tokens)

        assertEquals(listOf(CodeTokenKind.ANNOTATION), kinds(code, "kotlin", "@Composable"))
        assertEquals(listOf(CodeTokenKind.KEYWORD), kinds(code, "kotlin", "fun"))
        assertEquals(listOf(CodeTokenKind.KEYWORD, CodeTokenKind.KEYWORD), kinds(code, "kotlin", "val"))
        assertEquals(listOf(CodeTokenKind.FUNCTION), kinds(code, "kotlin", "println"))
        assertEquals(listOf(CodeTokenKind.FUNCTION), kinds(code, "kotlin", "greet"))

        val strings = tokens.filter { it.kind == CodeTokenKind.STRING }
        assertEquals(1, strings.size)
        val strText = code.substring(strings[0].start, strings[0].end)
        assertTrue(strText.startsWith("\"hello"))
        assertTrue(strText.endsWith("if\""))

        val comments = tokens.filter { it.kind == CodeTokenKind.COMMENT }
        assertEquals(2, comments.size)
        assertTrue(comments.any { code.substring(it.start, it.end) == "// return \"fake\"" })
        assertTrue(comments.any { code.substring(it.start, it.end) == "/* for while */" })

        val keywordTexts = tokens.filter { it.kind == CodeTokenKind.KEYWORD }
            .map { code.substring(it.start, it.end) }
        assertFalse(keywordTexts.contains("if"))
        assertFalse(keywordTexts.contains("for"))
        assertFalse(keywordTexts.contains("while"))
        assertEquals(1, keywordTexts.count { it == "return" })

        val numbers = tokens.filter { it.kind == CodeTokenKind.NUMBER }.map { code.substring(it.start, it.end) }
        assertEquals(listOf("0x1F", "1_000", "3.14e-2f"), numbers)
    }

    @Test
    fun jsonKeysAndLiterals() {
        val code = "{\"name\": \"value\", \"flag\": true, \"none\": null, \"num\": 12.5e3, \"arr\": [1, 2]}"
        val tokens = CodeHighlighter.tokenize(code, "json")
        assertInvariants(code, tokens)

        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "json", "\"name\""))
        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "json", "\"flag\""))
        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "json", "\"none\""))
        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "json", "\"num\""))
        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "json", "\"arr\""))
        assertEquals(listOf(CodeTokenKind.STRING), kinds(code, "json", "\"value\""))
        assertEquals(listOf(CodeTokenKind.LITERAL), kinds(code, "json", "true"))
        assertEquals(listOf(CodeTokenKind.LITERAL), kinds(code, "json", "null"))
        val numbers = tokens.filter { it.kind == CodeTokenKind.NUMBER }.map { code.substring(it.start, it.end) }
        assertEquals(listOf("12.5e3", "1", "2"), numbers)
    }

    @Test
    fun pythonCommentsDocstringAndDecorator() {
        val code = "@decorator\ndef f():\n    # comment\n    s = \"\"\"line one\ndef fake\nline two\"\"\"\n    return s\n"
        val tokens = CodeHighlighter.tokenize(code, "python")
        assertInvariants(code, tokens)

        assertEquals(listOf(CodeTokenKind.ANNOTATION), kinds(code, "python", "@decorator"))
        assertEquals(listOf(CodeTokenKind.COMMENT), kinds(code, "python", "# comment"))
        val triple = tokens.single { it.kind == CodeTokenKind.STRING }
        val tripleText = code.substring(triple.start, triple.end)
        assertTrue(tripleText.startsWith("\"\"\"line one"))
        assertTrue(tripleText.contains("\ndef fake\n"))
        assertTrue(tripleText.endsWith("line two\"\"\""))

        val keywords = tokens.filter { it.kind == CodeTokenKind.KEYWORD }.map { code.substring(it.start, it.end) }
        assertEquals(listOf("def", "return"), keywords)
    }

    @Test
    fun markupTagsAttributesAndComment() {
        val code = "<!-- note -->\n<div class=\"a\" id='b'><span>text</span></div>"
        val tokens = CodeHighlighter.tokenize(code, "html")
        assertInvariants(code, tokens)

        assertEquals(listOf(CodeTokenKind.COMMENT), kinds(code, "html", "<!-- note -->"))
        assertEquals(2, kinds(code, "html", "div").count { it == CodeTokenKind.TAG })
        assertEquals(listOf(CodeTokenKind.TAG, CodeTokenKind.TAG), kinds(code, "html", "span"))
        assertEquals(listOf(CodeTokenKind.ATTRIBUTE), kinds(code, "html", "class"))
        assertEquals(listOf(CodeTokenKind.ATTRIBUTE), kinds(code, "html", "id"))
        assertEquals(listOf(CodeTokenKind.STRING), kinds(code, "html", "\"a\""))
        assertEquals(listOf(CodeTokenKind.STRING), kinds(code, "html", "'b'"))
        assertTrue(kinds(code, "html", "text").isEmpty())
    }

    @Test
    fun yamlKeysCommentsAndPlainValues() {
        val code = "name: value\n# comment\nitems:\n  - key: 42\n  - plain\n"
        val tokens = CodeHighlighter.tokenize(code, "yaml")
        assertInvariants(code, tokens)

        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "yaml", "name"))
        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "yaml", "items"))
        assertEquals(listOf(CodeTokenKind.KEY), kinds(code, "yaml", "key"))
        assertEquals(listOf(CodeTokenKind.COMMENT), kinds(code, "yaml", "# comment"))
        assertEquals(listOf(CodeTokenKind.NUMBER), kinds(code, "yaml", "42"))
        assertTrue(kinds(code, "yaml", "value").isEmpty())
        assertTrue(kinds(code, "yaml", "plain").isEmpty())
    }

    @Test
    fun sqlCaseInsensitiveKeywordsAndComments() {
        val code = "SELECT id FROM users WHERE name = 'abc' -- SELECT note\nselect 1\n"
        val tokens = CodeHighlighter.tokenize(code, "sql")
        assertInvariants(code, tokens)

        assertEquals(listOf(CodeTokenKind.KEYWORD), kinds(code, "sql", "SELECT"))
        assertEquals(listOf(CodeTokenKind.KEYWORD), kinds(code, "sql", "select"))
        assertEquals(listOf(CodeTokenKind.KEYWORD), kinds(code, "sql", "FROM"))
        assertEquals(listOf(CodeTokenKind.KEYWORD), kinds(code, "sql", "WHERE"))
        assertEquals(listOf(CodeTokenKind.STRING), kinds(code, "sql", "'abc'"))
        assertEquals(listOf(CodeTokenKind.COMMENT), kinds(code, "sql", "-- SELECT note"))
        assertEquals(listOf(CodeTokenKind.NUMBER), kinds(code, "sql", "1"))
        val keywords = tokens.filter { it.kind == CodeTokenKind.KEYWORD }.map { code.substring(it.start, it.end) }
        assertEquals(listOf("SELECT", "FROM", "WHERE", "select"), keywords)
    }

    @Test
    fun unterminatedTokensDoNotCrash() {
        val stringCode = "val s = \"abc"
        val stringTokens = CodeHighlighter.tokenize(stringCode, "kotlin")
        assertInvariants(stringCode, stringTokens)
        val str = stringTokens.single { it.kind == CodeTokenKind.STRING }
        assertEquals(stringCode.length, str.end)

        val blockCode = "/* never closed\nval x = 1"
        val blockTokens = CodeHighlighter.tokenize(blockCode, "kotlin")
        assertInvariants(blockCode, blockTokens)
        assertEquals(1, blockTokens.size)
        assertEquals(CodeTokenKind.COMMENT, blockTokens[0].kind)
        assertEquals(blockCode.length, blockTokens[0].end)

        val lineCode = "val s = \"abc\nval x = 1"
        val lineTokens = CodeHighlighter.tokenize(lineCode, "kotlin")
        assertInvariants(lineCode, lineTokens)
        val firstString = lineTokens.first { it.kind == CodeTokenKind.STRING }
        assertEquals("\"abc", lineCode.substring(firstString.start, firstString.end))
        assertTrue(firstString.end < lineCode.length && lineCode[firstString.end] == '\n')
        assertEquals(2, lineTokens.count { it.kind == CodeTokenKind.KEYWORD && lineCode.substring(it.start, it.end) == "val" })
    }

    @Test
    fun unknownAndBlankLanguage() {
        assertTrue(CodeHighlighter.tokenize("val x = 1", null).isEmpty())
        assertTrue(CodeHighlighter.tokenize("val x = 1", "   ").isEmpty())
        assertTrue(CodeHighlighter.tokenize("val x = 1", "unknownlang").isEmpty())
    }

    @Test
    fun unguardedInputDoesNotCrash() {
        val inputs = listOf("", "\u0000", "\"", "<!--", "a\r\nb\r\n", "/*", "'", "`", "\$\${", "éλ漢字", "@")
        val languages = listOf("kotlin", "python", "json", "markup", "yaml", "sql", "shell", "css", "c", "rust", "go")
        for (language in languages) {
            for (input in inputs) {
                val tokens = CodeHighlighter.tokenize(input, language)
                assertInvariants(input, tokens)
                val byLine = CodeHighlighter.tokensByLine(input, tokens)
                val lines = input.lines()
                assertEquals(lines.size, byLine.size)
                byLine.forEachIndexed { i, lineTokens ->
                    var prev = 0
                    for (t in lineTokens) {
                        assertTrue(t.start >= 0)
                        assertTrue(t.start < t.end)
                        assertTrue(t.end <= lines[i].length)
                        assertTrue(t.start >= prev)
                        prev = t.end
                    }
                }
            }
        }
    }

    @Test
    fun tokenInvariantsAcrossSamples() {
        val samples = listOf(
            "kotlin" to "package a\n@Suppress(\"x\")\nfun main() { val n = 1_000L; println(\"hi\\n\") } // end",
            "python" to "def f(x):\n    return x # ok\n",
            "json" to "{\"a\": [1, true, null], \"b\": \"c\"}",
            "markup" to "<div class=\"x\"><!-- c --><span>hi</span></div>",
            "yaml" to "a: 1\nb: 'two'\n# c\n",
            "sql" to "select * from t where a = 'b' -- c",
            "shell" to "if [ \"\$A\" = \"\${B}\" ]; then echo 'raw\\n'; fi",
            "css" to "@media screen { .a { color: #fff; /* c */ } }",
            "rust" to "fn main<'a>() { let s = \"x\"; /* c */ }",
            "go" to "func main() { s := `raw\nstring` }",
            "kotlin" to "val a = 1\r\n/* b\r\nc */\r\n",
            "kotlin" to "val s = \"\"\"a\r\nb\"\"\"\nval n = 1",
        )
        for ((language, code) in samples) {
            val tokens = CodeHighlighter.tokenize(code, language)
            assertInvariants(code, tokens)
            val lines = code.lines()
            val byLine = CodeHighlighter.tokensByLine(code, tokens)
            assertEquals(lines.size, byLine.size)
            byLine.forEachIndexed { i, lineTokens ->
                var prev = 0
                for (t in lineTokens) {
                    assertTrue(t.start >= 0)
                    assertTrue(t.start < t.end)
                    assertTrue(t.end <= lines[i].length)
                    assertTrue(t.start >= prev)
                    prev = t.end
                }
            }
        }
    }

    @Test
    fun tokensByLineSplitsMultilineComments() {
        val code = "val a = 1\n/* multi\nline */ val b = 2\n"
        val lines = code.lines()
        val tokens = CodeHighlighter.tokenize(code, "kotlin")
        val byLine = CodeHighlighter.tokensByLine(code, tokens)
        assertEquals(lines.size, byLine.size)

        byLine.forEachIndexed { i, lineTokens ->
            var prev = 0
            for (t in lineTokens) {
                assertTrue(t.start >= 0)
                assertTrue(t.start < t.end)
                assertTrue(t.end <= lines[i].length)
                assertTrue(t.start >= prev)
                prev = t.end
            }
        }

        assertEquals(CodeToken(0, lines[1].length, CodeTokenKind.COMMENT), byLine[1].first { it.kind == CodeTokenKind.COMMENT })
        assertEquals("line */", lines[2].substring(0, 7))
        assertEquals(CodeToken(0, 7, CodeTokenKind.COMMENT), byLine[2].first { it.kind == CodeTokenKind.COMMENT })
        val valTokensOnThirdLine = byLine[2].filter { it.kind == CodeTokenKind.KEYWORD }
        assertEquals(1, valTokensOnThirdLine.size)
        assertEquals("val", lines[2].substring(valTokensOnThirdLine[0].start, valTokensOnThirdLine[0].end))
    }

    @Test
    fun tokensByLineHandlesCrLfAndClamps() {
        val code = "val a = 1\r\nval b = 2\r\n"
        val lines = code.lines()
        val byLine = CodeHighlighter.tokensByLine(code, CodeHighlighter.tokenize(code, "kotlin"))
        assertEquals(lines.size, byLine.size)
        byLine.forEachIndexed { i, lineTokens ->
            var prev = 0
            for (t in lineTokens) {
                assertTrue(t.start >= 0)
                assertTrue(t.start < t.end)
                assertTrue(t.end <= lines[i].length)
                assertTrue(t.start >= prev)
                prev = t.end
            }
        }
        assertEquals("val", lines[0].substring(byLine[0][0].start, byLine[0][0].end))

        val clampCode = "ab\r\ncd"
        val clamped = CodeHighlighter.tokensByLine(clampCode, listOf(CodeToken(0, 6, CodeTokenKind.STRING)))
        assertEquals(2, clamped.size)
        assertEquals(listOf(CodeToken(0, 2, CodeTokenKind.STRING)), clamped[0])
        assertEquals(listOf(CodeToken(0, 2, CodeTokenKind.STRING)), clamped[1])
    }

    @Test
    fun languageForFileNameMapsKnownAndUnknownNames() {
        assertEquals("kotlin", CodeHighlighter.languageForFileName("Main.kt"))
        assertEquals("kotlin", CodeHighlighter.languageForFileName("build.gradle.kts"))
        assertEquals("groovy", CodeHighlighter.languageForFileName("build.gradle"))
        assertEquals("typescript", CodeHighlighter.languageForFileName("app.tsx"))
        assertEquals("dockerfile", CodeHighlighter.languageForFileName("Dockerfile"))
        assertEquals("shell", CodeHighlighter.languageForFileName("Makefile"))
        assertEquals("markup", CodeHighlighter.languageForFileName("index.html"))
        assertEquals("diff", CodeHighlighter.languageForFileName("fix.patch"))
        assertEquals("diff", CodeHighlighter.languageForFileName("a.diff"))
        assertNull(CodeHighlighter.languageForFileName("notes.unknownext"))
        assertNull(CodeHighlighter.languageForFileName(null))
        assertNull(CodeHighlighter.languageForFileName(""))
    }

    @Test
    fun diffTokenizationHighlightsMarkersHeadersAndLineOffsets() {
        val code = listOf(
            "diff --git a/a.kt b/a.kt",
            "index 1111111..2222222 100644",
            "--- a/a.kt",
            "+++ b/a.kt",
            "@@ -1,3 +1,4 @@",
            " context",
            "-old line",
            "+new line",
            "\\ No newline at end of file",
        ).joinToString("\n")
        val tokens = CodeHighlighter.tokenize(code, "diff")
        assertInvariants(code, tokens)
        val lines = code.lines()
        val byLine = CodeHighlighter.tokensByLine(code, tokens)
        assertEquals(lines.size, byLine.size)
        assertEquals(listOf(CodeToken(0, lines[0].length, CodeTokenKind.COMMENT)), byLine[0])
        assertEquals(listOf(CodeToken(0, lines[1].length, CodeTokenKind.COMMENT)), byLine[1])
        assertEquals(listOf(CodeToken(0, lines[2].length, CodeTokenKind.COMMENT)), byLine[2])
        assertEquals(listOf(CodeToken(0, lines[3].length, CodeTokenKind.COMMENT)), byLine[3])
        assertEquals(listOf(CodeToken(0, lines[4].length, CodeTokenKind.HUNK)), byLine[4])
        assertTrue(byLine[5].isEmpty())
        assertEquals(listOf(CodeToken(0, lines[6].length, CodeTokenKind.REMOVED)), byLine[6])
        assertEquals(listOf(CodeToken(0, lines[7].length, CodeTokenKind.ADDED)), byLine[7])
        assertEquals("+new line", lines[7].substring(byLine[7][0].start, byLine[7][0].end))
        assertEquals(listOf(CodeToken(0, lines[8].length, CodeTokenKind.COMMENT)), byLine[8])
        assertEquals(CodeHighlighter.tokenize(code, "patch"), tokens)
    }

    @Test
    fun diffTokenizationKeepsHunkContentStartingWithTripleDashOrPlus() {
        val code = listOf(
            "--- a/a.kt",
            "+++ b/a.kt",
            "@@ -1,3 +1,4 @@",
            "--- comment",
            "+++ count",
            " context",
        ).joinToString("\n")
        val tokens = CodeHighlighter.tokenize(code, "diff")
        assertInvariants(code, tokens)
        val lines = code.lines()
        val byLine = CodeHighlighter.tokensByLine(code, tokens)
        assertEquals(lines.size, byLine.size)
        assertEquals(listOf(CodeToken(0, lines[0].length, CodeTokenKind.COMMENT)), byLine[0])
        assertEquals(listOf(CodeToken(0, lines[1].length, CodeTokenKind.COMMENT)), byLine[1])
        assertEquals(listOf(CodeToken(0, lines[2].length, CodeTokenKind.HUNK)), byLine[2])
        assertEquals(listOf(CodeToken(0, lines[3].length, CodeTokenKind.REMOVED)), byLine[3])
        assertEquals(listOf(CodeToken(0, lines[4].length, CodeTokenKind.ADDED)), byLine[4])
        assertTrue(byLine[5].isEmpty())
    }

    @Test
    fun diffTokenizationHandlesCrlfAndResetsHunkHeaderStateBetweenFiles() {
        val code = listOf(
            "diff --git a/one b/one",
            "--- a/one",
            "+++ b/one",
            "@@ -1 +1 @@",
            "-old",
            "diff --git a/two b/two",
            "--- a/two",
            "+++ b/two",
            "@@ -1 +1 @@",
            "-gone",
        ).joinToString("\r\n")
        val tokens = CodeHighlighter.tokenize(code, "diff")
        assertInvariants(code, tokens)
        val lines = code.split("\r\n")
        val byLine = CodeHighlighter.tokensByLine(code, tokens)
        assertEquals(lines.size, byLine.size)
        assertEquals(listOf(CodeToken(0, lines[0].length, CodeTokenKind.COMMENT)), byLine[0])
        assertEquals(listOf(CodeToken(0, lines[1].length, CodeTokenKind.COMMENT)), byLine[1])
        assertEquals(listOf(CodeToken(0, lines[2].length, CodeTokenKind.COMMENT)), byLine[2])
        assertEquals(listOf(CodeToken(0, lines[3].length, CodeTokenKind.HUNK)), byLine[3])
        assertEquals(listOf(CodeToken(0, lines[4].length, CodeTokenKind.REMOVED)), byLine[4])
        assertEquals(listOf(CodeToken(0, lines[5].length, CodeTokenKind.COMMENT)), byLine[5])
        assertEquals(listOf(CodeToken(0, lines[6].length, CodeTokenKind.COMMENT)), byLine[6])
        assertEquals(listOf(CodeToken(0, lines[7].length, CodeTokenKind.COMMENT)), byLine[7])
        assertEquals(listOf(CodeToken(0, lines[8].length, CodeTokenKind.HUNK)), byLine[8])
        assertEquals(listOf(CodeToken(0, lines[9].length, CodeTokenKind.REMOVED)), byLine[9])
        assertTrue(tokens.none { code.substring(it.start, it.end).contains('\r') || code.substring(it.start, it.end).contains('\n') })
    }

    @Test
    fun languageForFileNameCanonicalIdsTokenize() {
        val samples = mapOf(
            "index.html" to "<div class=\"a\">hi</div>",
            "layout.xml" to "<layout id=\"a\"/>",
            "logo.svg" to "<svg viewBox=\"0 0 1 1\"/>",
            "config.toml" to "key = \"value\"",
            "gradle.properties" to "key = value",
            "Main.kt" to "val x = 1",
            "build.gradle.kts" to "val x = 1",
            "Dockerfile" to "FROM ubuntu",
            "deploy.sh" to "echo \$HOME",
            "query.sql" to "SELECT 1",
            "app.tsx" to "const x = 1",
            "data.json" to "{\"a\": 1}",
            "ci.yml" to "a: 1",
        )
        for ((name, sample) in samples) {
            val language = CodeHighlighter.languageForFileName(name)
            assertTrue("language for $name", language != null)
            val tokens = CodeHighlighter.tokenize(sample, language)
            assertTrue("tokens for $name ($language)", tokens.isNotEmpty())
            assertInvariants(sample, tokens)
        }
    }

    @Test
    fun standaloneCrLineBreaks() {
        val code = "val a = 1\rval b = 2"
        val lines = code.lines()
        assertEquals(2, lines.size)
        val tokens = CodeHighlighter.tokenize(code, "kotlin")
        assertInvariants(code, tokens)
        val byLine = CodeHighlighter.tokensByLine(code, tokens)
        assertEquals(2, byLine.size)
        val val0 = byLine[0].first { it.kind == CodeTokenKind.KEYWORD }
        assertEquals("val", lines[0].substring(val0.start, val0.end))
        val val1 = byLine[1].first { it.kind == CodeTokenKind.KEYWORD }
        assertEquals("val", lines[1].substring(val1.start, val1.end))
    }

    @Test
    fun mixedCrLfAndLoneCrKeepsLineInvariants() {
        val code = "val a = 1\r\nval b = 2\rval c = 3\nval d = 4\r\n"
        val lines = code.lines()
        val tokens = CodeHighlighter.tokenize(code, "kotlin")
        assertInvariants(code, tokens)
        val byLine = CodeHighlighter.tokensByLine(code, tokens)
        assertEquals(lines.size, byLine.size)
        assertEquals(4, byLine.count { lineTokens -> lineTokens.any { it.kind == CodeTokenKind.KEYWORD } })
        byLine.forEachIndexed { i, lineTokens ->
            var prev = 0
            for (t in lineTokens) {
                assertTrue(t.start >= 0)
                assertTrue(t.start < t.end)
                assertTrue(t.end <= lines[i].length)
                assertTrue(t.start >= prev)
                prev = t.end
            }
        }
    }

    @Test
    fun fenceInfoStringsWithAttributes() {
        val code = "val x = 1"
        for (language in listOf("kotlin", "kotlin title=Example", "kotlin {.numberLines}")) {
            val tokens = CodeHighlighter.tokenize(code, language)
            assertInvariants(code, tokens)
            assertEquals(listOf(CodeTokenKind.KEYWORD), kinds(code, language, "val"))
        }
    }

    @Test
    fun jsonKeyLookaheadAcrossNewlines() {
        val json = "{\"a\"\n: 1}"
        val jsonTokens = CodeHighlighter.tokenize(json, "json")
        assertInvariants(json, jsonTokens)
        assertEquals(listOf(CodeTokenKind.KEY), kinds(json, "json", "\"a\""))

        val yaml = "\"a\"\n: 1"
        val yamlTokens = CodeHighlighter.tokenize(yaml, "yaml")
        assertInvariants(yaml, yamlTokens)
        assertEquals(listOf(CodeTokenKind.STRING), kinds(yaml, "yaml", "\"a\""))
    }

    @Test
    fun shellVariablesAndFunctionDetection() {
        val code = "echo \$HOME \${PATH}\nrun()"
        val tokens = CodeHighlighter.tokenize(code, "shell")
        assertInvariants(code, tokens)
        assertEquals(listOf(CodeTokenKind.ANNOTATION), kinds(code, "shell", "\$HOME"))
        assertEquals(listOf(CodeTokenKind.ANNOTATION), kinds(code, "shell", "\${PATH}"))
        assertTrue(kinds(code, "shell", "echo").isEmpty())
        assertEquals(listOf(CodeTokenKind.FUNCTION), kinds(code, "shell", "run"))
    }

    @Test
    fun longLineWithManyBlockComments() {
        val code = "/**/".repeat(4000)
        val tokens = CodeHighlighter.tokenize(code, "kotlin")
        assertInvariants(code, tokens)
        assertEquals(4000, tokens.size)
        assertTrue(tokens.all { it.kind == CodeTokenKind.COMMENT })
        val byLine = CodeHighlighter.tokensByLine(code, tokens)
        assertEquals(1, byLine.size)
        assertEquals(4000, byLine[0].size)
    }
}
