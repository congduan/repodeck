package com.congduan.repodeck.ui

import java.net.URI

sealed interface LinkTarget {
    data class Internal(val url: String) : LinkTarget
    data class External(val url: String) : LinkTarget
    data object Blocked : LinkTarget
}

/** A github.com repository route parsed from an in-app link. */
data class GithubRoute(
    val owner: String,
    val name: String,
    val kind: String?,       // lowercase segment after owner/name: "issues","pull","pulls","blob","tree","releases", or null
    val rest: List<String>,  // segments after `kind`
)

/** Pure-JVM link classification used before handing a URL to the system browser or mail client. */
object LinkPolicy {
    private val schemePattern = Regex("^([A-Za-z][A-Za-z0-9+.-]*):(.*)$", RegexOption.DOT_MATCHES_ALL)
    private val reservedPrefixes = setOf(
        "features", "topics", "collections", "explore", "search", "settings", "notifications",
        "issues", "pulls", "marketplace", "sponsors", "login", "join", "about", "pricing",
        "security", "enterprise", "organizations", "codespaces", "new", "orgs", "apps",
    )

    fun isInAppRoute(host: String?, segments: List<String>): Boolean {
        val normalizedHost = host?.lowercase()
        if (normalizedHost != "github.com" && normalizedHost != "www.github.com") return false
        if (segments.size < 2) return false
        if (segments[0].lowercase() in reservedPrefixes) return false
        if (segments.size == 2) return true
        return when (segments[2].lowercase()) {
            "issues", "pull", "pulls" ->
                segments.size == 3 || (segments.size == 4 && segments[3].toIntOrNull() != null)
            "blob", "tree" -> segments.size >= 4 && segments[3].isNotBlank()
            "releases" -> segments.size == 3
            else -> false
        }
    }

    /**
     * Parses an in-app github.com URL; returns null for anything that is not an in-app route.
     * Accepts an absolute URL with any syntactically valid scheme followed by `://`, or scheme-relative
     * `//host/...` input; the host is percent-decoded, lowercased, matched against
     * `github.com` / `www.github.com`, and may carry an optional numeric port (an empty port is treated
     * as absent). The path is split on `/` before per-segment decoding, with invalid escapes kept literal.
     */
    fun githubRoute(raw: String): GithubRoute? {
        val trimmed = raw.trim()
        val rest = if (trimmed.startsWith("//")) {
            trimmed.substring(2)
        } else {
            val sep = trimmed.indexOf("://")
            if (sep < 0) return null
            val scheme = trimmed.substring(0, sep)
            if (!schemeNamePattern.matches(scheme)) return null
            trimmed.substring(sep + 3)
        }
        val authEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            .let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authEnd)
        val hostAndPort = authority.substringAfterLast('@')
        val colon = hostAndPort.indexOf(':')
        val rawHost = if (colon < 0) hostAndPort else hostAndPort.substring(0, colon)
        if (colon >= 0) {
            val port = hostAndPort.substring(colon + 1)
            if (port.isNotEmpty() && !port.all { it in '0'..'9' }) return null
        }
        val host = percentDecode(rawHost).lowercase()
        if (host.isEmpty()) return null
        val rawPath = if (authEnd < rest.length && rest[authEnd] == '/') {
            val tail = rest.substring(authEnd)
            val pathEnd = tail.indexOfFirst { it == '?' || it == '#' }
            if (pathEnd < 0) tail else tail.substring(0, pathEnd)
        } else {
            ""
        }
        val segs = rawPath.split('/').map(::percentDecode).filter { it.isNotBlank() }
        if (!isInAppRoute(host, segs)) return null
        return GithubRoute(
            owner = segs[0],
            name = segs[1].removeSuffix(".git"),
            kind = segs.getOrNull(2)?.lowercase(),
            rest = segs.drop(3),
        )
    }

    private val schemeNamePattern = Regex("[A-Za-z][A-Za-z0-9+.-]*")

    /** Lenient percent-decoding: valid %HH bytes are UTF-8 decoded, invalid escapes stay literal, '+' stays '+'. */
    private fun percentDecode(segment: String): String {
        if ('%' !in segment) return segment
        val out = StringBuilder(segment.length)
        val bytes = java.io.ByteArrayOutputStream()
        fun flushBytes() {
            if (bytes.size() > 0) {
                out.append(String(bytes.toByteArray(), Charsets.UTF_8))
                bytes.reset()
            }
        }
        var i = 0
        while (i < segment.length) {
            val c = segment[i]
            if (c == '%' && i + 2 < segment.length) {
                val hi = hexDigit(segment[i + 1])
                val lo = hexDigit(segment[i + 2])
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            flushBytes()
            out.append(c)
            i++
        }
        flushBytes()
        return out.toString()
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    fun classify(raw: String): LinkTarget {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return LinkTarget.Blocked
        val match = schemePattern.matchEntire(trimmed) ?: return LinkTarget.Blocked
        val scheme = match.groupValues[1].lowercase()
        val rest = match.groupValues[2]
        if (scheme == "mailto") {
            return if (rest.isBlank()) LinkTarget.Blocked else LinkTarget.External(trimmed)
        }
        if (scheme != "http" && scheme != "https") return LinkTarget.Blocked
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return LinkTarget.Blocked
        val host = uri.host?.lowercase()
        if (host.isNullOrEmpty()) return LinkTarget.Blocked
        if (scheme == "https" && (host == "github.com" || host == "www.github.com")) {
            return LinkTarget.Internal(trimmed)
        }
        return LinkTarget.External(trimmed)
    }

    fun externalUrl(raw: String): String? = when (val target = classify(raw)) {
        is LinkTarget.Internal -> target.url
        is LinkTarget.External -> target.url
        LinkTarget.Blocked -> null
    }

    /** Returns (linkBase, imageBase) for a document at [path] (null/blank = repository root). */
    fun repositoryDocBases(fullName: String, ref: String, path: String?): Pair<String, String> {
        val dir = path.orEmpty().substringBeforeLast('/', "").trim('/')
        val suffix = if (dir.isEmpty()) "" else "/$dir"
        return "https://github.com/$fullName/blob/$ref$suffix" to
            "https://raw.githubusercontent.com/$fullName/$ref$suffix"
    }
}

/** Keeps the newest [limit] entries, dropping the oldest when the stack overflows. */
fun <T> pushBounded(stack: List<T>, item: T, limit: Int = 8): List<T> {
    if (limit <= 0) return emptyList()
    val next = stack + item
    return if (next.size > limit) next.takeLast(limit) else next
}
