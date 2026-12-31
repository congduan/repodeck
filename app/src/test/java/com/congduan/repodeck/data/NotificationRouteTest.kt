package com.congduan.repodeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRouteTest {
    private fun subject(
        type: String,
        url: String? = null,
        latestCommentUrl: String? = null,
        title: String = "Demo",
    ) = InboxSubject(title = title, type = type, url = url, latestCommentUrl = latestCommentUrl)

    @Test fun issueApiUrlMapsToWorkAndLabel() {
        val s = subject("Issue", "https://api.github.com/repos/demo/project/issues/12")
        assertEquals(NotificationRoute.Work("demo", "project", 12, pull = false), NotificationRoutes.parse(s))
        assertEquals("Open issue #12", NotificationRoutes.destinationLabel(s))
    }

    @Test fun pullApiUrlMapsToPullWorkAndLabel() {
        val s = subject("PullRequest", "https://api.github.com/repos/demo/project/pulls/7")
        assertEquals(NotificationRoute.Work("demo", "project", 7, pull = true), NotificationRoutes.parse(s))
        assertEquals("Open pull request #7", NotificationRoutes.destinationLabel(s))
    }

    @Test fun releaseApiUrlMapsToReleaseAndLabel() {
        val s = subject("Release", "https://api.github.com/repos/demo/project/releases/987")
        assertEquals(NotificationRoute.Release("demo", "project", 987), NotificationRoutes.parse(s))
        assertEquals("Open release", NotificationRoutes.destinationLabel(s))
    }

    @Test fun commitUrlIsUnsupportedWithSafeBrowserUrl() {
        val s = subject("Commit", "https://api.github.com/repos/demo/project/commits/abc123")
        assertEquals(
            NotificationRoute.Unsupported("Commit", "https://github.com/demo/project/commit/abc123"),
            NotificationRoutes.parse(s),
        )
        assertEquals("Not supported in app", NotificationRoutes.destinationLabel(s))
    }

    @Test fun otherApiRepoPathsFallBackToRepositoryBrowserUrl() {
        val s = subject("Discussion", "https://api.github.com/repos/demo/project/discussions/4")
        assertEquals(
            NotificationRoute.Unsupported("Discussion", "https://github.com/demo/project"),
            NotificationRoutes.parse(s),
        )
    }

    @Test fun untrustedHostAndInsecureSchemeAreRejected() {
        val evil = subject("Issue", "https://evil.example/repos/demo/project/issues/12")
        assertEquals(NotificationRoute.Unsupported("Issue", null), NotificationRoutes.parse(evil))
        assertEquals("Not supported in app", NotificationRoutes.destinationLabel(evil))

        val insecure = subject("Issue", "http://api.github.com/repos/demo/project/issues/12")
        assertEquals(NotificationRoute.Unsupported("Issue", null), NotificationRoutes.parse(insecure))
    }

    @Test fun missingUrlFallsBackToLatestCommentUrlAndKeepsIssueNumber() {
        val s = subject("Issue", url = null, latestCommentUrl = "https://api.github.com/repos/demo/project/issues/12/comments/99")
        assertEquals(NotificationRoute.Work("demo", "project", 12, pull = false), NotificationRoutes.parse(s))
        assertEquals("Open issue #12", NotificationRoutes.destinationLabel(s))

        val pull = subject("PullRequest", url = null,
            latestCommentUrl = "https://api.github.com/repos/demo/project/pulls/8/comments/101")
        assertEquals(NotificationRoute.Work("demo", "project", 8, pull = true), NotificationRoutes.parse(pull))
    }

    @Test fun malformedNumbersAreUnsupported() {
        val badIssue = subject("Issue", "https://api.github.com/repos/demo/project/issues/abc")
        assertTrue(NotificationRoutes.parse(badIssue) is NotificationRoute.Unsupported)
        assertEquals(
            NotificationRoute.Unsupported("Issue", "https://github.com/demo/project"),
            NotificationRoutes.parse(badIssue),
        )

        val badRelease = subject("Release", "https://api.github.com/repos/demo/project/releases/latest")
        assertTrue(NotificationRoutes.parse(badRelease) is NotificationRoute.Unsupported)
    }

    @Test fun malformedOrMissingUrlsNeverEchoRawUrl() {
        val malformed = subject("Issue", "not a url")
        assertEquals(NotificationRoute.Unsupported("Issue", null), NotificationRoutes.parse(malformed))

        val missing = subject("Issue")
        assertEquals(NotificationRoute.Unsupported("Issue", null), NotificationRoutes.parse(missing))
    }

    @Test fun inboxFilterQueryMapsToExpectedParameters() {
        assertEquals(mapOf("all" to "false"), InboxFilter.Unread.query())
        assertEquals(mapOf("all" to "true", "participating" to "true"), InboxFilter.Participating.query())
        assertEquals(mapOf("all" to "true"), InboxFilter.All.query())
    }

    @Test fun permissionMessageOnlyCoversNonRateLimit403() {
        val denied = "Access denied. Check token permissions or wait for GitHub rate limits."
        assertEquals(
            "Your token cannot change notifications. Use a classic PAT with the notifications scope.",
            NotificationRoutes.notificationPermissionMessage(403, denied),
        )
        assertEquals(null, NotificationRoutes.notificationPermissionMessage(
            403, "GitHub rate limit reached. Wait or sign in."))
        assertEquals(null, NotificationRoutes.notificationPermissionMessage(404, denied))
        assertEquals(null, NotificationRoutes.notificationPermissionMessage(429, "Too many requests. Please try again later."))
    }
}
