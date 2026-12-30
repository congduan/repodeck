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

    @Test fun commentsReadAllowsAnonymousAccess() = runTest {
        val repo = Repo(1, "project", "demo/project", User("demo"), htmlUrl = "https://github.com/demo/project")
        server.enqueue(MockResponse().setBody("""[{"id":1,"body":"hi","user":{"login":"x"}}]"""))
        val page = api.comments(repo, 2, null, 1)
        assertEquals("hi", page.items.single().body)
        val req = server.takeRequest()
        assertEquals("/repos/demo/project/issues/2/comments", req.requestUrl!!.encodedPath)
        assertNull(req.getHeader("Authorization"))
    }
}
