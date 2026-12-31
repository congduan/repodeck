package com.congduan.repodeck.data

import java.util.Base64
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
}
