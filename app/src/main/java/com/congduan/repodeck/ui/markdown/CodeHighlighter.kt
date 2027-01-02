package com.congduan.repodeck.ui.markdown

enum class CodeTokenKind { KEYWORD, STRING, NUMBER, COMMENT, ANNOTATION, TAG, ATTRIBUTE, KEY, LITERAL, FUNCTION, ADDED, REMOVED, HUNK }

data class CodeToken(val start: Int, val end: Int, val kind: CodeTokenKind)

/**
 * Dependency-free syntax tokenizer used by the Markdown code blocks and the repository file viewer.
 * Pure Kotlin: no platform or UI dependencies, safe for unit tests and arbitrary input.
 */
object CodeHighlighter {
    private val aliases: Map<String, String> = mapOf(
        "kt" to "kotlin", "kts" to "kotlin", "kotlin" to "kotlin",
        "java" to "java",
        "py" to "python", "python" to "python", "python3" to "python",
        "js" to "javascript", "jsx" to "javascript", "javascript" to "javascript",
        "mjs" to "javascript", "cjs" to "javascript", "node" to "javascript",
        "ts" to "typescript", "tsx" to "typescript", "typescript" to "typescript",
        "json" to "json", "jsonc" to "json",
        "yaml" to "yaml", "yml" to "yaml",
        "xml" to "markup", "html" to "markup", "htm" to "markup", "svg" to "markup", "xhtml" to "markup",
        "markup" to "markup",
        "sh" to "shell", "bash" to "shell", "zsh" to "shell", "shell" to "shell", "console" to "shell",
        "css" to "css", "scss" to "scss", "less" to "scss",
        "sql" to "sql",
        "go" to "go", "golang" to "go",
        "rs" to "rust", "rust" to "rust",
        "c" to "c", "h" to "c", "cpp" to "c", "cc" to "c", "cxx" to "c", "hpp" to "c", "c++" to "c",
        "cs" to "csharp", "csharp" to "csharp", "c#" to "csharp",
        "swift" to "swift",
        "dart" to "dart",
        "php" to "php",
        "rb" to "ruby", "ruby" to "ruby",
        "lua" to "lua",
        "gradle" to "groovy", "groovy" to "groovy",
        "toml" to "config", "ini" to "config", "properties" to "config", "config" to "config",
        "md" to "markdown", "markdown" to "markdown",
        "dockerfile" to "dockerfile",
        "diff" to "diff", "patch" to "diff", "plain" to "plain",
    )

    private val specialFileNames: Map<String, String> = mapOf(
        "dockerfile" to "dockerfile",
        "makefile" to "shell",
        "build.gradle.kts" to "kotlin",
        "build.gradle" to "groovy",
        "settings.gradle.kts" to "kotlin",
        "settings.gradle" to "groovy",
    )

