package com.congduan.repodeck.data

import com.congduan.repodeck.data.cache.CacheKeys
import com.congduan.repodeck.data.cache.FakeResponseCache
import java.io.IOException
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class GitHubApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: GitHubApi

    @Before fun start() {
        server = MockWebServer()
        server.start()
        api = GitHubApi(server.url("/"), OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build())
    }

    @After fun stop() { server.shutdown() }

    @Test fun searchEncodesQueryAndFollowsPaginationWithoutForwardingLinks() = runTest {
        server.enqueue(MockResponse().setBody("""{"items":[{"id":1,"name":"sample","full_name":"demo/sample","owner":{"login":"demo"},"html_url":"https://github.com/demo/sample","stargazers_count":12}]}""")
            .addHeader("Link", "<https://example.invalid/secret>; rel=\"next\""))
        val result = api.search("language:rust stars:>10", "stars", 1, null)
        assertEquals("demo/sample", result.items.single().fullName)
        assertTrue(result.hasNext)
        val req = server.takeRequest()
        assertEquals("/search/repositories", req.requestUrl!!.encodedPath)
        assertEquals("language:rust stars:>10", req.requestUrl!!.queryParameter("q"))
        assertNull(req.getHeader("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test fun accountAndInaccessibleResponseNeverExposeResponseBody() = runTest {
        server.enqueue(MockResponse().setBody("""{"login":"demo","id":1}"""))
        assertEquals("demo", api.account("test-token").login)
        assertEquals("Bearer test-token", server.takeRequest().getHeader("Authorization"))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"do-not-expose-test-token"}"""))
        try {
            api.account("test-token")
            fail("Expected 401")
        } catch (e: GitHubException) {
            assertEquals(401, e.status)
            assertFalse(e.message.orEmpty().contains("test-token"))
        }
    }

    @Test fun starUsesExplicitPutAndDeleteThenStatusCheck() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setResponseCode(204))
        api.setStar(repo, "test-token", true)
        assertEquals("PUT", server.takeRequest().method)
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(api.starred(repo, "test-token"))
        assertEquals("GET", server.takeRequest().method)
        server.enqueue(MockResponse().setResponseCode(204))
        api.setStar(repo, "test-token", false)
        assertEquals("DELETE", server.takeRequest().method)
        server.enqueue(MockResponse().setResponseCode(404))
        assertFalse(api.starred(repo, "test-token"))
    }

    @Test fun binaryFileIsRejectedAndUtf8TextDecodes() {
        val text = "hello 你好"
        val entry = ContentEntry("a.txt", "a.txt", "file", text.encodeToByteArray().size.toLong(),
            "base64", Base64.getEncoder().encodeToString(text.encodeToByteArray()))
        assertEquals(text, GitHubApi.decodeText(entry))
        assertThrows(java.io.IOException::class.java) {
            GitHubApi.decodeText(entry.copy(content = "%%%"))
        }
        assertThrows(java.io.IOException::class.java) {
            GitHubApi.decodeText(entry.copy(content = "AA=="))
        }
        assertThrows(java.io.IOException::class.java) {
            GitHubApi.decodeText(entry.copy(size = GitHubApi.MAX_TEXT_BYTES + 1))
        }
    }

    @Test fun outOfRateLimitIsReported() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).addHeader("X-RateLimit-Remaining", "0"))
        try {
            api.search("Kotlin", "stars", 1, null)
            fail("Expected 403")
        } catch (e: GitHubException) {
            assertEquals(403, e.status)
            assertTrue(e.userMessage.contains("rate limit"))
        }
    }

    @Test fun redirectsAreNotFollowedWithCredentials() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "http://example.invalid/"))
        try {
            api.account("test-token")
            fail("Expected redirect refusal")
        } catch (e: GitHubException) {
            assertEquals(302, e.status)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun issueListDropsPullRequestsAndKeepsPagination() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""
            [
              {"id":1,"number":5,"title":"bug","state":"open","html_url":"https://github.com/demo/project/issues/5"},
              {"id":2,"number":6,"title":"pr","state":"open","html_url":"https://github.com/demo/project/pull/6","pull_request":{}}
            ]
        """.trimIndent()).addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        val page = api.work(repo, pulls = false, state = "open", token = null, page = 2)
        assertEquals(listOf(5), page.items.map { it.number })
        assertTrue(page.hasNext)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/issues", req.requestUrl!!.encodedPath)
        assertEquals("2", req.requestUrl!!.queryParameter("page"))
        assertEquals("open", req.requestUrl!!.queryParameter("state"))

        server.enqueue(MockResponse().setBody("""
            [{"id":2,"number":6,"title":"pr","state":"open","html_url":"https://github.com/demo/project/pull/6","pull_request":{}}]
        """.trimIndent()))
        val pulls = api.work(repo, pulls = true, state = "all", token = null, page = 1)
        assertEquals(listOf(6), pulls.items.map { it.number })
        assertEquals("/repos/demo/project/pulls", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun contentsRequestEncodesPathSegmentsAndRef() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project",
            defaultBranch = "trunk")
        server.enqueue(MockResponse().setBody("""[{"name":"a b.kt","path":"src/a b.kt","type":"file","size":3}]"""))
        val entries = api.contents(repo, "src/", token = null)
        assertEquals("src/a b.kt", entries.single().path)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/contents/src", req.requestUrl!!.encodedPath)
        assertEquals("trunk", req.requestUrl!!.queryParameter("ref"))
    }

    @Test fun missingReadmeReturnsNull() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        assertNull(api.readme(repo, token = null))
    }

    @Test fun oversizedResponseIsRejected() = runTest {
        server.enqueue(MockResponse().setBody("x".repeat(5 * 1024 * 1024 + 10)))
        try {
            api.account("test-token")
            fail("Expected oversized response to be rejected")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("too large", ignoreCase = true))
        }
    }
    @Test fun updateFilePutsBase64ContentWithShaAndBranch() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project",
            defaultBranch = "trunk")
        server.enqueue(MockResponse().setBody("""{"content":{"path":"docs/a.md"}}"""))
        api.updateFile(repo, "docs/a.md", "sha-1", "hello", "Update docs/a.md", "test-token")
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/repos/demo/project/contents/docs/a.md", req.requestUrl!!.encodedPath)
        assertEquals("Bearer test-token", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"sha\":\"sha-1\""))
        assertTrue(body.contains("\"branch\":\"trunk\""))
        assertTrue(body.contains("\"content\":\"${Base64.getEncoder().encodeToString("hello".toByteArray())}\""))
        assertTrue(body.contains("\"message\":\"Update docs/a.md\""))
    }

    @Test fun editWorkPatchesPullsEndpointAndReturnsUpdatedItem() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """{"id":11,"number":7,"title":"New title","state":"open","html_url":"https://github.com/demo/project/pull/7","body":"New body"}"""))
        val updated = api.updateWork(repo, pull = true, number = 7, token = "test-token",
            title = "New title", body = "New body")
        assertEquals("New title", updated.title)
        val req = server.takeRequest()
        assertEquals("PATCH", req.method)
        assertEquals("/repos/demo/project/pulls/7", req.requestUrl!!.encodedPath)
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"title\":\"New title\""))
        assertTrue(body.contains("\"body\":\"New body\""))
        assertFalse(body.contains("\"state\""))
    }

    @Test fun closeIssueUsesIssuesEndpoint() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """{"id":12,"number":3,"title":"bug","state":"closed","html_url":"https://github.com/demo/project/issues/3"}"""))
        val updated = api.updateWork(repo, pull = false, number = 3, token = "test-token", state = "closed")
        assertEquals("closed", updated.state)
        val req = server.takeRequest()
        assertEquals("PATCH", req.method)
        assertEquals("/repos/demo/project/issues/3", req.requestUrl!!.encodedPath)
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"state\":\"closed\""))
        assertFalse(body.contains("\"title\""))
    }

    @Test fun commentLifecycleUsesIssuesCommentsEndpoints() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""{"id":99,"body":"first","user":{"login":"demo"}}"""))
        val created = api.createComment(repo, 4, "test-token", "first")
        assertEquals(99L, created.id)
        var req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/repos/demo/project/issues/4/comments", req.requestUrl!!.encodedPath)
        assertTrue(req.body.readUtf8().contains("\"body\":\"first\""))

        server.enqueue(MockResponse().setBody("""{"id":99,"body":"edited"}"""))
        val edited = api.updateComment(repo, 99, "test-token", "edited")
        assertEquals("edited", edited.body)
        req = server.takeRequest()
        assertEquals("PATCH", req.method)
        assertEquals("/repos/demo/project/issues/comments/99", req.requestUrl!!.encodedPath)

        server.enqueue(MockResponse().setResponseCode(204))
        api.deleteComment(repo, 99, "test-token")
        req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/repos/demo/project/issues/comments/99", req.requestUrl!!.encodedPath)
    }

    @Test fun branchesAndTagsListWithPagination() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""[{"name":"main","commit":{"sha":"abc123"}}]""")
            .addHeader("Link", "<https://api.github.com/repos/demo/project/branches?page=2>; rel=\"next\""))
        val branches = api.branches(repo, null, 1)
        assertEquals("main", branches.items.single().name)
        assertEquals("abc123", branches.items.single().commit.sha)
        assertTrue(branches.hasNext)
        var req = server.takeRequest()
        assertEquals("/repos/demo/project/branches", req.requestUrl!!.encodedPath)
        assertEquals("100", req.requestUrl!!.queryParameter("per_page"))
        assertEquals("1", req.requestUrl!!.queryParameter("page"))

        server.enqueue(MockResponse().setBody("""[{"name":"v1.0.0","commit":{"sha":"def456"}}]"""))
        val tags = api.tags(repo, null, 1)
        assertEquals("v1.0.0", tags.items.single().name)
        assertEquals("def456", tags.items.single().commit.sha)
        assertFalse(tags.hasNext)
        req = server.takeRequest()
        assertEquals("/repos/demo/project/tags", req.requestUrl!!.encodedPath)
        assertEquals("100", req.requestUrl!!.queryParameter("per_page"))
        assertEquals("1", req.requestUrl!!.queryParameter("page"))
    }

    @Test fun selectedRefIsSentForContentsFileAndReadme() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""[{"name":"a.txt","path":"a.txt","type":"file","size":2}]"""))
        api.contents(repo, "", token = null, ref = "release/v1")
        var req = server.takeRequest()
        assertEquals("release/v1", req.requestUrl!!.queryParameter("ref"))

        server.enqueue(MockResponse().setBody("""{"name":"a.txt","path":"a.txt","type":"file","size":2,"encoding":"base64","content":"aGk="}"""))
        val entry = ContentEntry("a.txt", "a.txt", "file", 2, "base64", "aGk=")
        api.fileEntry(repo, entry, token = null, ref = "feature/x")
        req = server.takeRequest()
        assertEquals("/repos/demo/project/contents/a.txt", req.requestUrl!!.encodedPath)
        assertEquals("feature/x", req.requestUrl!!.queryParameter("ref"))

        server.enqueue(MockResponse().setBody("""{"name":"README.md","path":"README.md","type":"file","size":2,"encoding":"base64","content":"aGk="}"""))
        api.readmeEntry(repo, token = null, ref = "v1.0.0")
        req = server.takeRequest()
        assertEquals("/repos/demo/project/readme", req.requestUrl!!.encodedPath)
        assertEquals("v1.0.0", req.requestUrl!!.queryParameter("ref"))

        server.enqueue(MockResponse().setBody("""{"name":"README.md","path":"README.md","type":"file","size":2,"encoding":"base64","content":"aGk="}"""))
        api.readmeEntry(repo, token = null)
        req = server.takeRequest()
        assertNull(req.requestUrl!!.queryParameter("ref"))
    }

    @Test fun updateFileUsesSelectedBranch() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project",
            defaultBranch = "trunk")
        server.enqueue(MockResponse().setBody("""{"content":{"path":"a.txt"}}"""))
        api.updateFile(repo, "a.txt", "sha-2", "hi", "Update a.txt", "test-token", branch = "feature/x")
        var req = server.takeRequest()
        assertTrue(req.body.readUtf8().contains("\"branch\":\"feature/x\""))

        server.enqueue(MockResponse().setBody("""{"content":{"path":"a.txt"}}"""))
        api.updateFile(repo, "a.txt", "sha-2", "hi", "Update a.txt", "test-token", branch = null)
        req = server.takeRequest()
        assertTrue(req.body.readUtf8().contains("\"branch\":\"trunk\""))
    }

    @Test fun readmeAndFileHelpersForwardRefAndFileFallsBackToDefaultBranch() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project",
            defaultBranch = "trunk")
        val body = """{"name":"README.md","path":"README.md","type":"file","size":2,"encoding":"base64","content":"aGk="}"""
        server.enqueue(MockResponse().setBody(body))
        assertEquals("hi", api.readme(repo, token = null, ref = "v2"))
        assertEquals("v2", server.takeRequest().requestUrl!!.queryParameter("ref"))

        val entry = ContentEntry("a.txt", "a.txt", "file", 2, "base64", "aGk=")
        server.enqueue(MockResponse().setBody("""{"name":"a.txt","path":"a.txt","type":"file","size":2,"encoding":"base64","content":"aGk="}"""))
        assertEquals("hi", api.file(repo, entry, token = null))
        assertEquals("trunk", server.takeRequest().requestUrl!!.queryParameter("ref"))
    }

    @Test fun commentsReadAllowsAnonymousAccess() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""[{"id":1,"body":"hi","user":{"login":"x"}}]"""))
        val page = api.comments(repo, 2, null, 1)
        assertEquals("hi", page.items.single().body)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/issues/2/comments", req.requestUrl!!.encodedPath)
        assertNull(req.getHeader("Authorization"))
    }
    @Test fun updateProfilePatchesUserWithProvidedFields() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"login":"demo","name":"New Name","bio":"hi","company":"Acme","location":"Wuhan","blog":"https://x.example"}"""))
        val user = api.updateProfile("test-token", "New Name", "hi", "Acme", "Wuhan", "https://x.example")
        assertEquals("New Name", user.name)
        assertEquals("Acme", user.company)
        val req = server.takeRequest()
        assertEquals("PATCH", req.method)
        assertEquals("/user", req.requestUrl!!.encodedPath)
        assertEquals("Bearer test-token", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"name\":\"New Name\""))
        assertTrue(body.contains("\"bio\":\"hi\""))
        assertTrue(body.contains("\"company\":\"Acme\""))
        assertTrue(body.contains("\"location\":\"Wuhan\""))
        assertTrue(body.contains("\"blog\":\"https://x.example\""))
    }

    @Test fun inboxFilterSendsExpectedQueryParameters() = runTest {
        server.enqueue(MockResponse().setBody("[]"))
        api.inbox("test-token", 1, InboxFilter.Unread)
        var req = server.takeRequest()
        assertEquals("/notifications", req.requestUrl!!.encodedPath)
        assertEquals("false", req.requestUrl!!.queryParameter("all"))
        assertNull(req.requestUrl!!.queryParameter("participating"))
        assertEquals("Bearer test-token", req.getHeader("Authorization"))

        server.enqueue(MockResponse().setBody("[]"))
        api.inbox("test-token", 2, InboxFilter.Participating)
        req = server.takeRequest()
        assertEquals("/notifications", req.requestUrl!!.encodedPath)
        assertEquals("true", req.requestUrl!!.queryParameter("all"))
        assertEquals("true", req.requestUrl!!.queryParameter("participating"))
        assertEquals("2", req.requestUrl!!.queryParameter("page"))
        assertEquals("Bearer test-token", req.getHeader("Authorization"))

        server.enqueue(MockResponse().setBody("[]"))
        api.inbox("test-token", 1, InboxFilter.All)
        req = server.takeRequest()
        assertEquals("true", req.requestUrl!!.queryParameter("all"))
        assertNull(req.requestUrl!!.queryParameter("participating"))
    }

    @Test fun markThreadReadPatchesThreadAndAccepts205() = runTest {
        server.enqueue(MockResponse().setResponseCode(205))
        api.markThreadRead("42", "test-token")
        val req = server.takeRequest()
        assertEquals("PATCH", req.method)
        assertEquals("/notifications/threads/42", req.requestUrl!!.encodedPath)
        assertEquals("Bearer test-token", req.getHeader("Authorization"))
    }

    @Test fun markThreadReadRejectsBlankIdWithoutNetwork() = runTest {
        try {
            api.markThreadRead("  ", "test-token")
            fail("Expected IOException")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("Invalid notification id"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun markAllReadPutsNotifications() = runTest {
        server.enqueue(MockResponse().setResponseCode(205))
        api.markAllRead("test-token")
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/notifications", req.requestUrl!!.encodedPath)
        assertEquals("Bearer test-token", req.getHeader("Authorization"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        api.markAllRead("test-token")
        assertEquals("PUT", server.takeRequest().method)
    }

    @Test fun setThreadSubscriptionPutsIgnoredBody() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        api.setThreadSubscription("42", "test-token", ignored = true)
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/notifications/threads/42/subscription", req.requestUrl!!.encodedPath)
        assertEquals("Bearer test-token", req.getHeader("Authorization"))
        assertTrue(req.body.readUtf8().contains("\"ignored\":true"))
    }

    @Test fun releaseFetchesSingleRelease() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """{"id":987,"tag_name":"v1.0.0","html_url":"https://github.com/demo/project/releases/tag/v1.0.0"}"""))
        val release = api.release(repo, 987, "test-token")
        assertEquals(987L, release.id)
        assertEquals("v1.0.0", release.tagName)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/repos/demo/project/releases/987", req.requestUrl!!.encodedPath)
        assertEquals("Bearer test-token", req.getHeader("Authorization"))
    }

    @Test fun notificationWrite403ThrowsWithoutLeakingToken() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"message":"test-token"}"""))
        try {
            api.markThreadRead("42", "test-token")
            fail("Expected 403")
        } catch (e: GitHubException) {
            assertEquals(403, e.status)
            assertFalse(e.message.orEmpty().contains("test-token"))
            assertFalse(e.userMessage.contains("test-token"))
        }
    }

    @Test fun workItemFetchesIssueOrPullByNumber() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """{"id":5,"number":12,"title":"Fix","state":"open","html_url":"https://github.com/demo/project/issues/12","pull_request":{}}"""))
        val item = api.workItem(repo, 12, null)
        assertEquals(12, item.number)
        assertNotNull(item.pullRequest)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/issues/12", req.requestUrl!!.encodedPath)
        assertNull(req.getHeader("Authorization"))
    }

    // ---- Response cache and conditional requests ----

    private fun searchBody(id: Long, name: String): String =
        """{"items":[{"id":$id,"name":"$name","full_name":"demo/$name","owner":{"login":"demo"},"html_url":"https://github.com/demo/$name"}]}"""

    private fun useCache(scope: String = "acct-1"): FakeResponseCache {
        val cache = FakeResponseCache()
        api.responseCache = cache
        api.setCacheScope(scope)
        return cache
    }

    @Test fun etagRevalidationReturnsCachedDataOn304() = runTest {
        useCache()
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        val first = api.search("kotlin", "stars", 1, "tok")
        assertEquals(1L, first.items.single().id)
        assertFalse(first.fromCache)
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        server.enqueue(MockResponse().setResponseCode(304))
        val second = api.search("kotlin", "stars", 1, "tok")
        assertEquals(1L, second.items.single().id)
        assertFalse(second.fromCache)
        assertEquals("\"v1\"", server.takeRequest().getHeader("If-None-Match"))
        assertEquals(2, server.requestCount)
    }

    @Test fun freshResponseUpdatesCachedBodyAndEtag() = runTest {
        val cache = useCache()
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        api.search("kotlin", "stars", 1, "tok")
        server.takeRequest()

        server.enqueue(MockResponse().setBody(searchBody(2, "two")).addHeader("ETag", "\"v2\""))
        val refreshed = api.search("kotlin", "stars", 1, "tok")
        assertEquals(2L, refreshed.items.single().id)
        assertFalse(refreshed.fromCache)
        assertEquals("\"v1\"", server.takeRequest().getHeader("If-None-Match"))
        assertEquals("\"v2\"", cache.snapshot("acct-1", CacheKeys.search("kotlin", "stars", 1))?.etag)

        server.enqueue(MockResponse().setResponseCode(304))
        val cached = api.search("kotlin", "stars", 1, "tok")
        assertEquals(2L, cached.items.single().id)
        assertEquals("\"v2\"", server.takeRequest().getHeader("If-None-Match"))
    }

    @Test fun offlineNetworkFailureFallsBackToCachedResponse() = runTest {
        useCache()
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        api.search("kotlin", "stars", 1, "tok")
        server.takeRequest()

        server.shutdown()
        val offline = api.search("kotlin", "stars", 1, "tok")
        assertEquals(1L, offline.items.single().id)
        assertTrue(offline.fromCache)
    }

    @Test fun httpErrorsNeverFallBackToCache() = runTest {
        useCache()
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        api.search("kotlin", "stars", 1, "tok")
        server.takeRequest()

        for (code in listOf(403, 429, 500)) {
            server.enqueue(MockResponse().setResponseCode(code))
            try {
                api.search("kotlin", "stars", 1, "tok")
                fail("Expected GitHubException for $code")
            } catch (e: GitHubException) {
                assertEquals(code, e.status)
            }
        }
    }

    @Test fun cacheIsIsolatedPerScope() = runTest {
        useCache("acct-1")
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        api.search("kotlin", "stars", 1, "tok")
        server.takeRequest()

        api.setCacheScope("acct-2")
        server.enqueue(MockResponse().setResponseCode(500))
        try {
            api.search("kotlin", "stars", 1, "tok")
            fail("Expected 500")
        } catch (e: GitHubException) {
            assertEquals(500, e.status)
        }
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        server.shutdown()
        try {
            api.search("kotlin", "stars", 1, "tok")
            fail("Expected IOException for uncached scope")
        } catch (e: IOException) {
            assertFalse(e is GitHubException)
        }
    }

    @Test fun authenticatedRequestsNeverUseGuestCache() = runTest {
        val cache = useCache("guest")
        val key = CacheKeys.search("kotlin", "stars", 1)
        cache.seed("guest", key, searchBody(9, "old"), etag = "\"old\"")

        server.enqueue(MockResponse().setBody(searchBody(1, "new")).addHeader("ETag", "\"v1\""))
        val page = api.search("kotlin", "stars", 1, "tok")
        assertEquals(1L, page.items.single().id)
        assertFalse(page.fromCache)
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        val snapshot = cache.snapshot("guest", key)
        assertEquals("\"old\"", snapshot?.etag)
        assertEquals(searchBody(9, "old"), snapshot?.body)
        assertEquals(1, cache.keys("guest").size)
    }

    @Test fun oversizedResponseIsNotCached() = runTest {
        val cache = useCache()
        val huge = """{"items":[{"id":1,"name":"big","full_name":"demo/big","owner":{"login":"demo"},"html_url":"https://github.com/demo/big","description":"${"x".repeat(300 * 1024)}"}]}"""
        server.enqueue(MockResponse().setBody(huge))
        val page = api.search("kotlin", "stars", 1, "tok")
        assertEquals(1, page.items.size)
        assertTrue(cache.isEmpty("acct-1"))
    }

    @Test fun missingReadmeIsNotCached() = runTest {
        val cache = useCache()
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        assertNull(api.readmeEntry(repo, token = "tok"))
        assertTrue(cache.isEmpty("acct-1"))
    }

    @Test fun updateWorkInvalidatesWorkAndIssueKeysOnlyInOwnScope() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "app", "demo/app", User("demo"), htmlUrl = "https://github.com/demo/app")
        val workKey = CacheKeys.work("demo", "app", false, "open", 1)
        val issueKey = CacheKeys.workItem("demo", "app", 7)
        val repoKey = CacheKeys.repo("demo", "app")
        cache.seed("acct-1", workKey, "{}")
        cache.seed("acct-1", issueKey, "{}")
        cache.seed("acct-1", repoKey, "{}")
        cache.seed("acct-2", workKey, "{}")

        server.enqueue(MockResponse().setBody(
            """{"id":11,"number":7,"title":"Fixed","state":"closed","html_url":"https://github.com/demo/app/issues/7"}"""))
        api.updateWork(repo, pull = false, number = 7, token = "tok", state = "closed")

        assertNull(cache.snapshot("acct-1", workKey))
        assertNull(cache.snapshot("acct-1", issueKey))
        assertNotNull(cache.snapshot("acct-1", repoKey))
        assertNotNull(cache.snapshot("acct-2", workKey))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.workPrefix("demo", "app")))
    }

    @Test fun setStarInvalidatesListPrefixesAndExactRepoKey() = runTest {
        val cache = useCache("acct-1")
        val app = Repo(1, "app", "demo/app", User("demo"), htmlUrl = "https://github.com/demo/app")
        val searchKey = CacheKeys.search("kotlin", "stars", 1)
        val myReposKey = CacheKeys.myRepos(1)
        val starsKey = CacheKeys.stars(1)
        val appKey = CacheKeys.repo("demo", "app")
        val app2Key = CacheKeys.repo("demo", "app2")
        cache.seed("acct-1", searchKey, "{}")
        cache.seed("acct-1", myReposKey, "{}")
        cache.seed("acct-1", starsKey, "{}")
        cache.seed("acct-1", appKey, "{}")
        cache.seed("acct-1", app2Key, "{}")
        cache.seed("acct-2", appKey, "{}")

        server.enqueue(MockResponse().setResponseCode(204))
        api.setStar(app, "tok", true)

        assertNull(cache.snapshot("acct-1", searchKey))
        assertNull(cache.snapshot("acct-1", myReposKey))
        assertNull(cache.snapshot("acct-1", starsKey))
        assertNull(cache.snapshot("acct-1", appKey))
        assertNotNull(cache.snapshot("acct-1", app2Key))
        assertNotNull(cache.snapshot("acct-2", appKey))
    }

    @Test fun rateLimitMessagesIncludeResetAndRetryAfterWhenPresent() = runTest {
        val reset = Instant.now().plusSeconds(600).epochSecond
        server.enqueue(MockResponse().setResponseCode(403)
            .addHeader("X-RateLimit-Remaining", "0")
            .addHeader("X-RateLimit-Reset", reset.toString()))
        try {
            api.search("kotlin", "stars", 1, null)
            fail("Expected 403")
        } catch (e: GitHubException) {
            assertTrue(e.userMessage, e.userMessage.startsWith("GitHub rate limit reached. Wait or sign in. Resets at "))
            assertTrue(e.userMessage, e.userMessage.endsWith("."))
        }

        server.enqueue(MockResponse().setResponseCode(403).addHeader("X-RateLimit-Remaining", "0"))
        try {
            api.search("kotlin", "stars", 1, null)
            fail("Expected 403")
        } catch (e: GitHubException) {
            assertEquals("GitHub rate limit reached. Wait or sign in.", e.userMessage)
        }

        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "30"))
        try {
            api.search("kotlin", "stars", 1, null)
            fail("Expected 429")
        } catch (e: GitHubException) {
            assertEquals("Too many requests. Try again in 30 seconds.", e.userMessage)
        }
    }

    @Test fun unauthenticatedRequestNeverReadsAccountScopeCache() = runTest {
        val cache = useCache("acct-1")
        val key = CacheKeys.search("kotlin", "stars", 1)
        cache.seed("acct-1", key, searchBody(9, "old"), etag = "\"old\"")

        server.enqueue(MockResponse().setBody(searchBody(1, "new")).addHeader("ETag", "\"v1\""))
        val page = api.search("kotlin", "stars", 1, null)
        assertEquals(1L, page.items.single().id)
        assertFalse(page.fromCache)
        assertNull(server.takeRequest().getHeader("If-None-Match"))
        assertEquals("\"old\"", cache.snapshot("acct-1", key)?.etag)

        server.shutdown()
        try {
            api.search("kotlin", "stars", 1, null)
            fail("Expected IOException for uncached scope")
        } catch (e: IOException) {
            assertFalse(e is GitHubException)
        }
    }

    @Test fun readme404InvalidatesPreviouslyCachedEntry() = runTest {
        val cache = useCache()
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val key = CacheKeys.readme("demo", "project", null)
        val body = """{"name":"README.md","path":"README.md","type":"file","size":2,"encoding":"base64","content":"aGk="}"""
        server.enqueue(MockResponse().setBody(body).addHeader("ETag", "\"r1\""))
        assertEquals("hi", api.readme(repo, token = "tok"))
        assertNotNull(cache.snapshot("acct-1", key))
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        assertNull(api.readmeEntry(repo, token = "tok"))
        assertNull(cache.snapshot("acct-1", key))

        server.shutdown()
        // Without the stale entry, an offline read must not resurrect the old README.
        assertNull(runCatching { api.readmeEntry(repo, token = "tok") }.getOrNull())
    }

    @Test fun guestReadme404InvalidatesGuestCachedEntry() = runTest {
        val cache = useCache("guest")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val key = CacheKeys.readme("demo", "project", null)
        val body = """{"name":"README.md","path":"README.md","type":"file","size":2,"encoding":"base64","content":"aGk="}"""
        server.enqueue(MockResponse().setBody(body).addHeader("ETag", "\"g1\""))
        assertEquals("hi", api.readme(repo, token = null))
        assertNotNull(cache.snapshot("guest", key))
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        assertNull(api.readmeEntry(repo, token = null))
        assertNull(cache.snapshot("guest", key))
    }

    @Test fun oversizedFreshResponseEvictsStaleCacheEntry() = runTest {
        val cache = useCache()
        val key = CacheKeys.search("kotlin", "stars", 1)
        server.enqueue(MockResponse().setBody(searchBody(1, "small")).addHeader("ETag", "\"v1\""))
        assertEquals(1L, api.search("kotlin", "stars", 1, "tok").items.single().id)
        assertNotNull(cache.snapshot("acct-1", key))
        server.takeRequest()

        val huge = """{"items":[{"id":2,"name":"big","full_name":"demo/big","owner":{"login":"demo"},"html_url":"https://github.com/demo/big","description":"${"x".repeat(300 * 1024)}"}]}"""
        server.enqueue(MockResponse().setBody(huge).addHeader("ETag", "\"v2\""))
        assertEquals(2L, api.search("kotlin", "stars", 1, "tok").items.single().id)
        assertNull(cache.snapshot("acct-1", key))

        server.shutdown()
        try {
            api.search("kotlin", "stars", 1, "tok")
            fail("Expected IOException when stale entry was removed")
        } catch (e: IOException) {
            assertFalse(e is GitHubException)
        }
    }

    @Test fun notModifiedResponseUpdatesEtagAndPaginationMetadata() = runTest {
        val cache = useCache()
        val key = CacheKeys.search("kotlin", "stars", 1)
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        api.search("kotlin", "stars", 1, "tok")
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"v2\"")
            .addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        val revalidated = api.search("kotlin", "stars", 1, "tok")
        assertEquals(1L, revalidated.items.single().id)
        assertTrue(revalidated.hasNext)
        assertEquals("\"v1\"", server.takeRequest().getHeader("If-None-Match"))
        assertEquals("\"v2\"", cache.snapshot("acct-1", key)?.etag)
        assertEquals(true, cache.snapshot("acct-1", key)?.next)

        server.enqueue(MockResponse().setResponseCode(304))
        api.search("kotlin", "stars", 1, "tok")
        assertEquals("\"v2\"", server.takeRequest().getHeader("If-None-Match"))
    }

    @Test fun notModifiedWithoutEtagKeepsCachedEtag() = runTest {
        val cache = useCache()
        val key = CacheKeys.search("kotlin", "stars", 1)
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        api.search("kotlin", "stars", 1, "tok")
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(304))
        api.search("kotlin", "stars", 1, "tok")
        assertEquals("\"v1\"", server.takeRequest().getHeader("If-None-Match"))
        assertEquals("\"v1\"", cache.snapshot("acct-1", key)?.etag)
    }

    @Test fun scopeChangeDuringRequestPreventsStaleCacheWrite() = runTest {
        val cache = useCache("acct-1")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                api.setCacheScope("acct-2")
                return MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\"")
            }
        }
        val page = api.search("kotlin", "stars", 1, "tok")
        assertEquals(1L, page.items.single().id)
        assertTrue(cache.isEmpty("acct-1"))
        assertTrue(cache.isEmpty("acct-2"))
    }

    @Test fun scopeChangeWhileCachePutSuspendsRemovesStaleEntry() = runTest {
        val cache = useCache("acct-1")
        val key = CacheKeys.search("kotlin", "stars", 1)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        cache.onPut = { _, _ ->
            entered.complete(Unit)
            release.await()
        }
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        val pending = async { api.search("kotlin", "stars", 1, "tok") }
        entered.await()
        api.setCacheScope("acct-2")
        release.complete(Unit)
        val page = pending.await()
        assertEquals(1L, page.items.single().id)
        assertNull(cache.snapshot("acct-1", key))
        assertNull(cache.snapshot("acct-2", key))
    }

    @Test fun notModifiedLinkWithoutNextClearsPagination() = runTest {
        val cache = useCache()
        val key = CacheKeys.search("kotlin", "stars", 1)
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\"")
            .addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        assertTrue(api.search("kotlin", "stars", 1, "tok").hasNext)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(304)
            .addHeader("Link", "<https://api.github.com/last>; rel=\"last\""))
        val revalidated = api.search("kotlin", "stars", 1, "tok")
        assertFalse(revalidated.hasNext)
        assertEquals(false, cache.snapshot("acct-1", key)?.next)
    }

    @Test fun notModifiedWithoutLinkKeepsPagination() = runTest {
        val cache = useCache()
        val key = CacheKeys.search("kotlin", "stars", 1)
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\"")
            .addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        assertTrue(api.search("kotlin", "stars", 1, "tok").hasNext)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(304))
        val revalidated = api.search("kotlin", "stars", 1, "tok")
        assertTrue(revalidated.hasNext)
        assertEquals(true, cache.snapshot("acct-1", key)?.next)
    }

    @Test fun transportOversizedResponseThrowsAndRemovesStaleCacheEntry() = runTest {
        val cache = useCache()
        val key = CacheKeys.search("kotlin", "stars", 1)
        server.enqueue(MockResponse().setBody(searchBody(1, "small")).addHeader("ETag", "\"v1\""))
        api.search("kotlin", "stars", 1, "tok")
        assertNotNull(cache.snapshot("acct-1", key))
        server.takeRequest()

        server.enqueue(MockResponse().setBody("x".repeat(5 * 1024 * 1024 + 10)))
        try {
            api.search("kotlin", "stars", 1, "tok")
            fail("Expected ResponseTooLargeException")
        } catch (e: ResponseTooLargeException) {
            assertEquals("Response too large.", e.message)
        }
        assertNull(cache.snapshot("acct-1", key))
    }

    @Test fun lateCleanupKeepsSameBodyNewerRevision() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val key = CacheKeys.readme("demo", "project", null)
        cache.seed("acct-1", key, "same")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                cache.seed("acct-1", key, "same")
                return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
            }
        }
        assertNull(api.readmeEntry(repo, token = "tok"))
        val snapshot = cache.snapshot("acct-1", key)
        assertNotNull(snapshot)
        assertEquals("same", snapshot?.body)
    }

    @Test fun lateCleanupDoesNotRemoveNewerCachedBody() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val key = CacheKeys.readme("demo", "project", null)
        cache.seed("acct-1", key, "old")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                cache.seed("acct-1", key, "new")
                return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
            }
        }
        assertNull(api.readmeEntry(repo, token = "tok"))
        assertEquals("new", cache.snapshot("acct-1", key)?.body)
    }

    @Test fun cacheCancellationPropagatesToCaller() = runTest {
        val cache = useCache("acct-1")
        val sentinel = kotlinx.coroutines.CancellationException("cache put cancelled")
        cache.onPut = { _, _ -> throw sentinel }
        server.enqueue(MockResponse().setBody(searchBody(1, "one")).addHeader("ETag", "\"v1\""))
        val error = runCatching { api.search("kotlin", "stars", 1, "tok") }.exceptionOrNull()
        assertSame(sentinel, error)
        assertNull(cache.snapshot("acct-1", CacheKeys.search("kotlin", "stars", 1)))
    }

    // ---- Pull request discussion context ----

    @Test fun pullFetchesHeadBaseStateAndStats() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """{"number":7,"state":"open","merged":false,"draft":true,"head":{"ref":"feature/x"},"base":{"ref":"main"},"additions":12,"deletions":3,"changed_files":4}"""
        ).addHeader("ETag", "\"pr1\""))
        val info = api.pull(repo, 7, "tok")
        assertEquals(7, info.number)
        assertEquals("open", info.state)
        assertFalse(info.merged)
        assertTrue(info.draft)
        assertEquals("feature/x", info.head.ref)
        assertEquals("main", info.base.ref)
        assertEquals(12, info.additions)
        assertEquals(3, info.deletions)
        assertEquals(4, info.changedFiles)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/repos/demo/project/pulls/7", req.requestUrl!!.encodedPath)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertNotNull(cache.snapshot("acct-1", CacheKeys.pull("demo", "project", 7)))
    }

    @Test fun pullReviewsUsesPagedEndpointAndParsesFields() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """[{"id":11,"user":{"login":"carol"},"state":"CHANGES_REQUESTED","body":"Please fix","submitted_at":"2027-01-01T10:00:00Z"}]"""
        ).addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        val page = api.pullReviews(repo, 7, "tok", 2)
        assertTrue(page.hasNext)
        val review = page.items.single()
        assertEquals(11L, review.id)
        assertEquals("carol", review.user?.login)
        assertEquals("CHANGES_REQUESTED", review.state)
        assertEquals("Please fix", review.body)
        assertEquals("2027-01-01T10:00:00Z", review.submittedAt)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/pulls/7/reviews", req.requestUrl!!.encodedPath)
        assertEquals("2", req.requestUrl!!.queryParameter("page"))
        assertEquals("30", req.requestUrl!!.queryParameter("per_page"))
        assertNotNull(cache.snapshot("acct-1", CacheKeys.pullReviews("demo", "project", 7, 2)))
    }

    @Test fun pullReviewCommentsParseDiffHunkAndPagination() = runTest {
        val cache = useCache("guest")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """[{"id":21,"user":{"login":"dave"},"body":"Nit","path":"src/a.kt","diff_hunk":"@@ -1,2 +1,2 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z"}]"""
        ))
        val page = api.pullReviewComments(repo, 7, null, 3)
        assertFalse(page.hasNext)
        val comment = page.items.single()
        assertEquals(21L, comment.id)
        assertEquals("dave", comment.user?.login)
        assertEquals("Nit", comment.body)
        assertEquals("src/a.kt", comment.path)
        assertTrue(comment.diffHunk!!.contains("@@ -1,2 +1,2 @@"))
        assertEquals("2027-01-01T11:00:00Z", comment.createdAt)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/pulls/7/comments", req.requestUrl!!.encodedPath)
        assertEquals("3", req.requestUrl!!.queryParameter("page"))
        assertEquals("30", req.requestUrl!!.queryParameter("per_page"))
        assertNull(req.getHeader("Authorization"))
        assertNotNull(cache.snapshot("guest", CacheKeys.pullReviewComments("demo", "project", 7, 3)))
    }

    @Test fun pullFilesUsesPagedEndpointAndParsesFields() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """[
              {"filename":"src/New.kt","status":"renamed","additions":3,"deletions":1,"changes":4,"patch":"@@ -1 +1 @@\n-old\n+new","previous_filename":"src/Old.kt","blob_url":"https://github.com/demo/project/blob/main/src/New.kt"},
              {"filename":"img.png","status":"modified","additions":0,"deletions":0,"changes":0,"patch":null}
            ]"""
        ).addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        val page = api.pullFiles(repo, 7, "tok", 2)
        assertTrue(page.hasNext)
        assertEquals(2, page.items.size)
        val renamed = page.items[0]
        assertEquals("src/New.kt", renamed.filename)
        assertEquals("renamed", renamed.status)
        assertEquals(3, renamed.additions)
        assertEquals(1, renamed.deletions)
        assertEquals(4, renamed.changes)
        assertEquals("@@ -1 +1 @@\n-old\n+new", renamed.patch)
        assertEquals("src/Old.kt", renamed.previousFilename)
        assertEquals("https://github.com/demo/project/blob/main/src/New.kt", renamed.blobUrl)
        val binary = page.items[1]
        assertEquals("img.png", binary.filename)
        assertNull(binary.patch)
        assertNull(binary.previousFilename)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/repos/demo/project/pulls/7/files", req.requestUrl!!.encodedPath)
        assertEquals("2", req.requestUrl!!.queryParameter("page"))
        assertEquals("30", req.requestUrl!!.queryParameter("per_page"))
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertNotNull(cache.snapshot("acct-1", CacheKeys.pullFiles("demo", "project", 7, 2)))
    }

    @Test fun pullFilesCachedResponseReusedOn304() = runTest {
        useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val body = """[{"filename":"a.txt","status":"modified","additions":1,"deletions":0,"changes":1,"patch":"@@ -1 +1 @@\n-a\n+b"}]"""
        server.enqueue(MockResponse().setBody(body).addHeader("ETag", "\"f1\""))
        val first = api.pullFiles(repo, 7, "tok", 1)
        assertEquals("a.txt", first.items.single().filename)
        assertFalse(first.fromCache)
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        server.enqueue(MockResponse().setResponseCode(304))
        val second = api.pullFiles(repo, 7, "tok", 1)
        assertEquals("a.txt", second.items.single().filename)
        assertFalse(second.fromCache)
        assertEquals("\"f1\"", server.takeRequest().getHeader("If-None-Match"))
        assertEquals(2, server.requestCount)
    }

    @Test fun updateWorkInvalidatesPullFilesPrefixOnlyInOwnScope() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "app", "demo/app", User("demo"), htmlUrl = "https://github.com/demo/app")
        val files7p1 = CacheKeys.pullFiles("demo", "app", 7, 1)
        val files7p2 = CacheKeys.pullFiles("demo", "app", 7, 2)
        val files8p1 = CacheKeys.pullFiles("demo", "app", 8, 1)
        val otherRepo = CacheKeys.pullFiles("demo", "other", 7, 1)
        listOf(files7p1, files7p2, files8p1, otherRepo).forEach { cache.seed("acct-1", it, "[]") }
        cache.seed("acct-2", files7p1, "[]")

        server.enqueue(MockResponse().setBody(
            """{"id":11,"number":7,"title":"Fixed","state":"closed","html_url":"https://github.com/demo/app/pull/7"}"""))
        api.updateWork(repo, pull = true, number = 7, token = "tok", state = "closed")

        assertNull(cache.snapshot("acct-1", files7p1))
        assertNull(cache.snapshot("acct-1", files7p2))
        assertNotNull(cache.snapshot("acct-1", files8p1))
        assertNotNull(cache.snapshot("acct-1", otherRepo))
        assertNotNull(cache.snapshot("acct-2", files7p1))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.pullFilesPrefix("demo", "app", 7)))
        assertFalse(cache.removedPrefixes.contains(CacheKeys.pullFilesPrefix("demo", "app", 8)))
        assertFalse(cache.removedPrefixes.contains(CacheKeys.pullFilesPrefix("demo", "other", 7)))
    }

    @Test fun timelineFetchesFirstPageWithHundredItemsAndParsesPayloads() = runTest {
        val cache = useCache("guest")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""
            [
              {"event":"merged","actor":{"login":"alice"},"created_at":"2027-01-01T12:00:00Z"},
              {"event":"renamed","actor":{"login":"alice"},"rename":{"from":"old","to":"new"},"created_at":"2027-01-02T12:00:00Z"},
              {"event":"labeled","actor":{"login":"alice"},"label":{"name":"bug"},"created_at":"2027-01-03T12:00:00Z"},
              {"event":"assigned","actor":{"login":"alice"},"assignee":{"login":"bob"},"created_at":"2027-01-04T12:00:00Z"},
              {"event":"commented","actor":{"login":"carol"},"created_at":"2027-01-05T12:00:00Z"}
            ]
        """.trimIndent()))
        val events = api.timeline(repo, 7, null)
        assertEquals(listOf("merged", "renamed", "labeled", "assigned", "commented"), events.map { it.event })
        assertEquals("alice", events.first().actor?.login)
        assertEquals("2027-01-01T12:00:00Z", events.first().createdAt)
        assertEquals("new", events[1].rename?.to)
        assertEquals("bug", events[2].label?.name)
        assertEquals("bob", events[3].assignee?.login)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/issues/7/timeline", req.requestUrl!!.encodedPath)
        assertEquals("1", req.requestUrl!!.queryParameter("page"))
        assertEquals("100", req.requestUrl!!.queryParameter("per_page"))
        assertNull(req.getHeader("Authorization"))
        assertNotNull(cache.snapshot("guest", CacheKeys.timeline("demo", "project", 7)))
    }

    @Test fun updateWorkInvalidatesPullContextKeysForThatPullOnly() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "app", "demo/app", User("demo"), htmlUrl = "https://github.com/demo/app")
        val pullKey = CacheKeys.pull("demo", "app", 7)
        val reviewsKey = CacheKeys.pullReviews("demo", "app", 7, 1)
        val commentsKey = CacheKeys.pullReviewComments("demo", "app", 7, 1)
        val timelineKey = CacheKeys.timeline("demo", "app", 7)
        val otherPullKey = CacheKeys.pull("demo", "app", 8)
        val otherReviewsKey = CacheKeys.pullReviews("demo", "app", 8, 1)
        val otherTimelineKey = CacheKeys.timeline("demo", "app", 8)
        listOf(pullKey, reviewsKey, commentsKey, timelineKey, otherPullKey, otherReviewsKey, otherTimelineKey)
            .forEach { cache.seed("acct-1", it, "{}") }
        cache.seed("acct-2", pullKey, "{}")

        server.enqueue(MockResponse().setBody(
            """{"id":11,"number":7,"title":"Fixed","state":"closed","html_url":"https://github.com/demo/app/pull/7"}"""))
        api.updateWork(repo, pull = true, number = 7, token = "tok", state = "closed")

        assertNull(cache.snapshot("acct-1", pullKey))
        assertNull(cache.snapshot("acct-1", reviewsKey))
        assertNull(cache.snapshot("acct-1", commentsKey))
        assertNull(cache.snapshot("acct-1", timelineKey))
        assertNotNull(cache.snapshot("acct-1", otherPullKey))
        assertNotNull(cache.snapshot("acct-1", otherReviewsKey))
        assertNotNull(cache.snapshot("acct-1", otherTimelineKey))
        assertNotNull(cache.snapshot("acct-2", pullKey))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.pullReviewsPrefix("demo", "app", 7)))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.pullReviewCommentsPrefix("demo", "app", 7)))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.timelinePrefix("demo", "app", 7)))
    }

    @Test fun createCommentInvalidatesTimelineForThatIssue() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "app", "demo/app", User("demo"), htmlUrl = "https://github.com/demo/app")
        val timeline7 = CacheKeys.timeline("demo", "app", 7)
        val timeline8 = CacheKeys.timeline("demo", "app", 8)
        cache.seed("acct-1", timeline7, "[]")
        cache.seed("acct-1", timeline8, "[]")

        server.enqueue(MockResponse().setBody("""{"id":99,"body":"hello","user":{"login":"demo"}}"""))
        api.createComment(repo, 7, "tok", "hello")

        assertNull(cache.snapshot("acct-1", timeline7))
        assertNotNull(cache.snapshot("acct-1", timeline8))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.timelinePrefix("demo", "app", 7)))
    }

    @Test fun updateAndDeleteCommentInvalidateRepositoryTimelinePrefix() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "app", "demo/app", User("demo"), htmlUrl = "https://github.com/demo/app")
        val timeline7 = CacheKeys.timeline("demo", "app", 7)
        val timeline8 = CacheKeys.timeline("demo", "app", 8)
        val otherRepo = CacheKeys.timeline("demo", "other", 7)
        fun seedAll() {
            cache.seed("acct-1", timeline7, "[]")
            cache.seed("acct-1", timeline8, "[]")
            cache.seed("acct-1", otherRepo, "[]")
        }

        seedAll()
        server.enqueue(MockResponse().setBody("""{"id":99,"body":"edited"}"""))
        api.updateComment(repo, 99, "tok", "edited")
        assertNull(cache.snapshot("acct-1", timeline7))
        assertNull(cache.snapshot("acct-1", timeline8))
        assertNotNull(cache.snapshot("acct-1", otherRepo))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.timelineRepoPrefix("demo", "app")))

        seedAll()
        server.enqueue(MockResponse().setResponseCode(204))
        api.deleteComment(repo, 99, "tok")
        assertNull(cache.snapshot("acct-1", timeline7))
        assertNull(cache.snapshot("acct-1", timeline8))
        assertNotNull(cache.snapshot("acct-1", otherRepo))
    }

    // ---- Reactions ----

    @Test fun reactionListsFetchFreshPagesWithPagination() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """[{"id":700,"content":"heart","user":{"login":"alice"}}]"""
        ).addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        val page = api.issueReactions(repo, 4, "tok", 1)
        assertTrue(page.hasNext)
        val reaction = page.items.single()
        assertEquals(700L, reaction.id)
        assertEquals("heart", reaction.content)
        assertEquals("alice", reaction.user?.login)
        var req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/repos/demo/project/issues/4/reactions", req.requestUrl!!.encodedPath)
        assertEquals("100", req.requestUrl!!.queryParameter("per_page"))
        assertEquals("1", req.requestUrl!!.queryParameter("page"))
        assertEquals("Bearer tok", req.getHeader("Authorization"))

        server.enqueue(MockResponse().setBody("""[{"id":701,"content":"+1","user":{"login":"bob"}}]"""))
        val commentPage = api.commentReactions(repo, 99, "tok", 2)
        assertFalse(commentPage.hasNext)
        assertEquals("+1", commentPage.items.single().content)
        req = server.takeRequest()
        assertEquals("/repos/demo/project/issues/comments/99/reactions", req.requestUrl!!.encodedPath)
        assertEquals("100", req.requestUrl!!.queryParameter("per_page"))
        assertEquals("2", req.requestUrl!!.queryParameter("page"))
    }

    @Test fun issueReactionAddAndRemoveUseReactionsEndpoints() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""{"id":700,"content":"heart","user":{"login":"alice"}}"""))
        val created = api.addIssueReaction(repo, 4, "tok", "heart")
        assertEquals(700L, created.id)
        var req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/repos/demo/project/issues/4/reactions", req.requestUrl!!.encodedPath)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertTrue(req.body.readUtf8().contains("\"content\":\"heart\""))

        server.enqueue(MockResponse().setResponseCode(204))
        api.removeIssueReaction(repo, 4, 55, "tok")
        req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/repos/demo/project/issues/4/reactions/55", req.requestUrl!!.encodedPath)
    }

    @Test fun commentReactionAddAndRemoveUseCommentReactionEndpoints() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""{"id":800,"content":"rocket","user":{"login":"alice"}}"""))
        val created = api.addCommentReaction(repo, 99, "tok", "rocket")
        assertEquals(800L, created.id)
        var req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/repos/demo/project/issues/comments/99/reactions", req.requestUrl!!.encodedPath)
        assertTrue(req.body.readUtf8().contains("\"content\":\"rocket\""))

        server.enqueue(MockResponse().setResponseCode(204))
        api.removeCommentReaction(repo, 99, 55, "tok")
        req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/repos/demo/project/issues/comments/99/reactions/55", req.requestUrl!!.encodedPath)
    }

    @Test fun invalidReactionContentIsRejectedBeforeNetwork() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        assertTrue(runCatching { api.addIssueReaction(repo, 4, "tok", "sparkles") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.addCommentReaction(repo, 99, "tok", "sparkles") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.removeIssueReaction(repo, 4, 0, "tok") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.removeCommentReaction(repo, 99, -1, "tok") }
            .exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, server.requestCount)
    }

    @Test fun issueReactionWriteInvalidatesWorkItemAndWorkListInOwnScope() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val item4 = CacheKeys.workItem("demo", "project", 4)
        val item5 = CacheKeys.workItem("demo", "project", 5)
        val listKey = CacheKeys.work("demo", "project", false, "open", 1)
        listOf(item4, item5, listKey).forEach { cache.seed("acct-1", it, "{}") }
        cache.seed("acct-2", item4, "{}")

        server.enqueue(MockResponse().setBody("""{"id":700,"content":"heart","user":{"login":"alice"}}"""))
        api.addIssueReaction(repo, 4, "tok", "heart")

        assertNull(cache.snapshot("acct-1", item4))
        assertNull(cache.snapshot("acct-1", listKey))
        assertNotNull(cache.snapshot("acct-1", item5))
        assertNotNull(cache.snapshot("acct-2", item4))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.workPrefix("demo", "project")))
    }

    @Test fun commentReactionWriteInvalidatesRepositoryCommentPagesOnly() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val comments4 = CacheKeys.comments("demo", "project", 4, 1)
        val comments5 = CacheKeys.comments("demo", "project", 5, 1)
        val otherRepo = CacheKeys.comments("demo", "other", 4, 1)
        listOf(comments4, comments5, otherRepo).forEach { cache.seed("acct-1", it, "[]") }

        server.enqueue(MockResponse().setBody("""{"id":800,"content":"rocket","user":{"login":"alice"}}"""))
        api.addCommentReaction(repo, 99, "tok", "rocket")

        assertNull(cache.snapshot("acct-1", comments4))
        assertNull(cache.snapshot("acct-1", comments5))
        assertNotNull(cache.snapshot("acct-1", otherRepo))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.commentsRepoPrefix("demo", "project")))
    }

    @Test fun pullReviewCommentReactionsFetchFreshPagesWithPagination() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """[{"id":700,"content":"heart","user":{"login":"alice"}}]"""
        ).addHeader("Link", "<https://api.github.com/next>; rel=\"next\""))
        val page = api.pullReviewCommentReactions(repo, 2, "tok", 1)
        assertTrue(page.hasNext)
        val reaction = page.items.single()
        assertEquals(700L, reaction.id)
        assertEquals("heart", reaction.content)
        assertEquals("alice", reaction.user?.login)
        var req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/repos/demo/project/pulls/comments/2/reactions", req.requestUrl!!.encodedPath)
        assertEquals("100", req.requestUrl!!.queryParameter("per_page"))
        assertEquals("1", req.requestUrl!!.queryParameter("page"))
        assertEquals("Bearer tok", req.getHeader("Authorization"))

        server.enqueue(MockResponse().setBody("""[{"id":701,"content":"+1","user":{"login":"bob"}}]"""))
        val nextPage = api.pullReviewCommentReactions(repo, 2, "tok", 2)
        assertFalse(nextPage.hasNext)
        assertEquals("+1", nextPage.items.single().content)
        req = server.takeRequest()
        assertEquals("/repos/demo/project/pulls/comments/2/reactions", req.requestUrl!!.encodedPath)
        assertEquals("100", req.requestUrl!!.queryParameter("per_page"))
        assertEquals("2", req.requestUrl!!.queryParameter("page"))

        server.enqueue(MockResponse().setBody(
            """{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","reactions":{"total_count":1,"heart":1}}"""
        ))
        val comment = api.pullReviewComment(repo, 2, "tok")
        assertEquals(2L, comment.id)
        assertEquals(1, comment.reactions?.heart)
        req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/repos/demo/project/pulls/comments/2", req.requestUrl!!.encodedPath)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
    }

    @Test fun pullReviewCommentReactionAddAndRemoveUseReactionEndpoints() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""{"id":800,"content":"heart","user":{"login":"alice"}}"""))
        val created = api.addPullReviewCommentReaction(repo, 2, "tok", "heart")
        assertEquals(800L, created.id)
        var req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/repos/demo/project/pulls/comments/2/reactions", req.requestUrl!!.encodedPath)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertTrue(req.body.readUtf8().contains("\"content\":\"heart\""))

        server.enqueue(MockResponse().setResponseCode(204))
        api.removePullReviewCommentReaction(repo, 2, 55, "tok")
        req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/repos/demo/project/pulls/comments/2/reactions/55", req.requestUrl!!.encodedPath)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
    }

    @Test fun invalidPullReviewCommentReactionInputsAreRejectedBeforeNetwork() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        assertTrue(runCatching { api.addPullReviewCommentReaction(repo, 2, "tok", "sparkles") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.removePullReviewCommentReaction(repo, 2, 0, "tok") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.removePullReviewCommentReaction(repo, 2, -1, "tok") }
            .exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, server.requestCount)
    }

    @Test fun pullReviewCommentReactionWriteInvalidatesRepositoryReviewCommentPagesOnly() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val page7 = CacheKeys.pullReviewComments("demo", "project", 7, 1)
        val page8 = CacheKeys.pullReviewComments("demo", "project", 8, 1)
        val otherRepo = CacheKeys.pullReviewComments("demo", "other", 7, 1)
        listOf(page7, page8, otherRepo).forEach { cache.seed("acct-1", it, "[]") }
        cache.seed("acct-2", page7, "[]")

        server.enqueue(MockResponse().setBody("""{"id":800,"content":"heart","user":{"login":"alice"}}"""))
        api.addPullReviewCommentReaction(repo, 2, "tok", "heart")

        assertNull(cache.snapshot("acct-1", page7))
        assertNull(cache.snapshot("acct-1", page8))
        assertNotNull(cache.snapshot("acct-1", otherRepo))
        assertNotNull(cache.snapshot("acct-2", page7))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.pullReviewCommentsRepoPrefix("demo", "project")))
    }

    @Test fun replyToPullReviewCommentPostsBodyAndParsesReply() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """{"id":555,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":123,"created_at":"2027-01-02T10:00:00Z"}"""
        ))
        val reply = api.replyToPullReviewComment(repo, 7, 123, "test-token", "Thanks")
        assertEquals(555L, reply.id)
        assertEquals(123L, reply.inReplyToId)
        assertEquals("Thanks", reply.body)
        assertEquals("alice", reply.user?.login)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/repos/demo/project/pulls/7/comments/123/replies", req.requestUrl!!.encodedPath)
        assertEquals("""{"body":"Thanks"}""", req.body.readUtf8())
        assertEquals("Bearer test-token", req.getHeader("Authorization"))
    }

    @Test fun invalidReplyInputsAreRejectedBeforeNetwork() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        assertTrue(runCatching { api.replyToPullReviewComment(repo, 7, 123, "tok", "  \n ") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.replyToPullReviewComment(repo, 7, 0, "tok", "Thanks") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.replyToPullReviewComment(repo, 7, -1, "tok", "Thanks") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.replyToPullReviewComment(repo, 0, 123, "tok", "Thanks") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.replyToPullReviewComment(repo, -1, 123, "tok", "Thanks") }
            .exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, server.requestCount)
    }

    @Test fun replyInvalidatesRepositoryReviewCommentPagesOnlyInOwnScope() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val page7 = CacheKeys.pullReviewComments("demo", "project", 7, 1)
        val page8 = CacheKeys.pullReviewComments("demo", "project", 8, 1)
        val otherRepo = CacheKeys.pullReviewComments("demo", "other", 7, 1)
        val timeline7 = CacheKeys.timeline("demo", "project", 7)
        listOf(page7, page8, otherRepo, timeline7).forEach { cache.seed("acct-1", it, "[]") }
        cache.seed("acct-2", page7, "[]")

        server.enqueue(MockResponse().setBody(
            """{"id":555,"user":{"login":"alice"},"body":"Thanks","in_reply_to_id":123}"""
        ))
        api.replyToPullReviewComment(repo, 7, 123, "tok", "Thanks")

        assertNull(cache.snapshot("acct-1", page7))
        assertNull(cache.snapshot("acct-1", page8))
        assertNotNull(cache.snapshot("acct-1", otherRepo))
        assertNotNull(cache.snapshot("acct-1", timeline7))
        assertNotNull(cache.snapshot("acct-2", page7))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.pullReviewCommentsRepoPrefix("demo", "project")))
        assertFalse(cache.removedPrefixes.contains(CacheKeys.timelinePrefix("demo", "project", 7)))
    }

    @Test fun submitPullReviewPostsEventAndBodyAndParsesReview() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody(
            """{"id":601,"user":{"login":"alice"},"state":"COMMENTED","body":"Please fix","submitted_at":"2027-01-02T10:00:00Z"}"""
        ))
        val review = api.submitPullReview(repo, 7, "test-token", "COMMENT", "Please fix")
        assertEquals(601L, review.id)
        assertEquals("alice", review.user?.login)
        assertEquals("COMMENTED", review.state)
        assertEquals("Please fix", review.body)
        assertEquals("2027-01-02T10:00:00Z", review.submittedAt)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/repos/demo/project/pulls/7/reviews", req.requestUrl!!.encodedPath)
        assertEquals("""{"event":"COMMENT","body":"Please fix"}""", req.body.readUtf8())
        assertEquals("Bearer test-token", req.getHeader("Authorization"))
    }

    @Test fun approveWithBlankBodyOmitsBodyKey() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""{"id":602,"state":"APPROVED"}"""))
        val review = api.submitPullReview(repo, 7, "tok", "APPROVE", "  \n ")
        assertEquals(602L, review.id)
        assertEquals("APPROVED", review.state)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/repos/demo/project/pulls/7/reviews", req.requestUrl!!.encodedPath)
        assertEquals("""{"event":"APPROVE"}""", req.body.readUtf8())
        assertEquals(1, server.requestCount)
    }

    @Test fun invalidReviewInputsAreRejectedBeforeNetwork() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        assertTrue(runCatching { api.submitPullReview(repo, 7, "tok", "DISMISS", "x") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.submitPullReview(repo, 0, "tok", "APPROVE", "") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.submitPullReview(repo, -1, "tok", "APPROVE", "") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.submitPullReview(repo, 7, "tok", "COMMENT", "  \n ") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.submitPullReview(repo, 7, "tok", "REQUEST_CHANGES", "") }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { api.submitPullReview(repo, 7, "tok", "APPROVE", "a".repeat(65537)) }
            .exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, server.requestCount)
    }

    @Test fun submitReviewInvalidatesOnlyThatPullReviewPagesInOwnScope() = runTest {
        val cache = useCache("acct-1")
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        val reviews7p1 = CacheKeys.pullReviews("demo", "project", 7, 1)
        val reviews7p2 = CacheKeys.pullReviews("demo", "project", 7, 2)
        val reviews8p1 = CacheKeys.pullReviews("demo", "project", 8, 1)
        val comments7 = CacheKeys.pullReviewComments("demo", "project", 7, 1)
        val timeline7 = CacheKeys.timeline("demo", "project", 7)
        val work7 = CacheKeys.workItem("demo", "project", 7)
        listOf(reviews7p1, reviews7p2, reviews8p1, comments7, timeline7, work7)
            .forEach { cache.seed("acct-1", it, "{}") }
        cache.seed("acct-2", reviews7p1, "{}")

        server.enqueue(MockResponse().setBody("""{"id":603,"state":"APPROVED"}"""))
        api.submitPullReview(repo, 7, "tok", "APPROVE", "")

        assertNull(cache.snapshot("acct-1", reviews7p1))
        assertNull(cache.snapshot("acct-1", reviews7p2))
        assertNotNull(cache.snapshot("acct-1", reviews8p1))
        assertNotNull(cache.snapshot("acct-1", comments7))
        assertNotNull(cache.snapshot("acct-1", timeline7))
        assertNotNull(cache.snapshot("acct-1", work7))
        assertNotNull(cache.snapshot("acct-2", reviews7p1))
        assertTrue(cache.removedPrefixes.contains(CacheKeys.pullReviewsPrefix("demo", "project", 7)))
        assertFalse(cache.removedPrefixes.contains(CacheKeys.pullReviewsPrefix("demo", "project", 8)))
        assertFalse(cache.removedPrefixes.contains(CacheKeys.pullReviewCommentsPrefix("demo", "project", 7)))
        assertFalse(cache.removedPrefixes.contains(CacheKeys.timelinePrefix("demo", "project", 7)))
    }

    @Test fun submitRequestChangesAcceptsMaxLengthBodyAndPreservesWhitespace() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""{"id":604,"state":"CHANGES_REQUESTED","body":"note"}"""))
        val body = "  " + "a".repeat(65_534)
        assertEquals(65_536, body.length)
        val review = api.submitPullReview(repo, 7, "tok", "REQUEST_CHANGES", body)
        assertEquals("CHANGES_REQUESTED", review.state)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/pulls/7/reviews", req.requestUrl!!.encodedPath)
        val sent = req.body.readUtf8()
        assertTrue(sent.startsWith("""{"event":"REQUEST_CHANGES","body":"  aaa"""))
        assertTrue(sent.endsWith("""aaa"}"""))
        assertTrue(sent.contains("a".repeat(65_534)))
    }
}
