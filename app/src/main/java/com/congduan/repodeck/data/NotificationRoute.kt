package com.congduan.repodeck.data

import java.net.URI

enum class InboxFilter {
    Unread, Participating, All;

    fun query(): Map<String, String> = when (this) {
        Unread -> mapOf("all" to "false")
        Participating -> mapOf("all" to "true", "participating" to "true")
        All -> mapOf("all" to "true")
    }
}

sealed interface NotificationRoute {
    data class Work(val owner: String, val repo: String, val number: Int, val pull: Boolean) : NotificationRoute
    data class Release(val owner: String, val repo: String, val id: Long) : NotificationRoute
    data class Unsupported(val type: String, val browserUrl: String?) : NotificationRoute
}

/** Pure-JVM mapping from GitHub notification subjects to in-app destinations. */
object NotificationRoutes {
    private val safeSegment = Regex("^[A-Za-z0-9._-]+$")

    fun parse(subject: InboxSubject, fallbackRepoFullName: String? = null): NotificationRoute {
        val parsed = parseSubjectUrl(subject.url, subject.type)
        if (parsed is NotificationRoute.Work || parsed is NotificationRoute.Release) return parsed
        val comment = parseCommentUrl(subject.latestCommentUrl)
        if (comment != null) return comment
        return parsed ?: NotificationRoute.Unsupported(subject.type, null)
    }

    fun destinationLabel(subject: InboxSubject, fallbackRepoFullName: String? = null): String =
        when (val route = parse(subject, fallbackRepoFullName)) {
            is NotificationRoute.Work ->
                if (route.pull) "Open pull request #${route.number}" else "Open issue #${route.number}"
            is NotificationRoute.Release -> "Open release"
            is NotificationRoute.Unsupported -> "Not supported in app"
        }

    /** Maps a 403 on a notification write to the missing classic PAT scope, leaving rate limits alone. */
    fun notificationPermissionMessage(status: Int, userMessage: String): String? =
        if (status == 403 && !userMessage.startsWith("GitHub rate limit reached", ignoreCase = true)) {
            "Your token cannot change notifications. Use a classic PAT with the notifications scope."
        } else null

    private fun parseSubjectUrl(raw: String?, type: String): NotificationRoute? {
        val uri = apiUri(raw) ?: return null
        val segments = pathSegments(uri) ?: return null
        if (segments.size < 3 || segments[0] != "repos") {
            return NotificationRoute.Unsupported(type, null)
        }
        val owner = segments[1]
        val repo = segments[2]
        if (!validPart(owner) || !validPart(repo)) {
            return NotificationRoute.Unsupported(type, null)
        }
        val rest = segments.drop(3)
        val browser = browserUrl(owner, repo, rest)
        return when {
            rest.size == 2 && rest[0] == "issues" -> parseNumber(rest[1])
                ?.let { NotificationRoute.Work(owner, repo, it, pull = false) }
                ?: NotificationRoute.Unsupported(type, browser)
            rest.size == 2 && rest[0] == "pulls" -> parseNumber(rest[1])
                ?.let { NotificationRoute.Work(owner, repo, it, pull = true) }
                ?: NotificationRoute.Unsupported(type, browser)
            rest.size == 2 && rest[0] == "releases" -> parseId(rest[1])
                ?.let { NotificationRoute.Release(owner, repo, it) }
                ?: NotificationRoute.Unsupported(type, browser)
            else -> NotificationRoute.Unsupported(type, browser)
        }
    }

    private fun parseCommentUrl(raw: String?): NotificationRoute.Work? {
        val uri = apiUri(raw) ?: return null
        val segments = pathSegments(uri) ?: return null
        if (segments.size < 7 || segments[0] != "repos") return null
        val owner = segments[1]
        val repo = segments[2]
        val kind = segments[3]
        if (!validPart(owner) || !validPart(repo)) return null
        if (kind != "issues" && kind != "pulls") return null
        if (segments[5] != "comments") return null
        val number = parseNumber(segments[4]) ?: return null
        return NotificationRoute.Work(owner, repo, number, pull = kind == "pulls")
    }

    private fun browserUrl(owner: String, repo: String, rest: List<String>): String =
        if (rest.size == 2 && rest[0] == "commits" && validPart(rest[1])) {
            "https://github.com/$owner/$repo/commit/${rest[1]}"
        } else {
            "https://github.com/$owner/$repo"
        }

    private fun apiUri(raw: String?): URI? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.host.equals("api.github.com", ignoreCase = true)) return null
        if (uri.userInfo != null || uri.port != -1) return null
        return uri
    }

    private fun pathSegments(uri: URI): List<String>? {
        val path = uri.path ?: return null
        val segments = path.split('/').filter { it.isNotEmpty() }
        return segments.takeIf { it.isNotEmpty() }
    }

    private fun validPart(value: String): Boolean =
        value.isNotEmpty() && value != "." && value != ".." && safeSegment.matches(value)

    private fun parseNumber(value: String): Int? = value.toIntOrNull()?.takeIf { it > 0 }

    private fun parseId(value: String): Long? = value.toLongOrNull()?.takeIf { it > 0 }
}
