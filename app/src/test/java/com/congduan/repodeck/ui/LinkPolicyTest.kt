package com.congduan.repodeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkPolicyTest {

    @Test
    fun githubHttpsIsInternal() {
        assertEquals(
            LinkTarget.Internal("https://github.com/congduan/repodeck"),
            LinkPolicy.classify("https://github.com/congduan/repodeck"),
        )
    }

    @Test
    fun otherHttpLinksAreExternal() {
        assertEquals(LinkTarget.External("https://docs.github.com/en/rest"),
            LinkPolicy.classify("https://docs.github.com/en/rest"))
        assertEquals(LinkTarget.External("https://kotlinlang.org"),
            LinkPolicy.classify("https://kotlinlang.org"))
        assertEquals(LinkTarget.External("http://example.com/x?y=1"),
            LinkPolicy.classify("http://example.com/x?y=1"))
    }

    @Test
    fun mailtoIsExternal() {
        assertEquals(LinkTarget.External("mailto:someone@example.com"),
            LinkPolicy.classify("mailto:someone@example.com"))
    }

    @Test
    fun schemeAndHostAreCaseInsensitive() {
        assertEquals(
            LinkTarget.Internal("HTTPS://GitHub.com/x/y"),
            LinkPolicy.classify("HTTPS://GitHub.com/x/y"),
        )
        assertEquals(LinkTarget.External("HTTP://Example.COM/x"),
            LinkPolicy.classify("HTTP://Example.COM/x"))
    }

    @Test
    fun dangerousSchemesAreBlocked() {
        val blocked = listOf(
            "javascript:alert(1)",
            "JaVaScRiPt:alert(1)",
            "data:text/html,<script>",
            "vbscript:msgbox",
            "file:///etc/passwd",
            "content://x",
            "intent://x",
            "tel:123",
            "ftp://example.com/file",
        )
        blocked.forEach { raw ->
            assertEquals("expected blocked: $raw", LinkTarget.Blocked, LinkPolicy.classify(raw))
            assertNull("expected no external url: $raw", LinkPolicy.externalUrl(raw))
        }
    }

    @Test
    fun emptyAndSchemelessInputsAreBlocked() {
        val blocked = listOf("", "   ", "README.md", "#section", "//example.com/x")
        blocked.forEach { raw ->
            assertEquals("expected blocked: $raw", LinkTarget.Blocked, LinkPolicy.classify(raw))
            assertNull(LinkPolicy.externalUrl(raw))
        }
    }

    @Test
    fun malformedInputIsBlockedWithoutThrowing() {
        assertEquals(LinkTarget.Blocked, LinkPolicy.classify("ht!tp://["))
        assertEquals(LinkTarget.Blocked, LinkPolicy.classify("https://"))
        assertEquals(LinkTarget.Blocked, LinkPolicy.classify("https:///path"))
        assertEquals(LinkTarget.Blocked, LinkPolicy.classify("mailto:"))
        assertEquals(LinkTarget.Blocked, LinkPolicy.classify("mailto:   "))
    }

    @Test
    fun surroundingWhitespaceIsTrimmed() {
        val raw = "  https://example.com  "
        assertEquals(LinkTarget.External("https://example.com"), LinkPolicy.classify(raw))
        assertEquals("https://example.com", LinkPolicy.externalUrl(raw))
    }

    @Test
    fun externalUrlAllowsInternalLinksForFallback() {
        assertEquals(
            "https://github.com/congduan/repodeck",
            LinkPolicy.externalUrl("https://github.com/congduan/repodeck"),
        )
    }

    @Test
    fun repositoryDocBasesUseDocumentDirectory() {
        assertEquals(
            "https://github.com/o/r/blob/main" to "https://raw.githubusercontent.com/o/r/main",
            LinkPolicy.repositoryDocBases("o/r", "main", "README.md"),
        )
        assertEquals(
            "https://github.com/o/r/blob/main" to "https://raw.githubusercontent.com/o/r/main",
            LinkPolicy.repositoryDocBases("o/r", "main", null),
        )
        assertEquals(
            "https://github.com/o/r/blob/main/docs" to "https://raw.githubusercontent.com/o/r/main/docs",
            LinkPolicy.repositoryDocBases("o/r", "main", "docs/README.md"),
        )
        assertEquals(
            "https://github.com/o/r/blob/main/docs" to "https://raw.githubusercontent.com/o/r/main/docs",
            LinkPolicy.repositoryDocBases("o/r", "main", "docs/guide.md"),
        )
    }

    @Test
    fun pushBoundedKeepsOrderBelowLimit() {
        val result = pushBounded(listOf("a", "b"), "c", limit = 8)
        assertEquals(listOf("a", "b", "c"), result)
    }

    @Test
    fun pushBoundedDropsOldestWhenFull() {
        var stack = emptyList<Int>()
        for (i in 1..9) stack = pushBounded(stack, i)
        assertEquals(listOf(2, 3, 4, 5, 6, 7, 8, 9), stack)
        assertEquals(8, stack.size)
    }

    @Test
    fun pushBoundedHandlesLimitBoundaries() {
        assertEquals(emptyList<Int>(), pushBounded(listOf(1, 2), 3, limit = 0))
        assertEquals(listOf(3), pushBounded(listOf(1, 2), 3, limit = 1))
        val single = pushBounded(emptyList<String>(), "x", limit = 1)
        assertEquals(listOf("x"), single)
        assertTrue(pushBounded(listOf("a"), "b", limit = 1) == listOf("b"))
    }

    private fun route(path: String, host: String? = "github.com"): Boolean =
        LinkPolicy.isInAppRoute(host, path.split('/').filter { it.isNotBlank() })

    @Test
    fun supportedInAppRoutesAreRecognized() {
        val paths = listOf(
            "/owner/repo",
            "/owner/repo/issues",
            "/owner/repo/issues/12",
            "/owner/repo/pull/3",
            "/owner/repo/pulls/3",
            "/owner/repo/blob/main/a/b.kt",
            "/owner/repo/tree/main/docs",
            "/owner/repo/releases",
        )
        paths.forEach { path ->
            assertTrue("expected in-app route: $path", route(path))
        }
    }

    @Test
    fun unsupportedRoutesAndHostsAreRejected() {
        val paths = listOf(
            "/owner/repo/wiki/Page",
            "/owner/repo/discussions/12",
            "/owner/repo/issues/new",
            "/owner/repo/issues/12/extra",
            "/owner/repo/blob",
            "/owner/repo/releases/tag",
            "/owner/repo/releases/tag/v1",
            "/settings/tokens",
            "/notifications",
            "/search",
            "/owner",
        )
        paths.forEach { path ->
            assertFalse("expected browser fallback: $path", route(path))
        }
        assertFalse(route("/owner/repo", host = "gitlab.com"))
        assertFalse(route("/owner/repo", host = null))
    }

    @Test
    fun githubRouteParsesRepoAndSubRoutes() {
        assertEquals(
            GithubRoute("demo", "sample", null, emptyList()),
            LinkPolicy.githubRoute("https://github.com/demo/sample"),
        )
        assertEquals(
            GithubRoute("demo", "sample", "issues", listOf("12")),
            LinkPolicy.githubRoute("https://github.com/demo/sample/issues/12"),
        )
        assertEquals(
            GithubRoute("demo", "sample", "pull", listOf("7")),
            LinkPolicy.githubRoute("https://www.github.com/demo/sample/pull/7"),
        )
        assertEquals(
            GithubRoute("demo", "sample", "blob", listOf("main", "a", "b.kt")),
            LinkPolicy.githubRoute("https://github.com/demo/sample/blob/main/a/b.kt"),
        )
    }

    @Test
    fun githubRouteSplitsEncodedPathBeforeDecoding() {
        assertEquals(
            GithubRoute("demo", "sample", "blob", listOf("feature/fix", "a.kt")),
            LinkPolicy.githubRoute("https://github.com/demo/sample/blob/feature%2Ffix/a.kt"),
        )
        assertNull(LinkPolicy.githubRoute("https://github.com/demo/sample/issues%2F7"))
        assertEquals(
            GithubRoute("demo", "sample", "pull", listOf("7")),
            LinkPolicy.githubRoute("https://github.com/demo/sample/pull/7"),
        )
    }

    @Test
    fun githubRouteDecodesUtf8Segments() {
        assertEquals(
            GithubRoute("demo", "sample", "tree", listOf("main", "中文")),
            LinkPolicy.githubRoute("https://github.com/demo/sample/tree/main/%E4%B8%AD%E6%96%87"),
        )
    }

    @Test
    fun githubRouteAcceptsLenientUrls() {
        assertEquals(
            GithubRoute("demo", "sample", "blob", listOf("main", "a b.txt")),
            LinkPolicy.githubRoute("https://github.com/demo/sample/blob/main/a b.txt"),
        )
        assertEquals(
            GithubRoute("demo", "sample", "issues", listOf("7")),
            LinkPolicy.githubRoute("https://github.com/demo/sample/issues/7?q=%ZZ"),
        )
        assertEquals(
            GithubRoute("demo", "sample", null, emptyList()),
            LinkPolicy.githubRoute("https://github.com/demo/sample"),
        )
    }

    @Test
    fun githubRouteRejectsSchemelessAndReservedLinks() {
        assertNull(LinkPolicy.githubRoute("github.com/demo/sample"))
        assertNull(LinkPolicy.githubRoute("https://github.com/orgs/x/y"))
        assertNull(LinkPolicy.githubRoute("https://example.com/demo/sample"))
    }

    @Test
    fun githubRouteAcceptsSchemeRelativeUrls() {
        assertEquals(
            GithubRoute("demo", "sample", "pull", listOf("7")),
            LinkPolicy.githubRoute("//github.com/demo/sample/pull/7"),
        )
        assertEquals(
            GithubRoute("demo", "sample", null, emptyList()),
            LinkPolicy.githubRoute("//github.com/demo/sample"),
        )
        assertNull(LinkPolicy.githubRoute("//example.com/demo/sample"))
    }

    @Test
    fun githubRouteDecodesPercentEncodedHost() {
        assertEquals(
            GithubRoute("demo", "sample", null, emptyList()),
            LinkPolicy.githubRoute("https://%67ithub.com/demo/sample"),
        )
        assertEquals(
            GithubRoute("demo", "sample", "issues", listOf("12")),
            LinkPolicy.githubRoute("https://%67ithub.com/demo/sample/issues/12"),
        )
    }

    @Test
    fun githubRouteRejectsNonNumericPortAndKeepsNumericPorts() {
        assertNull(LinkPolicy.githubRoute("https://github.com:abc/demo/sample"))
        assertEquals(
            GithubRoute("demo", "sample", null, emptyList()),
            LinkPolicy.githubRoute("https://github.com:443/demo/sample"),
        )
    }

    @Test
    fun githubRouteIgnoresQueryString() {
        assertEquals(
            GithubRoute("demo", "sample", null, emptyList()),
            LinkPolicy.githubRoute("https://github.com/demo/sample?tab=readme"),
        )
    }

    @Test
    fun classifyAgreesWithGithubRouteForInAppIssueLink() {
        val url = "https://github.com/demo/sample/issues/7"
        assertEquals(LinkTarget.Internal(url), LinkPolicy.classify(url))
        assertTrue(LinkPolicy.githubRoute(url) != null)
    }

    @Test
    fun githubRouteRejectsExternalAndReservedLinks() {
        assertNull(LinkPolicy.githubRoute("https://example.com/demo/sample"))
        assertNull(LinkPolicy.githubRoute("javascript:alert(1)"))
        assertNull(LinkPolicy.githubRoute("https://github.com/orgs/x/y"))
        assertNull(LinkPolicy.githubRoute("https://github.com/demo/sample/wiki/Page"))
        assertNull(LinkPolicy.githubRoute("https://github.com/demo"))
    }

    @Test
    fun inAppRouteHostAndSegmentsAreCaseInsensitive() {
        assertTrue(route("/OWNER/REPO", host = "GitHub.com"))
        assertTrue(route("/OWNER/REPO/ISSUES", host = "GitHub.com"))
        assertTrue(route("/Owner/Repo/Issues/12", host = "WWW.GITHUB.COM"))
        assertFalse(route("/OWNER/REPO/WIKI/Page", host = "GitHub.com"))
        assertFalse(route("/Settings/Tokens", host = "github.com"))
    }
}