    /** Maps a file name like "Main.kt" / "Dockerfile" / "build.gradle.kts" to a canonical language id, or null if unknown. */
    fun languageForFileName(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        if (base.isEmpty()) return null
        val lower = base.lowercase()
        specialFileNames[lower]?.let { return it }
        if (lower.startsWith("dockerfile.")) return "dockerfile"
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.length - 1) return null
        val ext = base.substring(dot + 1).lowercase()
        return aliases[ext]
    }

    private fun normalize(language: String?): String? {
        val trimmed = language?.trim()?.lowercase()
        if (trimmed.isNullOrEmpty()) return null
        val stop = trimmed.indexOfFirst { it.isWhitespace() || it == '{' }
        val key = if (stop >= 0) trimmed.substring(0, stop) else trimmed
        if (key.isEmpty()) return null
        return aliases[key]
    }

    /** Returns non-overlapping, sorted tokens in [0, code.length); tokens with start < end only. Unknown/blank language -> emptyList(). */
    fun tokenize(code: String, language: String?): List<CodeToken> {
        val lang = normalize(language) ?: return emptyList()
        if (code.isEmpty()) return emptyList()
        return when (lang) {
            "plain", "markdown" -> emptyList()
            "markup" -> tokenizeMarkup(code)
            "diff" -> tokenizeDiff(code)
            else -> tokenizeCode(code, lang)
        }
    }

    /** Splits whole-document tokens into per-line lists with offsets relative to each line's start (matching String.lines()). */
    fun tokensByLine(code: String, tokens: List<CodeToken>): List<List<CodeToken>> {
        val n = code.length
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        var lineStart = 0
        var i = 0
        while (i < n) {
            val c = code[i]
            if (c == '\r' || c == '\n') {
                starts.add(lineStart)
                ends.add(i)
                i += if (c == '\r' && i + 1 < n && code[i + 1] == '\n') 2 else 1
                lineStart = i
                continue
            }
            i++
        }
        starts.add(lineStart)
        ends.add(n)

        val result = List(starts.size) { ArrayList<CodeToken>() }
        for (token in tokens) {
            val s = token.start.coerceIn(0, n)
            val e = token.end.coerceIn(0, n)
            if (s >= e) continue
            var idx = lineIndexFor(starts, s)
            while (idx < starts.size && starts[idx] < e) {
                val ls = starts[idx]
                val le = ends[idx]
                val segStart = if (s > ls) s else ls
                val segEnd = if (e < le) e else le
                if (segStart < segEnd) {
                    val relStart = segStart - ls
                    val relEnd = segEnd - ls
                    val lineLen = le - ls
                    if (relStart >= 0 && relEnd <= lineLen && relStart < relEnd) {
                        result[idx].add(CodeToken(relStart, relEnd, token.kind))
                    }
                }
                idx++
            }
        }
        return result
    }

    private fun lineIndexFor(starts: List<Int>, pos: Int): Int {
        var lo = 0
        var hi = starts.size - 1
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= pos) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    // ---- unified diff ----

    private fun diffLineKind(code: String, start: Int, inHunk: Boolean): CodeTokenKind? = when {
        !inHunk && (code.startsWith("index ", start) ||
            code.startsWith("--- ", start) ||
            code.startsWith("+++ ", start)) -> CodeTokenKind.COMMENT
        code.startsWith("diff --git", start) -> CodeTokenKind.COMMENT
        code.startsWith("\\ No newline at end of file", start) -> CodeTokenKind.COMMENT
        code.startsWith("@@", start) -> CodeTokenKind.HUNK
        code.startsWith("+", start) -> CodeTokenKind.ADDED
        code.startsWith("-", start) -> CodeTokenKind.REMOVED
        else -> null
    }

    private fun tokenizeDiff(code: String): List<CodeToken> {
        val n = code.length
        val out = ArrayList<CodeToken>()
        var lineStart = 0
        var i = 0
        var inHunk = false
        while (i <= n) {
            if (i == n || code[i] == '\n' || code[i] == '\r') {
                if (i > lineStart) {
                    val kind = diffLineKind(code, lineStart, inHunk)
                    if (kind != null) out.add(CodeToken(lineStart, i, kind))
                    if (code.startsWith("diff --git", lineStart)) inHunk = false
                    if (kind == CodeTokenKind.HUNK) inHunk = true
                }
                if (i == n) break
                if (code[i] == '\r' && i + 1 < n && code[i + 1] == '\n') i++
                i++
                lineStart = i
            } else {
                i++
            }
        }
        return out
    }

    // ---- markup family ----

    private fun tokenizeMarkup(code: String): List<CodeToken> {
        val n = code.length
        val out = ArrayList<CodeToken>()
        var i = 0
        while (i < n) {
            if (matchesAt(code, i, "<!--")) {
                val close = code.indexOf("-->", i + 4)
                val end = if (close >= 0) close + 3 else n
                out.add(CodeToken(i, end, CodeTokenKind.COMMENT))
                i = end
                continue
            }
            if (code[i] == '<') {
                var j = i + 1
                if (j < n && code[j] == '/') j++
                while (j < n && (code[j] == ' ' || code[j] == '\t')) j++
                val nameStart = j
                if (j < n && isTagNameStart(code[j])) {
                    j++
                    while (j < n && isTagNamePart(code[j])) j++
                    out.add(CodeToken(nameStart, j, CodeTokenKind.TAG))
                    while (j < n) {
                        val ch = code[j]
                        if (ch == '>') {
                            j++
                            break
                        }
                        if (ch == '/' && j + 1 < n && code[j + 1] == '>') {
                            j += 2
                            break
                        }
                        if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
                            j++
                            continue
                        }
                        if (ch == '"' || ch == '\'') {
                            val end = scanMarkupString(code, j, ch)
                            out.add(CodeToken(j, end, CodeTokenKind.STRING))
                            j = end
                            continue
                        }
                        if (isAttrStart(ch)) {
                            var k = j + 1
                            while (k < n && isAttrPart(code[k])) k++
                            out.add(CodeToken(j, k, CodeTokenKind.ATTRIBUTE))
                            j = k
                            var m = j
                            while (m < n && (code[m] == ' ' || code[m] == '\t' || code[m] == '\n' || code[m] == '\r')) m++
                            if (m < n && code[m] == '=') {
                                m++
                                while (m < n && (code[m] == ' ' || code[m] == '\t' || code[m] == '\n' || code[m] == '\r')) m++
                                if (m < n && (code[m] == '"' || code[m] == '\'')) {
                                    val end = scanMarkupString(code, m, code[m])
                                    out.add(CodeToken(m, end, CodeTokenKind.STRING))
                                    j = end
                                } else if (m < n && code[m] != '>' && code[m] != '/') {
                                    var e = m
                                    while (e < n && !code[e].isWhitespace() && code[e] != '>' && code[e] != '/') e++
                                    if (e > m) {
                                        out.add(CodeToken(m, e, CodeTokenKind.STRING))
                                        j = e
                                    } else {
                                        j = m
                                    }
                                } else {
                                    j = m
                                }
                            }
                            continue
                        }
                        j++
                    }
                    i = j
                    continue
                }
            }
            i++
        }
        return out
    }

    private fun scanMarkupString(code: String, start: Int, quote: Char): Int {
        val n = code.length
        var j = start + 1
        while (j < n) {
            val ch = code[j]
            if (ch == quote) return j + 1
            if (ch == '\\' && j + 1 < n) {
                j += 2
                continue
            }
            j++
        }
        return n
    }

    private fun isTagNameStart(c: Char): Boolean =
        (c in 'a'..'z') || (c in 'A'..'Z') || c == '_' || c == ':'

    private fun isTagNamePart(c: Char): Boolean =
        isTagNameStart(c) || c.isDigit() || c == '-' || c == '.'

    private fun isAttrStart(c: Char): Boolean =
        (c in 'a'..'z') || (c in 'A'..'Z') || c == '_' || c == ':' || c == '@' || c == '-'

    private fun isAttrPart(c: Char): Boolean =
        isAttrStart(c) || c.isDigit() || c == '.'

    // ---- general scanner ----

    private fun tokenizeCode(code: String, lang: String): List<CodeToken> {
        val n = code.length
        val out = ArrayList<CodeToken>()
        val cfg = configFor(lang)
        val jsonKeys = lang == "json"
        val yaml = lang == "yaml"
        val configKeys = lang == "config"
        val sqlLiterals = lang == "sql"
        var i = 0
        var lineStart = 0

        fun updateLine(start: Int, end: Int) {
            var p = end - 1
            while (p >= start) {
                val ch = code[p]
                if (ch == '\n') {
                    lineStart = p + 1
                    return
                }
                if (ch == '\r') {
                    lineStart = if (p + 1 < n && code[p + 1] == '\n') p + 2 else p + 1
                    return
                }
                p--
            }
        }

        while (i < n) {
            val c = code[i]
            if (c == '\n') {
                i++
                lineStart = i
                continue
            }
            if (c == '\r') {
                i++
                if (i < n && code[i] == '\n') i++
                lineStart = i
                continue
            }

            if (cfg.shell && c == '$' && i + 1 < n) {
                val next = code[i + 1]
                if (next == '{') {
                    val close = code.indexOf('}', i + 2)
                    val end = if (close >= 0) close + 1 else n
                    out.add(CodeToken(i, end, CodeTokenKind.ANNOTATION))
                    updateLine(i, end)
                    i = end
                    continue
                }
                if (isIdentStart(next)) {
                    var j = i + 2
                    while (j < n && isIdentPart(code[j])) j++
                    out.add(CodeToken(i, j, CodeTokenKind.ANNOTATION))
                    i = j
                    continue
                }
            }

            var lineComment: String? = null
            for (token in cfg.lineComments) {
                if (matchesAt(code, i, token)) {
                    lineComment = token
                    break
                }
            }
            if (lineComment != null) {
                val allowed = if (yaml) {
                    i == lineStart || code[i - 1] == ' ' || code[i - 1] == '\t'
                } else {
                    true
                }
                if (allowed) {
                    var j = i + lineComment.length
                    while (j < n && code[j] != '\n' && code[j] != '\r') j++
                    if (j > i) out.add(CodeToken(i, j, CodeTokenKind.COMMENT))
                    i = j
                    continue
                }
            }

            if (cfg.blockStart != null && cfg.blockEnd != null && matchesAt(code, i, cfg.blockStart)) {
                val close = code.indexOf(cfg.blockEnd, i + cfg.blockStart.length)
                val end = if (close >= 0) close + cfg.blockEnd.length else n
                out.add(CodeToken(i, end, CodeTokenKind.COMMENT))
                updateLine(i, end)
                i = end
                continue
            }

            if (cfg.tripleDouble && matchesAt(code, i, "\"\"\"")) {
                val end = scanTriple(code, i, "\"\"\"", cfg.tripleEscapes)
                out.add(CodeToken(i, end, CodeTokenKind.STRING))
                updateLine(i, end)
                i = end
                continue
            }
            if (cfg.tripleSingle && matchesAt(code, i, "'''")) {
                val end = scanTriple(code, i, "'''", cfg.tripleEscapes)
                out.add(CodeToken(i, end, CodeTokenKind.STRING))
                updateLine(i, end)
                i = end
                continue
            }

            if (cfg.backtick && c == '`') {
                var j = i + 1
                while (j < n) {
                    val ch = code[j]
                    if (ch == '`') {
                        j++
                        break
                    }
                    if (ch == '\\' && j + 1 < n) j += 2 else j++
                }
                out.add(CodeToken(i, j, CodeTokenKind.STRING))
                updateLine(i, j)
                i = j
                continue
            }

            if (cfg.doubleQuote && c == '"') {
                val end = scanQuoted(code, i, '"', true)
                var kind = CodeTokenKind.STRING
                if (jsonKeys && isKeyAfterColon(code, end, allowNewlines = true)) {
                    kind = CodeTokenKind.KEY
                } else if (yaml && isYamlKeyPos(code, lineStart, i) && isKeyAfterColon(code, end)) {
                    kind = CodeTokenKind.KEY
                }
                out.add(CodeToken(i, end, kind))
                i = end
                continue
            }

            if (cfg.singleQuote && c == '\'') {
                val end = scanQuoted(code, i, '\'', !cfg.rawSingle)
                var kind = CodeTokenKind.STRING
                if (yaml && isYamlKeyPos(code, lineStart, i) && isKeyAfterColon(code, end)) {
                    kind = CodeTokenKind.KEY
                }
                out.add(CodeToken(i, end, kind))
                i = end
                continue
            }

            if (c == '@' && (cfg.annotations || cfg.atRule) && i + 1 < n) {
                val next = code[i + 1]
                val prev = if (i > 0) code[i - 1] else '\n'
                val allowedPrev = cfg.atRule || i == 0 || prev.isWhitespace() ||
                    prev == '(' || prev == ',' || prev == '<' || prev == '[' || prev == '{'
                if (allowedPrev && isIdentStart(next)) {
                    var j = i + 2
                    if (cfg.atRule) {
                        while (j < n && (isIdentPart(code[j]) || code[j] == '-')) j++
                    } else {
                        while (j < n && isIdentPart(code[j])) j++
                    }
                    out.add(CodeToken(i, j, CodeTokenKind.ANNOTATION))
                    i = j
                    continue
                }
            }

            if (c.isDigit() || (c == '.' && i + 1 < n && code[i + 1].isDigit())) {
                val end = scanNumber(code, i)
                if (end > i) {
                    out.add(CodeToken(i, end, CodeTokenKind.NUMBER))
                    i = end
                    continue
                }
            }

            if (isIdentStart(c)) {
                var j = i + 1
                while (j < n && isIdentPart(code[j])) j++
                if (yaml && isYamlKeyPos(code, lineStart, i) && isKeyAfterColon(code, j)) {
                    out.add(CodeToken(i, j, CodeTokenKind.KEY))
                } else if (configKeys && isOnlyIndent(code, lineStart, i) && isConfigKeyAfter(code, j)) {
                    out.add(CodeToken(i, j, CodeTokenKind.KEY))
                } else {
                    val kind = classifyWord(code, i, j, cfg, sqlLiterals)
                    if (kind != null) out.add(CodeToken(i, j, kind))
                }
                i = j
                continue
            }

            i++
        }
        return out
    }

    private fun classifyWord(
        code: String,
        start: Int,
        end: Int,
        cfg: LangConfig,
        sqlLiterals: Boolean,
    ): CodeTokenKind? {
        val word = code.substring(start, end)
        if (sqlLiterals) {
            val lower = word.lowercase()
            if (lower == "true" || lower == "false" || lower == "null") return CodeTokenKind.LITERAL
        } else if (word in literals) {
            return CodeTokenKind.LITERAL
        }
        if (cfg.caseInsensitiveKeywords) {
            if (word.lowercase() in cfg.keywords) return CodeTokenKind.KEYWORD
        } else if (word in cfg.keywords) {
            return CodeTokenKind.KEYWORD
        }
        var k = end
        val n = code.length
        while (k < n && (code[k] == ' ' || code[k] == '\t')) k++
        if (k < n && code[k] == '(') return CodeTokenKind.FUNCTION
        return null
    }

    private fun isYamlKeyPos(code: String, lineStart: Int, index: Int): Boolean {
        var p = lineStart
        while (p < index) {
            val ch = code[p]
            if (ch == ' ' || ch == '\t') {
                p++
                continue
            }
            if (ch == '-' && (p + 1 >= index || code[p + 1] == ' ' || code[p + 1] == '\t')) {
                p++
                continue
            }
            return false
        }
        return true
    }

    private fun isOnlyIndent(code: String, lineStart: Int, index: Int): Boolean {
        var p = lineStart
        while (p < index) {
            val ch = code[p]
            if (ch != ' ' && ch != '\t') return false
            p++
        }
        return true
    }

    private fun isKeyAfterColon(code: String, from: Int, allowNewlines: Boolean = false): Boolean {
        var k = from
        val n = code.length
        while (k < n && (code[k] == ' ' || code[k] == '\t' ||
                (allowNewlines && (code[k] == '\n' || code[k] == '\r')))) k++
        return k < n && code[k] == ':'
    }

    private fun isConfigKeyAfter(code: String, from: Int): Boolean {
        var k = from
        val n = code.length
        while (k < n && (code[k] == ' ' || code[k] == '\t')) k++
        return k < n && (code[k] == '=' || code[k] == ':')
    }

    private fun scanQuoted(code: String, start: Int, quote: Char, allowEscape: Boolean): Int {
        val n = code.length
        var j = start + 1
        while (j < n) {
            val ch = code[j]
            if (ch == quote) return j + 1
            if (ch == '\n' || ch == '\r') return j
            if (allowEscape && ch == '\\') {
                if (j + 1 < n && code[j + 1] != '\n' && code[j + 1] != '\r') j += 2 else j++
                continue
            }
            j++
        }
        return n
    }

    private fun scanTriple(code: String, start: Int, quote: String, allowEscape: Boolean): Int {
        val n = code.length
        var j = start + 3
        while (j < n) {
            if (matchesAt(code, j, quote)) return j + 3
            if (allowEscape && code[j] == '\\' && j + 1 < n) {
                j += 2
                continue
            }
            j++
        }
        return n
    }

    private fun scanNumber(code: String, start: Int): Int {
        val n = code.length
        var j = start
        if (code[j] == '.') {
            j++
            while (j < n && (code[j].isDigit() || code[j] == '_')) j++
        } else {
            if (code[j] == '0' && j + 1 < n) {
                val p = code[j + 1]
                if (p == 'x' || p == 'X') {
                    var k = j + 2
                    while (k < n && (isHexDigit(code[k]) || code[k] == '_')) k++
                    if (k > j + 2) return consumeNumberSuffix(code, k)
                } else if (p == 'b' || p == 'B') {
                    var k = j + 2
                    while (k < n && (code[k] == '0' || code[k] == '1' || code[k] == '_')) k++
                    if (k > j + 2) return consumeNumberSuffix(code, k)
                } else if (p == 'o' || p == 'O') {
                    var k = j + 2
                    while (k < n && ((code[k] in '0'..'7') || code[k] == '_')) k++
                    if (k > j + 2) return consumeNumberSuffix(code, k)
                }
            }
            while (j < n && (code[j].isDigit() || code[j] == '_')) j++
            if (j < n && code[j] == '.' && j + 1 < n && code[j + 1].isDigit()) {
                j++
                while (j < n && (code[j].isDigit() || code[j] == '_')) j++
            }
        }
        if (j < n && (code[j] == 'e' || code[j] == 'E')) {
            var k = j + 1
            if (k < n && (code[k] == '+' || code[k] == '-')) k++
            if (k < n && code[k].isDigit()) {
                j = k
                while (j < n && (code[j].isDigit() || code[j] == '_')) j++
            }
        }
        return consumeNumberSuffix(code, j)
    }

    private fun consumeNumberSuffix(code: String, start: Int): Int {
        var j = start
        val n = code.length
        while (j < n && code[j] in "uUlLfFdDmMnNjJ") j++
        return j
    }

    private fun matchesAt(code: String, index: Int, token: String): Boolean {
        if (token.isEmpty() || index < 0 || index + token.length > code.length) return false
        for (k in token.indices) {
            if (code[index + k] != token[k]) return false
        }
        return true
    }

    private fun isIdentStart(c: Char): Boolean =
        (c in 'a'..'z') || (c in 'A'..'Z') || c == '_' || c == '$'

    private fun isIdentPart(c: Char): Boolean = isIdentStart(c) || c.isDigit()

    private fun isHexDigit(c: Char): Boolean =
        c.isDigit() || (c in 'a'..'f') || (c in 'A'..'F')

    private class LangConfig(
        val lineComments: List<String> = emptyList(),
        val blockStart: String? = null,
        val blockEnd: String? = null,
        val doubleQuote: Boolean = true,
        val singleQuote: Boolean = true,
        val rawSingle: Boolean = false,
        val backtick: Boolean = false,
        val tripleDouble: Boolean = false,
        val tripleSingle: Boolean = false,
        val tripleEscapes: Boolean = true,
        val shell: Boolean = false,
        val annotations: Boolean = false,
        val atRule: Boolean = false,
        val keywords: Set<String> = emptySet(),
        val caseInsensitiveKeywords: Boolean = false,
    )

    private val literals = setOf("true", "false", "null", "nil", "None", "True", "False", "undefined")

    private val kotlinKeywords = setOf(
        "as", "break", "class", "continue", "do", "else", "for", "fun", "if", "in", "interface", "is",
        "object", "package", "return", "super", "this", "throw", "try", "typealias", "typeof", "val",
        "var", "when", "while", "by", "catch", "constructor", "delegate", "dynamic", "field", "file",
        "finally", "get", "import", "init", "param", "property", "receiver", "set", "setparam", "where",
        "actual", "abstract", "annotation", "companion", "const", "crossinline", "data", "enum", "expect",
        "external", "final", "infix", "inline", "inner", "internal", "lateinit", "noinline", "open",
        "operator", "out", "override", "private", "protected", "public", "reified", "sealed", "suspend",
        "tailrec", "vararg",
    )

    private val javaKeywords = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
        "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
        "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
        "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
        "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
        "volatile", "while", "var", "record", "sealed", "permits", "yield",
    )

    private val pythonKeywords = setOf(
        "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif",
        "else", "except", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda",
        "nonlocal", "not", "or", "pass", "raise", "return", "try", "while", "with", "yield", "match",
        "case",
    )

    private val jsKeywords = setOf(
        "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do",
        "else", "export", "extends", "finally", "for", "function", "if", "import", "in", "instanceof",
        "let", "new", "return", "super", "switch", "this", "throw", "try", "typeof", "var", "void",
        "while", "with", "yield", "async", "await", "of", "static", "get", "set", "from", "as",
    )

    private val tsKeywords = jsKeywords + setOf(
        "interface", "type", "enum", "implements", "public", "private", "protected", "readonly",
        "declare", "namespace", "module", "abstract", "keyof", "infer", "is", "satisfies", "any",
        "number", "string", "boolean", "never", "unknown", "object", "symbol", "bigint", "override",
        "accessor", "global", "require",
    )

    private val goKeywords = setOf(
        "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough", "for",
        "func", "go", "goto", "if", "import", "interface", "map", "package", "range", "return",
        "select", "struct", "switch", "type", "var",
    )

    private val rustKeywords = setOf(
        "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else", "enum", "extern",
        "fn", "for", "if", "impl", "in", "let", "loop", "match", "mod", "move", "mut", "pub", "ref",
        "return", "self", "Self", "static", "struct", "super", "trait", "type", "unsafe", "use",
        "where", "while", "yield", "abstract", "become", "box", "do", "final", "macro", "override",
        "priv", "typeof", "unsized", "virtual",
    )

    private val cKeywords = setOf(
        "auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else", "enum",
        "extern", "float", "for", "goto", "if", "inline", "int", "long", "register", "restrict",
        "return", "short", "signed", "sizeof", "static", "struct", "switch", "typedef", "union",
        "unsigned", "void", "volatile", "while", "bool", "class", "namespace", "template", "typename",
        "public", "private", "protected", "virtual", "override", "new", "delete", "this", "using",
        "try", "catch", "throw", "constexpr", "nullptr", "true", "false", "friend", "operator",
    )

    private val csharpKeywords = setOf(
        "using", "namespace", "class", "struct", "interface", "enum", "public", "private", "protected",
        "internal", "static", "readonly", "const", "void", "int", "string", "bool", "double", "float",
        "decimal", "long", "short", "byte", "char", "object", "var", "dynamic", "if", "else", "switch",
        "case", "default", "for", "foreach", "in", "while", "do", "break", "continue", "return", "try",
        "catch", "finally", "throw", "new", "this", "base", "async", "await", "yield", "get", "set",
        "override", "virtual", "abstract", "sealed", "partial", "record", "where", "is", "as", "typeof",
        "nameof", "out", "ref", "params", "lock", "delegate", "event", "implicit", "explicit", "operator",
        "required", "init", "file",
    )

    private val swiftKeywords = setOf(
        "func", "let", "var", "class", "struct", "enum", "protocol", "extension", "import", "if", "else",
        "guard", "switch", "case", "default", "for", "in", "while", "repeat", "return", "break",
        "continue", "defer", "do", "catch", "throw", "throws", "try", "as", "is", "self", "Self",
        "super", "init", "deinit", "subscript", "typealias", "associatedtype", "where", "private",
        "public", "internal", "fileprivate", "open", "static", "final", "override", "required",
        "convenience", "mutating", "lazy", "weak", "unowned", "async", "await", "some", "any", "nil",
    )

    private val dartKeywords = setOf(
        "abstract", "as", "assert", "async", "await", "break", "case", "catch", "class", "const",
        "continue", "covariant", "default", "deferred", "do", "dynamic", "else", "enum", "export",
        "extends", "extension", "external", "factory", "final", "finally", "for", "Function", "get",
        "hide", "if", "implements", "import", "in", "interface", "is", "late", "library", "mixin",
        "new", "on", "operator", "part", "required", "rethrow", "return", "set", "show", "static",
        "super", "switch", "sync", "this", "throw", "try", "typedef", "var", "void", "while", "with",
        "yield",
    )

    private val phpKeywords = setOf(
        "function", "class", "interface", "trait", "extends", "implements", "public", "private",
        "protected", "static", "final", "abstract", "const", "var", "new", "clone", "if", "else",
        "elseif", "endif", "for", "foreach", "endforeach", "while", "endwhile", "do", "switch", "case",
        "default", "break", "continue", "return", "try", "catch", "finally", "throw", "global", "echo",
        "print", "require", "require_once", "include", "include_once", "use", "namespace", "as",
        "instanceof", "and", "or", "xor", "array", "callable", "fn", "match", "yield", "self", "parent",
    )

    private val rubyKeywords = setOf(
        "def", "end", "class", "module", "if", "elsif", "else", "unless", "while", "until", "for", "in",
        "do", "begin", "rescue", "ensure", "raise", "return", "yield", "break", "next", "redo", "retry",
        "case", "when", "then", "self", "super", "and", "or", "not", "require", "require_relative",
        "attr_reader", "attr_writer", "attr_accessor", "lambda", "proc", "alias", "undef",
    )

    private val luaKeywords = setOf(
        "and", "or", "not", "if", "then", "elseif", "else", "end", "for", "in", "do", "while", "repeat",
        "until", "function", "local", "return", "break", "goto",
    )

    private val sqlKeywords = setOf(
        "select", "from", "where", "insert", "into", "values", "update", "set", "delete", "create",
        "table", "drop", "alter", "add", "column", "index", "view", "join", "inner", "left", "right",
        "full", "outer", "on", "as", "and", "or", "not", "is", "in", "like", "between", "exists",
        "group", "by", "order", "having", "limit", "offset", "distinct", "union", "all", "case", "when",
        "then", "else", "end", "primary", "key", "foreign", "references", "unique", "default",
        "constraint", "check", "asc", "desc",
    )

    private val shellKeywords = setOf(
        "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "case", "esac", "while",
        "until", "function", "select", "time", "local", "export", "readonly", "return", "exit", "break",
        "continue",
    )

    private val groovyKeywords = setOf(
        "def", "class", "interface", "trait", "extends", "implements", "public", "private", "protected",
        "static", "final", "abstract", "if", "else", "for", "in", "while", "switch", "case", "default",
        "break", "continue", "return", "try", "catch", "finally", "throw", "new", "this", "super",
        "import", "package", "as", "void", "int", "String", "boolean", "var", "val",
    )

    private val dockerfileKeywords = setOf(
        "from", "run", "cmd", "label", "maintainer", "expose", "env", "add", "copy", "entrypoint",
        "volume", "user", "workdir", "arg", "onbuild", "stopsignal", "healthcheck", "shell", "as",
    )

    private fun configFor(lang: String): LangConfig = when (lang) {
        "kotlin" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            tripleDouble = true, tripleEscapes = false, annotations = true, keywords = kotlinKeywords,
        )
        "java" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            tripleDouble = true, annotations = true, keywords = javaKeywords,
        )
        "python" -> LangConfig(
            lineComments = listOf("#"), tripleDouble = true, tripleSingle = true,
            annotations = true, keywords = pythonKeywords,
        )
        "javascript" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            backtick = true, keywords = jsKeywords,
        )
        "typescript" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            backtick = true, annotations = true, keywords = tsKeywords,
        )
        "json" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", singleQuote = false,
        )
        "yaml" -> LangConfig(lineComments = listOf("#"))
        "shell" -> LangConfig(
            lineComments = listOf("#"), rawSingle = true, shell = true, keywords = shellKeywords,
        )
        "css" -> LangConfig(blockStart = "/*", blockEnd = "*/", atRule = true)
        "scss" -> LangConfig(blockStart = "/*", blockEnd = "*/", atRule = true)
        "sql" -> LangConfig(
            lineComments = listOf("--"), blockStart = "/*", blockEnd = "*/",
            keywords = sqlKeywords, caseInsensitiveKeywords = true,
        )
        "go" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            backtick = true, keywords = goKeywords,
        )
        "rust" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", keywords = rustKeywords,
        )
        "c" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", keywords = cKeywords,
        )
        "csharp" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", keywords = csharpKeywords,
        )
        "swift" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            tripleDouble = true, annotations = true, keywords = swiftKeywords,
        )
        "dart" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            tripleDouble = true, annotations = true, keywords = dartKeywords,
        )
        "php" -> LangConfig(
            lineComments = listOf("//", "#"), blockStart = "/*", blockEnd = "*/", keywords = phpKeywords,
        )
        "ruby" -> LangConfig(lineComments = listOf("#"), keywords = rubyKeywords)
        "lua" -> LangConfig(lineComments = listOf("--"), keywords = luaKeywords)
        "groovy" -> LangConfig(
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", keywords = groovyKeywords,
        )
        "config" -> LangConfig(lineComments = listOf("#"))
        "dockerfile" -> LangConfig(
            lineComments = listOf("#"), keywords = dockerfileKeywords, caseInsensitiveKeywords = true,
        )
        else -> LangConfig()
    }
}
