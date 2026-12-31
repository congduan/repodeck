package com.congduan.repodeck.ui

import java.net.URI

sealed interface LinkTarget {
    data class Internal(val url: String) : LinkTarget
    data class External(val url: String) : LinkTarget
    data object Blocked : LinkTarget
}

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
