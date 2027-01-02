package com.congduan.repodeck.ui

import com.congduan.repodeck.data.AccountVault
import com.congduan.repodeck.data.CredentialStore
import com.congduan.repodeck.data.GitHubApi
import com.congduan.repodeck.data.RefKind
import com.congduan.repodeck.data.Repo
import com.congduan.repodeck.data.StoredAccount
import com.congduan.repodeck.data.User
import com.congduan.repodeck.data.cache.CacheKeys
import com.congduan.repodeck.data.cache.FakeResponseCache
import androidx.lifecycle.viewModelScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class DeckViewModelTest {

    private class FakeCredentialStore(initial: AccountVault = AccountVault()) : CredentialStore {
        var vault = initial
        var legacy: String? = null
        var cleared = false
        override fun readVault() = vault
        override fun writeVault(v: AccountVault): Boolean { vault = v; return true }
        override fun readLegacyToken() = legacy
        override fun clearAll(): Boolean { cleared = true; vault = AccountVault(); return true }
    }

    private data class Rec(val method: String, val path: String, val auth: String?, val etag: String? = null)

    private lateinit var server: MockWebServer
    private lateinit var api: GitHubApi
    private val mainDispatcher = StandardTestDispatcher()
    private val requests = CopyOnWriteArrayList<Rec>()
    private val handlers = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()
    private val vms = mutableListOf<DeckViewModel>()

    @Before fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        server = MockWebServer()
        server.start()
        installDefaults()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: request.path.orEmpty()
                requests += Rec(request.method.orEmpty(), path, request.getHeader("Authorization"),
                    request.getHeader("If-None-Match"))
                return handlers[path]?.invoke(request)
                    ?: json("""{"message":"not found"}""", 404)
            }
        }
        api = GitHubApi(
            server.url("/"),
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build(),
        )
    }

    @After fun tearDown() {
        vms.forEach { it.viewModelScope.cancel() }
        vms.clear()
        Dispatchers.resetMain()
        server.shutdown()
    }

    private fun json(body: String, code: Int = 200): MockResponse =
        MockResponse().setResponseCode(code).setBody(body).addHeader("Content-Type", "application/json")

    private fun repoJson(id: Long, name: String): String =
        """{"id":$id,"name":"$name","full_name":"demo/$name","owner":{"login":"demo"},"html_url":"https://github.com/demo/$name","default_branch":"main"}"""

    private fun sampleRepo() = Repo(
        id = 10,
        name = "sample",
        fullName = "demo/sample",
        owner = User("demo"),
        htmlUrl = "https://github.com/demo/sample",
        defaultBranch = "main",
    )

    private fun installDefaults() {
        handlers["/user"] = { request ->
            when (request.getHeader("Authorization")) {
                "Bearer tok-bob" -> json("""{"login":"bob","id":2}""")
                "Bearer tok-alice" -> json("""{"login":"alice","id":1}""")
                else -> json("""{"login":"ghost","id":9}""")
            }
        }
        handlers["/search/repositories"] = {
            json("""{"items":[{"id":10,"name":"sample","full_name":"demo/sample","owner":{"login":"demo"},"html_url":"https://github.com/demo/sample","stargazers_count":5,"default_branch":"main"}]}""")
        }
        handlers["/repos/demo/sample"] = {
            json("""{"id":10,"name":"sample","full_name":"demo/sample","owner":{"login":"demo"},"html_url":"https://github.com/demo/sample","default_branch":"main"}""")
        }
        handlers["/repos/demo/sample/readme"] = {
            json("""{"name":"README.md","path":"README.md","type":"file","size":5,"encoding":"base64","content":"aGVsbG8=","sha":"abc"}""")
        }
        handlers["/repos/demo/sample/contents"] = {
            json("""[{"name":"a.txt","path":"a.txt","type":"file","size":5,"sha":"s1"}]""")
        }
        handlers["/repos/demo/sample/contents/a.txt"] = {
            json("""{"name":"a.txt","path":"a.txt","type":"file","size":5,"encoding":"base64","content":"aGVsbG8=","sha":"s1"}""")
        }
        handlers["/repos/demo/sample/issues/7"] = {
            json("""{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}""")
        }
        handlers["/repos/demo/sample/issues/7/comments"] = { json("[]") }
        handlers["/repos/demo/sample/issues/8/comments"] = { json("[]") }
        handlers["/repos/demo/sample/pulls/7"] = {
            json("""{"number":7,"state":"open","merged":false,"draft":false,"head":{"ref":"feature/x"},"base":{"ref":"main"},"additions":5,"deletions":2,"changed_files":3}""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = {
            json("""[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            json("""[{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/pulls/7/files"] = {
            json("""[{"filename":"a.txt","status":"modified","additions":1,"deletions":0,"changes":1,"patch":"@@ -1 +1 @@\n-old\n+new"}]""")
        }
        handlers["/repos/demo/sample/issues/7/timeline"] = {
            json("""[{"event":"merged","actor":{"login":"alice"},"created_at":"2027-01-01T12:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/issues"] = { json("[]") }
        handlers["/repos/demo/sample/pulls"] = { json("[]") }
        handlers["/repos/demo/sample/releases"] = { json("[]") }
        handlers["/repos/demo/sample/branches"] = {
            json("""[{"name":"main","commit":{"sha":"abc"}}]""")
        }
        handlers["/repos/demo/sample/tags"] = {
            json("""[{"name":"v1.0","commit":{"sha":"def"}}]""")
        }
        handlers["/user/starred/demo/sample"] = { MockResponse().setResponseCode(204) }
        handlers["/user/repos"] = { json("[]") }
        handlers["/notifications"] = { json("[]") }
    }

    private fun createVm(
        initialVault: AccountVault = AccountVault(),
        cache: FakeResponseCache = FakeResponseCache(),
    ): Pair<DeckViewModel, FakeCredentialStore> {
        val store = FakeCredentialStore(initialVault)
        api.responseCache = cache
        api.setCacheScope("guest")
        val vm = DeckViewModel(api, store, mainDispatcher, cache)
        vms += vm
        return vm to store
    }

    private fun awaitUntil(label: String = "condition", timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("Timed out waiting for $label")
            mainDispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(10)
        }
        mainDispatcher.scheduler.advanceUntilIdle()
    }

    private fun awaitInitialIdle(vm: DeckViewModel) {
        awaitUntil(label = "initial anonymous load") {
            requests.any { it.path == "/search/repositories" } &&
                !vm.state.value.loading &&
                !vm.state.value.authenticating
        }
    }

    private fun singleAccountVault() = AccountVault(
        activeId = 1L,
        accounts = listOf(StoredAccount(1L, "alice", "tok-alice")),
    )

    private fun twoAccountVault() = AccountVault(
        activeId = 1L,
        accounts = listOf(
            StoredAccount(1L, "alice", "tok-alice"),
            StoredAccount(2L, "bob", "tok-bob"),
        ),
    )

    @Test
    fun blankTokenIsRejectedWithoutNetwork() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm()
        awaitInitialIdle(vm)
        vm.signIn("  ")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Enter a valid GitHub personal access token.", vm.state.value.authError)
        assertTrue(requests.none { it.auth != null })
    }

    @Test
    fun signInStoresAccountAndLoadsDiscover() = runTest(mainDispatcher.scheduler) {
        val (vm, store) = createVm()
        awaitInitialIdle(vm)
        vm.signIn("tok-alice")
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val s = vm.state.value
        assertFalse(s.authenticating)
        assertNull(s.authError)
        assertEquals("tok-alice", store.vault.active()?.token)
        assertTrue(requests.any { it.path == "/search/repositories" && it.auth == "Bearer tok-alice" })
    }

    @Test
    fun signIn401ReportsInvalidToken() = runTest(mainDispatcher.scheduler) {
        handlers["/user"] = { json("""{"message":"bad"}""", 401) }
        val (vm, _) = createVm()
        awaitInitialIdle(vm)
        vm.signIn("tok-bad")
        awaitUntil("auth error") { vm.state.value.authError != null }
        assertEquals("Token invalid or expired. Check your account.", vm.state.value.authError)
        assertNull(vm.state.value.account)
    }

    @Test
    fun switchAccountFailureKeepsPreviousAccount() = runTest(mainDispatcher.scheduler) {
        val (vm, store) = createVm(twoAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/user"] = { request ->
            if (request.getHeader("Authorization") == "Bearer tok-bob") json("""{"message":"bad"}""", 401)
            else json("""{"login":"alice","id":1}""")
        }
        vm.switchAccount(2)
        awaitUntil("switch error") { vm.state.value.authError != null }
        assertEquals(
            "Could not switch account: Token invalid or expired. Check your account.",
            vm.state.value.authError,
        )
        assertFalse(vm.state.value.switching)
        assertEquals("alice", vm.state.value.account?.login)
        assertEquals(1L, store.vault.activeId)
    }

    @Test
    fun switchAccountSuccessVerifiesTokenAndClearsContent() = runTest(mainDispatcher.scheduler) {
        val (vm, store) = createVm(twoAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.switchAccount(2)
        awaitUntil("bob signed in") { vm.state.value.account?.login == "bob" && !vm.state.value.loading }
        val s = vm.state.value
        assertNull(s.detail)
        assertTrue(s.detailStack.isEmpty())
        assertEquals(true, s.accounts.firstOrNull { it.login == "bob" }?.active)
        assertEquals(2L, store.vault.activeId)
        assertTrue(requests.any { it.path == "/search/repositories" && it.auth == "Bearer tok-bob" })
    }

    @Test
    fun signOutPromotesNextSavedAccount() = runTest(mainDispatcher.scheduler) {
        val (vm, store) = createVm(twoAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.signOut()
        awaitUntil("bob promoted") { vm.state.value.account?.login == "bob" }
        assertFalse(store.cleared)
        assertEquals(2L, store.vault.activeId)
        assertEquals(1, vm.state.value.accounts.size)
    }

    @Test
    fun signOutLastAccountClearsCredentials() = runTest(mainDispatcher.scheduler) {
        val (vm, store) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.signOut()
        awaitUntil("signed out") { !vm.state.value.authenticating && vm.state.value.account == null }
        assertTrue(store.cleared)
        assertTrue(vm.state.value.accounts.isEmpty())
        assertEquals(Destination.Account, vm.state.value.destination)
    }

    @Test
    fun listCacheRestoresWithoutRefetchAndRefreshInvalidates() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/user/repos"] = { json("[${repoJson(21, "mine-one")}]") }
        vm.go(Destination.Repositories)
        awaitUntil("repos loaded") {
            vm.state.value.repos.singleOrNull()?.name == "mine-one" && !vm.state.value.loading
        }
        assertEquals(1, requests.count { it.path == "/user/repos" })
        vm.go(Destination.Discover)
        vm.go(Destination.Repositories)
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals("mine-one", vm.state.value.repos.singleOrNull()?.name)
        assertEquals(1, requests.count { it.path == "/user/repos" })
        handlers["/user/repos"] = { json("[${repoJson(22, "mine-two")}]") }
        vm.refresh()
        awaitUntil("refreshed") {
            vm.state.value.repos.singleOrNull()?.name == "mine-two" && !vm.state.value.loading
        }
        assertEquals(2, requests.count { it.path == "/user/repos" })
    }

    @Test
    fun inAppLinkOpensPullRequestAndBackRestoresRepository() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        val before = vm.state.value.detail
        assertFalse(vm.openInternalLink("https://example.com/x"))
        assertFalse(vm.openInternalLink("javascript:alert(1)"))
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before?.repo?.id, vm.state.value.detail?.repo?.id)
        assertNull(vm.state.value.detail?.selectedWork)

        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("pull request open") { vm.state.value.detail?.selectedWork?.number == 7 }
        val d = vm.state.value.detail!!
        assertEquals(DetailTab.Pulls, d.tab)
        assertEquals("all", d.itemState)
        assertTrue(d.linkEntry)
        assertEquals(1, vm.state.value.detailStack.size)

        assertTrue(vm.back())
        val restored = vm.state.value.detail!!
        assertNull(restored.selectedWork)
        assertFalse(restored.linkEntry)
        assertTrue(vm.state.value.detailStack.isEmpty())
        assertEquals(10L, restored.repo.id)

        assertTrue(vm.back())
        assertNull(vm.state.value.detail)
    }

    @Test
    fun tagSelectionDisablesEditing() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Code)
        awaitUntil("code entries loaded") { vm.state.value.detail?.entries?.isNotEmpty() == true }
        vm.openEntry(vm.state.value.detail!!.entries.first())
        awaitUntil("file loaded") {
            val d = vm.state.value.detail
            d?.file?.sha == "s1" && d.fileText != null
        }
        vm.selectRef("v1.0", RefKind.Tag)
        awaitUntil("tag loaded") {
            val d = vm.state.value.detail
            d?.refKind == RefKind.Tag && d.loading == false && d.entries.isNotEmpty()
        }
        vm.openEntry(vm.state.value.detail!!.entries.first())
        awaitUntil("tag file loaded") {
            val d = vm.state.value.detail
            d?.file?.sha == "s1" && d.fileText != null
        }
        assertTrue(vm.state.value.detail!!.editingDisabled)
        val writeMethods = setOf("PUT", "PATCH", "POST", "DELETE")
        assertEquals(0, requests.count { it.method in writeMethods })

        vm.saveFile("new content", "msg")
        vm.saveReadme("new", "msg")
        mainDispatcher.scheduler.advanceUntilIdle()
        Thread.sleep(50)
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, requests.count { it.method in writeMethods })
        val d = vm.state.value.detail!!
        assertFalse(d.writeBusy)
        assertNull(d.writeNotice)
        assertNull(d.writeError)

        vm.selectRef("main", RefKind.Branch)
        awaitUntil("branch loaded") {
            val cur = vm.state.value.detail
            cur?.refKind == RefKind.Branch && cur.loading == false
        }
        assertFalse(vm.state.value.detail!!.editingDisabled)
    }

    @Test
    fun rateLimitConflictAndTooManyRequestsMessages() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample"] = {
            json("""{"message":"rate"}""", 403).addHeader("X-RateLimit-Remaining", "0")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("rate limit error") { vm.state.value.detail?.error != null }
        assertEquals("GitHub rate limit reached. Wait or sign in.", vm.state.value.detail?.error)

        handlers["/repos/demo/sample"] = { json("""{"message":"conflict"}""", 409) }
        vm.refreshDetail()
        awaitUntil("conflict error") { vm.state.value.detail?.error != null }
        assertEquals("Conflict: the content changed on GitHub. Reload and try again.", vm.state.value.detail?.error)

        handlers["/repos/demo/sample"] = { json("""{"message":"too many"}""", 429) }
        vm.refreshDetail()
        awaitUntil("too many requests error") { vm.state.value.detail?.error != null }
        assertEquals("Too many requests. Please try again later.", vm.state.value.detail?.error)
    }

    @Test
    fun staleListResponseIsDroppedAfterAccountSwitch() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(twoAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val aliceStarted = CountDownLatch(1)
        val releaseAlice = CountDownLatch(1)
        handlers["/user/repos"] = { request ->
            when (request.getHeader("Authorization")) {
                "Bearer tok-alice" -> {
                    aliceStarted.countDown()
                    try {
                        assertTrue("alice request not released", releaseAlice.await(5, TimeUnit.SECONDS))
                    } finally {
                        releaseAlice.countDown()
                    }
                    json("[${repoJson(31, "alice-repo")}]")
                }
                "Bearer tok-bob" -> json("[${repoJson(32, "bob-repo")}]")
                else -> json("[]")
            }
        }
        vm.go(Destination.Repositories)
        awaitUntil("alice repos request started") { aliceStarted.count == 0L }
        vm.switchAccount(2)
        awaitUntil("bob switched") {
            vm.state.value.account?.login == "bob" &&
                !vm.state.value.loading &&
                vm.state.value.repos.any { it.name == "bob-repo" }
        }
        releaseAlice.countDown()
        Thread.sleep(700)
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("bob-repo"), vm.state.value.repos.map { it.name })
        assertNull(vm.state.value.error)
    }

    @Test
    fun switchedAccountDoesNotReusePreviousAccountsEtag() = runTest(mainDispatcher.scheduler) {
        handlers["/search/repositories"] = {
            json("""{"items":[${repoJson(10, "sample")}]}""").addHeader("ETag", "\"etag-a\"")
        }
        val (vm, _) = createVm(twoAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        assertTrue(requests.any { it.path == "/search/repositories" && it.auth == "Bearer tok-alice" })
        vm.switchAccount(2)
        awaitUntil("bob signed in") { vm.state.value.account?.login == "bob" && !vm.state.value.loading }
        val bobSearch = requests.last { it.path == "/search/repositories" && it.auth == "Bearer tok-bob" }
        assertNull(bobSearch.etag)
    }

    @Test
    fun signOutLastAccountClearsResponseCache() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        val (vm, store) = createVm(singleAccountVault(), cache)
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.signOut()
        awaitUntil("signed out") { !vm.state.value.authenticating && vm.state.value.account == null }
        assertTrue(store.cleared)
        assertTrue(cache.clearAllCalled)
    }

    @Test
    fun signOutPromotesNextAndClearsDepartingCacheScope() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        val (vm, store) = createVm(twoAccountVault(), cache)
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.signOut()
        awaitUntil("bob promoted") { vm.state.value.account?.login == "bob" }
        assertTrue(cache.clearedScopes.contains("acct-1"))
        assertFalse(cache.clearedScopes.contains("acct-2"))
        assertFalse(cache.clearAllCalled)
        assertFalse(store.cleared)
        assertEquals(2L, store.vault.activeId)
    }

    @Test
    fun signOutReportsScopeCacheFailureWithoutDeletingToken() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        cache.failClearScope = true
        val (vm, store) = createVm(twoAccountVault(), cache)
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.signOut()
        awaitUntil("cache clear error") { vm.state.value.authError != null }
        assertEquals(
            "Could not clear cached data on this device. Sign out again or clear app storage.",
            vm.state.value.authError,
        )
        assertFalse(vm.state.value.authenticating)
        assertFalse(store.cleared)
        assertEquals(1L, store.vault.activeId)
        assertEquals(2, store.vault.accounts.size)
    }

    @Test
    fun signOutReportsCacheClearAllFailureWithoutDeletingToken() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        cache.failClearAll = true
        val (vm, store) = createVm(singleAccountVault(), cache)
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.signOut()
        awaitUntil("cache clear error") { vm.state.value.authError != null }
        assertEquals(
            "Could not clear cached data on this device. Sign out again or clear app storage.",
            vm.state.value.authError,
        )
        assertFalse(vm.state.value.authenticating)
        assertFalse(store.cleared)
        assertEquals(1L, store.vault.activeId)
        assertEquals(1, store.vault.accounts.size)
    }

    @Test
    fun removingSavedAccountClearsOnlyItsCacheScope() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        val (vm, _) = createVm(twoAccountVault(), cache)
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.removeAccount(2)
        awaitUntil("bob removed") { vm.state.value.accounts.size == 1 }
        assertTrue(cache.clearedScopes.contains("acct-2"))
        assertFalse(cache.clearedScopes.contains("acct-1"))
    }

    @Test
    fun removingSavedAccountReportsCacheFailureWithoutDeletingToken() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        cache.failClearScope = true
        val (vm, store) = createVm(twoAccountVault(), cache)
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        vm.removeAccount(2)
        awaitUntil("cache clear error") { vm.state.value.authError != null }
        assertEquals(
            "Could not clear cached data on this device. Try again or clear app storage.",
            vm.state.value.authError,
        )
        assertEquals(listOf("alice", "bob"), vm.state.value.accounts.map { it.login }.sorted())
        assertEquals(2, store.vault.accounts.size)
        assertTrue(store.vault.accounts.any { it.id == 2L })
    }

    @Test
    fun offlineFallbackShowsNoticeAndOnlineLoadClearsIt() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        cache.seed(
            "acct-1",
            CacheKeys.search("stars:>5000", "stars", 1),
            """{"items":[${repoJson(41, "cached-repo")}]}""",
            etag = "\"e1\"",
        )
        val sever = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        handlers["/user"] = { sever() }
        handlers["/search/repositories"] = { sever() }
        val (vm, _) = createVm(singleAccountVault(), cache)
        awaitUntil("cached repos loaded") {
            vm.state.value.account?.login == "alice" &&
                !vm.state.value.loading &&
                vm.state.value.repos.isNotEmpty()
        }
        assertEquals("cached-repo", vm.state.value.repos.single().name)
        assertTrue(vm.state.value.offlineNotice)
    }

    @Test
    fun onlineLoadWithPrefetchedCacheShowsNoOfflineNotice() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        cache.seed(
            "acct-1",
            CacheKeys.search("stars:>5000", "stars", 1),
            """{"items":[${repoJson(41, "cached-repo")}]}""",
            etag = "\"e1\"",
        )
        handlers["/search/repositories"] = {
            json("""{"items":[${repoJson(42, "live-repo")}]}""").addHeader("ETag", "\"e2\"")
        }
        val (vm, _) = createVm(singleAccountVault(), cache)
        awaitUntil("live repos loaded") {
            vm.state.value.account?.login == "alice" &&
                !vm.state.value.loading &&
                vm.state.value.repos.any { it.name == "live-repo" }
        }
        assertFalse(vm.state.value.offlineNotice)
        assertTrue(requests.any { it.path == "/search/repositories" && it.etag == "\"e1\"" })
        assertEquals("\"e2\"", cache.snapshot("acct-1", CacheKeys.search("stars:>5000", "stars", 1))?.etag)
    }

    @Test
    fun offlineFallbackWithEmptyCachedListStillShowsOfflineNotice() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        cache.seed(
            "acct-1",
            CacheKeys.search("stars:>5000", "stars", 1),
            """{"items":[]}""",
            etag = "\"e1\"",
        )
        val sever = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        handlers["/user"] = { sever() }
        handlers["/search/repositories"] = { sever() }
        val (vm, _) = createVm(singleAccountVault(), cache)
        awaitUntil("empty cached list loaded") {
            vm.state.value.account?.login == "alice" &&
                !vm.state.value.loading &&
                vm.state.value.offlineNotice
        }
        assertTrue(vm.state.value.repos.isEmpty())
        assertTrue(vm.state.value.offlineNotice)
    }

    @Test
    fun offlineNoticeSurvivesDestinationSwitchFromSnapshot() = runTest(mainDispatcher.scheduler) {
        val cache = FakeResponseCache()
        cache.seed(
            "acct-1",
            CacheKeys.search("stars:>5000", "stars", 1),
            """{"items":[${repoJson(41, "cached-repo")}]}""",
            etag = "\"e1\"",
        )
        val sever = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        handlers["/user"] = { sever() }
        handlers["/search/repositories"] = { sever() }
        handlers["/user/repos"] = { sever() }
        val (vm, _) = createVm(singleAccountVault(), cache)
        awaitUntil("cached repos loaded") {
            vm.state.value.account?.login == "alice" &&
                !vm.state.value.loading &&
                vm.state.value.repos.isNotEmpty()
        }
        assertTrue(vm.state.value.offlineNotice)

        vm.go(Destination.Repositories)
        awaitUntil("repositories request failed") {
            vm.state.value.destination == Destination.Repositories &&
                !vm.state.value.loading &&
                vm.state.value.error != null
        }
        assertFalse(vm.state.value.offlineNotice)

        vm.go(Destination.Discover)
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals("cached-repo", vm.state.value.repos.singleOrNull()?.name)
        assertTrue(vm.state.value.offlineNotice)
    }

    @Test
    fun openingPullLoadsContextConcurrentlyIntoState() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val others = CountDownLatch(3)
        handlers["/repos/demo/sample/pulls/7/reviews"] = {
            others.countDown()
            json("""[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            others.countDown()
            json("""[{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/issues/7/timeline"] = {
            others.countDown()
            json("""[{"event":"merged","actor":{"login":"alice"},"created_at":"2027-01-01T12:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/pulls/7"] = {
            if (!others.await(5, TimeUnit.SECONDS)) json("""{"message":"sequential"}""", 500)
            else json("""{"number":7,"state":"open","merged":false,"draft":false,"head":{"ref":"feature/x"},"base":{"ref":"main"},"additions":5,"deletions":2,"changed_files":3}""")
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.pullInfo != null && d.pullReviews.isNotEmpty() &&
                d.reviewComments.isNotEmpty() && d.timeline.isNotEmpty()
        }
        val d = vm.state.value.detail!!
        assertEquals("feature/x", d.pullInfo?.head?.ref)
        assertEquals("main", d.pullInfo?.base?.ref)
        assertEquals(5, d.pullInfo?.additions)
        assertEquals(2, d.pullInfo?.deletions)
        assertEquals(3, d.pullInfo?.changedFiles)
        assertEquals("carol", d.pullReviews.single().user?.login)
        assertEquals("APPROVED", d.pullReviews.single().state)
        assertEquals("a.txt", d.reviewComments.single().path)
        assertEquals("merged", d.timeline.single().event)
        assertNull(d.pullContextError)
        assertTrue(requests.any { it.path == "/repos/demo/sample/pulls/7/reviews" && it.auth == "Bearer tok-alice" })
        assertTrue(requests.any { it.path == "/repos/demo/sample/pulls/7/comments" })
        assertTrue(requests.any { it.path == "/repos/demo/sample/issues/7/timeline" })
    }

    @Test
    fun pullContextPartialFailureKeepsOtherSectionsAndComments() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { json("""{"message":"denied"}""", 403) }
        handlers["/repos/demo/sample/issues/7/timeline"] = {
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("partial pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.pullInfo != null && d.pullContextError != null && !d.commentsLoading
        }
        val d = vm.state.value.detail!!
        assertEquals(5, d.pullInfo?.additions)
        assertTrue(d.pullReviews.isEmpty())
        assertTrue(d.timeline.isEmpty())
        assertEquals("dave", d.reviewComments.single().user?.login)
        assertEquals("Access denied. Check token permissions or wait for GitHub rate limits.", d.pullContextError)
    }

    @Test
    fun ordinaryIssueDoesNotRequestPullEndpoints() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("issue comments requested") {
            requests.any { it.path == "/repos/demo/sample/issues/8/comments" } &&
                vm.state.value.detail?.commentsLoading == false
        }
        val d = vm.state.value.detail!!
        assertNull(d.pullInfo)
        assertTrue(d.pullReviews.isEmpty())
        assertTrue(d.reviewComments.isEmpty())
        assertTrue(d.timeline.isEmpty())
        assertFalse(d.pullContextLoading)
        assertNull(d.pullContextError)
        assertTrue(requests.none { it.path.startsWith("/repos/demo/sample/pulls/") })
    }

    @Test
    fun backAndAccountSwitchClearPullContextData() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(twoAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.pullInfo != null && d.reviewComments.isNotEmpty() && d.timeline.isNotEmpty() && !d.pullContextLoading
        }
        assertTrue(vm.back())
        val cleared = vm.state.value.detail!!
        assertNull(cleared.selectedWork)
        assertNull(cleared.pullInfo)
        assertTrue(cleared.pullReviews.isEmpty())
        assertTrue(cleared.reviewComments.isEmpty())
        assertTrue(cleared.timeline.isEmpty())
        assertFalse(cleared.pullContextLoading)
        assertNull(cleared.pullContextError)

        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context reloaded") {
            val d = vm.state.value.detail
            d?.pullInfo != null && d.reviewComments.isNotEmpty() && d.timeline.isNotEmpty() && !d.pullContextLoading
        }
        vm.switchAccount(2)
        awaitUntil("bob signed in") { vm.state.value.account?.login == "bob" && !vm.state.value.loading }
        assertNull(vm.state.value.detail)
        assertTrue(vm.state.value.detailStack.isEmpty())
    }

    @Test
    fun loadReviewCommentsAppendDeduplicatesPages() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls/7/comments"] = { request ->
            when (request.requestUrl?.queryParameter("page")) {
                "1" -> json("""[{"id":1,"body":"one"},{"id":2,"body":"two"}]""")
                    .addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
                else -> json("""[{"id":2,"body":"two"},{"id":3,"body":"three"}]""")
            }
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("review comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.reviewComments.map { it.id } == listOf(1L, 2L) && d.reviewCommentsNext
        }
        vm.loadReviewComments(append = true)
        awaitUntil("review comments appended") {
            val d = vm.state.value.detail
            d?.reviewComments?.map { it.id } == listOf(1L, 2L, 3L) &&
                !d.reviewCommentsLoading && d.reviewCommentsPage == 2 && !d.reviewCommentsNext
        }
        assertEquals(2, requests.count { it.path == "/repos/demo/sample/pulls/7/comments" })
    }

    @Test
    fun loadReviewsAppendDeduplicatesPages() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            when (request.requestUrl?.queryParameter("page")) {
                "1" -> json("""[{"id":1,"state":"COMMENTED"},{"id":2,"state":"APPROVED"}]""")
                    .addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
                else -> json("""[{"id":2,"state":"APPROVED"},{"id":3,"state":"CHANGES_REQUESTED"}]""")
            }
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("reviews loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.pullReviews.map { it.id } == listOf(1L, 2L) && d.reviewsNext
        }
        vm.loadReviews(append = true)
        awaitUntil("reviews appended") {
            val d = vm.state.value.detail
            d?.pullReviews?.map { it.id } == listOf(1L, 2L, 3L) &&
                !d.reviewsLoading && d.reviewsPage == 2 && !d.reviewsNext
        }
        assertEquals(2, requests.count { it.path == "/repos/demo/sample/pulls/7/reviews" })
    }

    @Test
    fun overlappingPaginationRequestsKeepIndependentLoadingChannels() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val reviewsStarted = CountDownLatch(1)
        val releaseReviews = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            when (request.requestUrl?.queryParameter("page")) {
                "1" -> json("""[{"id":1,"state":"COMMENTED"}]""")
                    .addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
                else -> {
                    reviewsStarted.countDown()
                    try {
                        assertTrue("reviews request not released", releaseReviews.await(5, TimeUnit.SECONDS))
                    } finally {
                        releaseReviews.countDown()
                    }
                    json("""[{"id":2,"state":"APPROVED"}]""")
                }
            }
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = { request ->
            when (request.requestUrl?.queryParameter("page")) {
                "1" -> json("""[{"id":1,"body":"one"}]""")
                    .addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
                else -> json("""[{"id":2,"body":"two"}]""")
            }
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("context loaded with next pages") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.reviewsNext && d.reviewCommentsNext
        }
        vm.loadReviews(append = true)
        awaitUntil("reviews page request started") { reviewsStarted.count == 0L }
        assertTrue(vm.state.value.detail?.reviewsLoading == true)
        vm.loadReviewComments(append = true)
        awaitUntil("review comments appended while reviews pending") {
            val d = vm.state.value.detail
            d?.reviewComments?.map { it.id } == listOf(1L, 2L) &&
                !d.reviewCommentsLoading && d.reviewCommentsPage == 2 && !d.reviewCommentsNext
        }
        assertTrue(vm.state.value.detail?.reviewsLoading == true)
        releaseReviews.countDown()
        awaitUntil("reviews appended") {
            val d = vm.state.value.detail
            d?.pullReviews?.map { it.id } == listOf(1L, 2L) &&
                !d.reviewsLoading && d.reviewsPage == 2 && !d.reviewsNext
        }
        assertFalse(vm.state.value.detail!!.reviewsLoading)
        vm.loadReviews(append = false)
        awaitUntil("reviews reloaded") {
            val d = vm.state.value.detail
            d?.pullReviews?.map { it.id } == listOf(1L) &&
                !d.reviewsLoading && d.reviewsPage == 1 && d.reviewsNext
        }
    }

    @Test
    fun backRestoresPullContextErrorAndReloadsAfterPartialFailure() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { json("""{"message":"denied"}""", 403) }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":101,"number":8,"title":"Another issue","state":"open","html_url":"https://github.com/demo/sample/issues/8"}""")
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("partial failure recorded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.pullInfo != null && d.pullContextError != null
        }
        assertEquals(1, requests.count { it.path == "/repos/demo/sample/pulls/7/reviews" })
        handlers["/repos/demo/sample/pulls/7/reviews"] = {
            json("""[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]""")
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/issues/8"))
        awaitUntil("issue 8 opened") {
            vm.state.value.detail?.selectedWork?.number == 8 && vm.state.value.detailStack.size == 1
        }
        assertTrue(vm.back())
        awaitUntil("pull context reloaded after back") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.pullContextError == null && d.pullReviews.isNotEmpty()
        }
        assertTrue(requests.count { it.path == "/repos/demo/sample/pulls/7/reviews" } >= 2)
        assertEquals("carol", vm.state.value.detail?.pullReviews?.singleOrNull()?.user?.login)
    }

    @Test
    fun setWorkStateReloadsPullContextForSelectedPull() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var closed = false
        handlers["/repos/demo/sample/pulls/7"] = { request ->
            if (request.method == "PATCH") {
                closed = true
                json("""{"id":100,"number":7,"title":"Fix bug","state":"closed","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}""")
            } else {
                val state = if (closed) "closed" else "open"
                json("""{"number":7,"state":"$state","merged":false,"draft":false,"head":{"ref":"feature/x"},"base":{"ref":"main"},"additions":5,"deletions":2,"changed_files":3}""")
            }
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("open context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.pullInfo?.state == "open"
        }
        vm.setWorkState(7, pull = true, state = "closed")
        awaitUntil("context reloaded after write") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && d.selectedWork?.state == "closed" &&
                !d.writeBusy && !d.pullContextLoading && d.pullInfo?.state == "closed"
        }
        val d = vm.state.value.detail!!
        assertEquals("closed", d.selectedWork?.state)
        assertEquals("Closed", pullRequestStatusLabel(d.pullInfo!!))
    }

    @Test
    fun refreshSelectedReloadsPullRequestWorkCommentsAndContext() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.commentsLoading && !d.pullContextLoading &&
                d.pullInfo != null && d.pullReviews.isNotEmpty() &&
                d.reviewComments.isNotEmpty() && d.timeline.isNotEmpty()
        }
        val before = requests.size
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        val required = listOf(
            "/repos/demo/sample/issues/7",
            "/repos/demo/sample/issues/7/comments",
            "/repos/demo/sample/pulls/7",
            "/repos/demo/sample/pulls/7/reviews",
            "/repos/demo/sample/pulls/7/comments",
            "/repos/demo/sample/issues/7/timeline",
        )
        awaitUntil("selected pull refreshed") {
            val d = vm.state.value.detail
            val fresh = requests.drop(before)
            d?.selectionRefreshing == false && !d.commentsLoading && !d.pullContextLoading &&
                required.all { path -> fresh.any { it.path == path && it.method == "GET" } }
        }
        val fresh = requests.drop(before)
        required.forEach { path ->
            assertEquals("expected one refresh request for $path", 1, fresh.count { it.path == path })
            assertTrue("missing auth for $path", fresh.any { it.path == path && it.auth == "Bearer tok-alice" })
        }
        val d = vm.state.value.detail!!
        assertNull(d.writeError)
        assertEquals("feature/x", d.pullInfo?.head?.ref)
        assertEquals("carol", d.pullReviews.single().user?.login)
        assertEquals("dave", d.reviewComments.single().user?.login)
    }

    @Test
    fun refreshSelectedOrdinaryIssueSkipsPullEndpoints() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("issue comments requested") {
            requests.any { it.path == "/repos/demo/sample/issues/8/comments" } &&
                vm.state.value.detail?.commentsLoading == false
        }
        val before = requests.size
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("selected issue refreshed") {
            val d = vm.state.value.detail
            val fresh = requests.drop(before)
            d?.selectionRefreshing == false && !d.commentsLoading &&
                fresh.any { it.path == "/repos/demo/sample/issues/8" } &&
                fresh.any { it.path == "/repos/demo/sample/issues/8/comments" }
        }
        val fresh = requests.drop(before)
        assertEquals(1, fresh.count { it.path == "/repos/demo/sample/issues/8" && it.method == "GET" })
        assertEquals(1, fresh.count { it.path == "/repos/demo/sample/issues/8/comments" && it.method == "GET" })
        assertTrue(fresh.filter { it.path.startsWith("/repos/demo/sample/issues/8") }
            .all { it.auth == "Bearer tok-alice" })
        assertTrue(requests.none { it.path.startsWith("/repos/demo/sample/pulls/8") })
        assertNull(vm.state.value.detail?.writeError)
    }

    @Test
    fun refreshSelectedReloadsSelectedRelease() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/releases"] = {
            json("""[{"id":5,"tag_name":"v1.0.0","name":"First","body":"old body","prerelease":false,"html_url":"https://github.com/demo/sample/releases/tag/v1.0.0","published_at":"2027-01-01T00:00:00Z"}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Releases)
        awaitUntil("release list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Releases && d.releases.any { it.id == 5L } && !d.loading
        }
        vm.showRelease(vm.state.value.detail!!.releases.single())
        handlers["/repos/demo/sample/releases/5"] = {
            json("""{"id":5,"tag_name":"v1.0.0","name":"First","body":"new body","prerelease":false,"html_url":"https://github.com/demo/sample/releases/tag/v1.0.0","published_at":"2027-01-01T00:00:00Z"}""")
        }
        val before = requests.size
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("selected release refreshed") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false && d?.selectedRelease?.body == "new body"
        }
        val d = vm.state.value.detail!!
        assertEquals("new body", d.selectedRelease?.body)
        assertEquals("new body", d.releases.single { it.id == 5L }.body)
        assertNull(d.writeError)
        assertTrue(requests.drop(before).any {
            it.path == "/repos/demo/sample/releases/5" && it.method == "GET" && it.auth == "Bearer tok-alice"
        })
    }

    @Test
    fun refreshSelectedFailureShowsErrorAndKeepsContent() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/issues/7/comments"] = {
            json("""[{"id":9,"body":"old comment","user":{"login":"eve"}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.commentsLoading && !d.pullContextLoading &&
                d.comments.map { it.id } == listOf(9L) && d.pullInfo != null
        }
        handlers["/repos/demo/sample/issues/7"] = { json("""{"message":"boom"}""", 500) }
        handlers["/repos/demo/sample/issues/7/comments"] = { json("""{"message":"boom"}""", 500) }
        val before = requests.size
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("selected refresh failed") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false && d?.writeError != null && !d.commentsLoading && !d.pullContextLoading
        }
        val d = vm.state.value.detail!!
        assertTrue(d.writeError != null)
        assertEquals(7, d.selectedWork?.number)
        assertEquals("Fix bug", d.selectedWork?.title)
        assertEquals(listOf(9L), d.comments.map { it.id })
        assertEquals("old comment", d.comments.single().body)
        val fresh = requests.drop(before)
        assertTrue(fresh.any { it.path == "/repos/demo/sample/issues/7" })
        assertTrue(fresh.any { it.path == "/repos/demo/sample/issues/7/comments" })
    }

    @Test
    fun refreshSelectedPreservesPullContextOnPartialFailure() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.commentsLoading && !d.pullContextLoading &&
                d.pullInfo != null && d.pullReviews.isNotEmpty() &&
                d.reviewComments.isNotEmpty() && d.timeline.isNotEmpty()
        }
        val before = vm.state.value.detail!!
        handlers["/repos/demo/sample/pulls/7"] = { json("""{"message":"boom"}""", 500) }
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("partial refresh failure recorded") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false && !d.commentsLoading && !d.pullContextLoading &&
                d?.writeError != null && d?.pullContextError != null
        }
        val d = vm.state.value.detail!!
        assertTrue(d.writeError != null)
        assertTrue(d.pullContextError != null)
        assertFalse(d.selectionRefreshing)
        assertEquals("feature/x", d.pullInfo?.head?.ref)
        assertEquals(before.pullInfo, d.pullInfo)
        assertEquals(before.pullReviews.map { it.id }, d.pullReviews.map { it.id })
        assertEquals(before.reviewComments.map { it.id }, d.reviewComments.map { it.id })
        assertEquals(before.timeline.map { it.event }, d.timeline.map { it.event })
        assertTrue(d.pullReviews.isNotEmpty())
        assertTrue(d.reviewComments.isNotEmpty())
        assertTrue(d.timeline.isNotEmpty())
    }

    @Test
    fun refreshSelectedDoesNotOverwriteCompletedWrite() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.commentsLoading && !d.pullContextLoading &&
                d.selectedWork?.state == "open"
        }
        val getStarted = CountDownLatch(1)
        val releaseGet = CountDownLatch(1)
        handlers["/repos/demo/sample/issues/7"] = { request ->
            if (request.method == "PATCH") {
                json("""{"id":100,"number":7,"title":"Fix bug","state":"closed","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}""")
            } else {
                getStarted.countDown()
                try {
                    assertTrue("issues GET not released", releaseGet.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseGet.countDown()
                }
                json("""{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}""")
            }
        }
        handlers["/repos/demo/sample/pulls/7"] = { request ->
            if (request.method == "PATCH") {
                json("""{"id":100,"number":7,"title":"Fix bug","state":"closed","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}""")
            } else {
                val state = if (vm.state.value.detail?.selectedWork?.state == "closed") "closed" else "open"
                json("""{"number":7,"state":"$state","merged":false,"draft":false,"head":{"ref":"feature/x"},"base":{"ref":"main"},"additions":5,"deletions":2,"changed_files":3}""")
            }
        }
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("refresh work GET started") { getStarted.count == 0L }
        vm.setWorkState(7, true, "closed")
        awaitUntil("write completed") {
            val d = vm.state.value.detail
            d?.selectedWork?.state == "closed" && !d.writeBusy
        }
        releaseGet.countDown()
        awaitUntil("refresh finished") { vm.state.value.detail?.selectionRefreshing == false }
        val d = vm.state.value.detail!!
        assertEquals("closed", d.selectedWork?.state)
        assertEquals("closed", d.work.single { it.number == 7 }.state)
        assertNull(d.writeError)
    }

    @Test
    fun refreshSelectedDoesNotDuplicateConcurrentlyPostedComment() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val issueJson = """{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}"""
        handlers["/repos/demo/sample/issues"] = { json("[$issueJson]") }
        handlers["/repos/demo/sample/issues/8"] = { json(issueJson) }
        val postStarted = CountDownLatch(1)
        val releasePost = CountDownLatch(1)
        handlers["/repos/demo/sample/issues/8/comments"] = { request ->
            if (request.method == "POST") {
                postStarted.countDown()
                try {
                    assertTrue("comment POST not released", releasePost.await(5, TimeUnit.SECONDS))
                } finally {
                    releasePost.countDown()
                }
                json("""{"id":999,"body":"posted","user":{"login":"alice"}}""")
            } else if (postStarted.count == 0L) {
                json("""[{"id":7,"body":"existing","user":{"login":"eve"}},{"id":999,"body":"from refresh","user":{"login":"alice"}}]""")
            } else {
                json("""[{"id":7,"body":"existing","user":{"login":"eve"}}]""")
            }
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("initial comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 8 && !d.commentsLoading && d.comments.map { it.id } == listOf(7L)
        }
        vm.postComment(8, "posted")
        awaitUntil("comment POST started") { postStarted.count == 0L }
        vm.refreshSelected()
        awaitUntil("refresh loaded concurrently posted comment") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false && !d.commentsLoading && d.comments.any { it.id == 999L }
        }
        releasePost.countDown()
        awaitUntil("comment write finished") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d?.writeNotice == "Comment posted"
        }
        val comments = vm.state.value.detail!!.comments
        assertEquals(1, comments.count { it.id == 999L })
        assertEquals(comments.size, comments.map { it.id }.distinct().size)
        assertEquals("posted", comments.single { it.id == 999L }.body)
        assertTrue(comments.any { it.id == 7L && it.body == "existing" })
    }

    @Test
    fun toggleReactionAddsHeartOnIssueBodyAndAppliesServerSummary() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var reacted = false
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            val reactions = if (reacted) """{"total_count":1,"heart":1}""" else """{"total_count":0}"""
            json("""{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8","reactions":$reactions}""")
        }
        handlers["/repos/demo/sample/issues/8/reactions"] = { request ->
            if (request.method == "POST") {
                reacted = true
                json("""{"id":700,"content":"heart","user":{"login":"alice"}}""")
            } else {
                json("[]")
            }
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 8 && !d.commentsLoading
        }
        vm.toggleReaction(8, null, "heart")
        awaitUntil("reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.workReactionsMine.contains("heart") &&
                d.selectedWork?.reactions?.heart == 1 && d.writeNotice == "Reaction updated"
        }
        val d = vm.state.value.detail!!
        assertNull(d.writeError)
        assertTrue(requests.any { it.path == "/repos/demo/sample/issues/8/reactions" && it.method == "GET" })
        assertTrue(requests.any { it.path == "/repos/demo/sample/issues/8/reactions" && it.method == "POST" })
        assertTrue(requests.any { it.path == "/repos/demo/sample/issues/8" && it.method == "GET" })
    }

    @Test
    fun toggleReactionRemovesExistingOwnReaction() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var deleted = false
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8","reactions":{"total_count":1,"heart":1}}""")
        }
        handlers["/repos/demo/sample/issues/8/reactions"] = { request ->
            if (request.method == "DELETE") {
                deleted = true
                MockResponse().setResponseCode(204)
            } else {
                json("""[{"id":700,"content":"+1","user":{"login":"alice"}}]""")
            }
        }
        handlers["/repos/demo/sample/issues/8/reactions/700"] = {
            deleted = true
            MockResponse().setResponseCode(204)
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 8 && !d.commentsLoading
        }
        vm.toggleReaction(8, null, "+1")
        awaitUntil("reaction removed") {
            val d = vm.state.value.detail
            d?.writeBusy == false && !d.workReactionsMine.contains("+1") &&
                d.selectedWork?.reactions?.heart == 1
        }
        assertTrue(deleted)
        assertTrue(requests.none {
            it.path == "/repos/demo/sample/issues/8/reactions" && it.method == "POST"
        })
        assertNull(vm.state.value.detail?.writeError)
    }

    @Test
    fun toggleReactionOnCommentAppliesRefetchedComment() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}""")
        }
        handlers["/repos/demo/sample/issues/8/comments"] = {
            json("""[{"id":99,"body":"hi","user":{"login":"eve"}}]""")
        }
        handlers["/repos/demo/sample/issues/comments/99/reactions"] = { request ->
            if (request.method == "POST") json("""{"id":701,"content":"rocket","user":{"login":"alice"}}""")
            else json("[]")
        }
        handlers["/repos/demo/sample/issues/comments/99"] = {
            json("""{"id":99,"body":"hi","user":{"login":"eve"},"reactions":{"total_count":1,"rocket":1}}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 8 && !d.commentsLoading && d.comments.map { it.id } == listOf(99L)
        }
        vm.toggleReaction(8, 99L, "rocket")
        awaitUntil("comment reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.commentReactionsMine[99L]?.contains("rocket") == true &&
                d.comments.single().reactions?.rocket == 1
        }
        assertNull(vm.state.value.detail?.writeError)
        assertTrue(requests.any {
            it.path == "/repos/demo/sample/issues/comments/99/reactions" && it.method == "POST"
        })
        assertTrue(requests.any { it.path == "/repos/demo/sample/issues/comments/99" && it.method == "GET" })
    }

    @Test
    fun signedOutToggleReactionMakesNoRequest() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm()
        awaitInitialIdle(vm)
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 8 && !d.commentsLoading
        }
        val before = requests.size
        vm.toggleReaction(8, null, "heart")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        val d = vm.state.value.detail!!
        assertTrue(d.workReactionsMine.isEmpty())
        assertTrue(d.commentReactionsMine.isEmpty())
        assertNull(d.selectedWork?.reactions)
        assertFalse(d.writeBusy)
    }

    @Test
    fun invalidReactionContentIsIgnoredWithoutRequest() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 8 && !d.commentsLoading
        }
        val before = requests.size
        vm.toggleReaction(8, null, "sparkles")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        assertTrue(vm.state.value.detail!!.workReactionsMine.isEmpty())
        assertFalse(vm.state.value.detail!!.writeBusy)
    }

    @Test
    fun toggleReactionRejectsTruncatedReactionEnumeration() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/issues"] = {
            json("""[{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":200,"number":8,"title":"Bug","state":"open","html_url":"https://github.com/demo/sample/issues/8"}""")
        }
        handlers["/repos/demo/sample/issues/8/reactions"] = { request ->
            if (request.method == "POST") json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            else json("""[{"id":1,"content":"+1","user":{"login":"bob"}}]""")
                .addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        awaitUntil("issue list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Issues && d.work.any { it.number == 8 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("comments loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 8 && !d.commentsLoading
        }
        vm.toggleReaction(8, null, "heart")
        awaitUntil("truncated enumeration reported") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeError != null
        }
        val d = vm.state.value.detail!!
        assertTrue(d.writeError!!.contains("Too many reactions"))
        assertTrue(d.workReactionsMine.isEmpty())
        assertTrue(requests.none { it.path == "/repos/demo/sample/issues/8/reactions" && it.method == "POST" })
        assertEquals(10, requests.count {
            it.path == "/repos/demo/sample/issues/8/reactions" && it.method == "GET"
        })
    }

    @Test
    fun pullRequestDetailLoadsReactionsSummaryFromIssueEndpoint() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/issues/7"] = {
            json("""{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{},"reactions":{"total_count":2,"rocket":2}}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context and reactions loaded") {
            val d = vm.state.value.detail
            d?.pullInfo != null && !d.pullContextLoading && d.selectedWork?.reactions?.rocket == 2
        }
        val d = vm.state.value.detail!!
        assertEquals(2, d.work.single().reactions?.rocket)
        assertTrue(requests.any { it.path == "/repos/demo/sample/issues/7" && it.method == "GET" })
    }

    @Test
    fun toggleReviewCommentReactionAddsHeartAndAppliesRefetchedSummary() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var reacted = false
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = { request ->
            if (request.method == "POST") {
                reacted = true
                json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            } else {
                json("[]")
            }
        }
        handlers["/repos/demo/sample/pulls/comments/2"] = {
            val reactions = if (reacted) """{"total_count":1,"heart":1}""" else """{"total_count":0}"""
            json("""{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","reactions":$reactions}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("review comment reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.reviewCommentReactionsMine[2L]?.contains("heart") == true &&
                d.reviewComments.single { it.id == 2L }.reactions?.heart == 1 &&
                d.writeNotice == "Reaction updated"
        }
        val d = vm.state.value.detail!!
        assertNull(d.writeError)
        assertTrue(requests.any { it.path == "/repos/demo/sample/pulls/comments/2/reactions" && it.method == "POST" })
        assertTrue(requests.any { it.path == "/repos/demo/sample/pulls/comments/2" && it.method == "GET" })
    }

    @Test
    fun toggleReviewCommentReactionRemovesExistingOwnReaction() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = {
            json("""[{"id":700,"content":"+1","user":{"login":"alice"}}]""")
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions/700"] = {
            MockResponse().setResponseCode(204)
        }
        handlers["/repos/demo/sample/pulls/comments/2"] = {
            json("""{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","reactions":{"total_count":0}}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.toggleReviewCommentReaction(2L, "+1")
        awaitUntil("review comment reaction removed") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.reviewCommentReactionsMine[2L]?.contains("+1") == false &&
                d.writeNotice == "Reaction updated"
        }
        val d = vm.state.value.detail!!
        assertNull(d.writeError)
        assertTrue(requests.any {
            it.path == "/repos/demo/sample/pulls/comments/2/reactions/700" && it.method == "DELETE"
        })
        assertTrue(requests.none {
            it.path == "/repos/demo/sample/pulls/comments/2/reactions" && it.method == "POST"
        })
    }

    @Test
    fun signedOutToggleReviewCommentReactionMakesNoRequest() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm()
        awaitInitialIdle(vm)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        val before = requests.size
        vm.toggleReviewCommentReaction(2L, "heart")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        val d = vm.state.value.detail!!
        assertTrue(d.reviewCommentReactionsMine.isEmpty())
        assertFalse(d.writeBusy)
    }

    @Test
    fun invalidReviewCommentReactionContentIsIgnoredWithoutRequest() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        val before = requests.size
        vm.toggleReviewCommentReaction(2L, "sparkles")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        assertTrue(vm.state.value.detail!!.reviewCommentReactionsMine.isEmpty())
        assertFalse(vm.state.value.detail!!.writeBusy)
    }

    @Test
    fun toggleReviewCommentReactionRejectsTruncatedReactionEnumeration() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = { request ->
            if (request.method == "POST") {
                json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            } else {
                json("""[{"id":1,"content":"+1","user":{"login":"bob"}}]""")
                    .addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
            }
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("truncated enumeration reported") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeError != null
        }
        val d = vm.state.value.detail!!
        assertTrue(d.writeError!!.contains("Too many reactions"))
        assertTrue(d.reviewCommentReactionsMine.isEmpty())
        assertTrue(requests.none {
            it.path == "/repos/demo/sample/pulls/comments/2/reactions" && it.method == "POST"
        })
        assertEquals(10, requests.count {
            it.path == "/repos/demo/sample/pulls/comments/2/reactions" && it.method == "GET"
        })
    }

    @Test
    fun reviewCommentReactionStateResetsOnSelectionChange() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = { request ->
            if (request.method == "POST") json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            else json("[]")
        }
        handlers["/repos/demo/sample/pulls/comments/2"] = {
            json("""{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","reactions":{"total_count":1,"heart":1}}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("first review comment reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.reviewCommentReactionsMine[2L]?.contains("heart") == true
        }
        vm.showWork(vm.state.value.detail!!.selectedWork!!)
        assertTrue(vm.state.value.detail!!.reviewCommentReactionsMine.isEmpty())
        awaitUntil("pull context reloaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("second review comment reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.reviewCommentReactionsMine[2L]?.contains("heart") == true
        }
        vm.selectDetailTab(DetailTab.Issues)
        assertTrue(vm.state.value.detail!!.reviewCommentReactionsMine.isEmpty())
    }

    @Test
    fun refreshSelectedDoesNotOverwriteReviewCommentReaction() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var reacted = false
        val commentCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            if (commentCalls.incrementAndGet() > 1) {
                refreshStarted.countDown()
                try {
                    assertTrue("refresh review comments not released", releaseRefresh.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseRefresh.countDown()
                }
            }
            json("""[{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = { request ->
            if (request.method == "POST") {
                reacted = true
                json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            } else {
                json("[]")
            }
        }
        handlers["/repos/demo/sample/pulls/comments/2"] = {
            val reactions = if (reacted) """{"total_count":1,"heart":1}""" else """{"total_count":0}"""
            json("""{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","reactions":$reactions}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("refresh review comments started") { refreshStarted.count == 0L }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("review comment reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.reviewCommentReactionsMine[2L]?.contains("heart") == true &&
                d.reviewComments.single { it.id == 2L }.reactions?.heart == 1
        }
        releaseRefresh.countDown()
        awaitUntil("refresh finished") { vm.state.value.detail?.selectionRefreshing == false }
        val d = vm.state.value.detail!!
        assertEquals(1, d.reviewComments.single { it.id == 2L }.reactions?.heart)
        assertTrue(d.reviewCommentReactionsMine[2L]?.contains("heart") == true)
        assertNull(d.writeError)
    }

    @Test
    fun refreshSelectedReconcilesFreshReviewCommentsWithReactionOverride() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var reacted = false
        val commentCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            if (commentCalls.incrementAndGet() == 1) {
                json("""[
                    {"id":1,"user":{"login":"eve"},"body":"Old comment","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T10:00:00Z","reactions":{"total_count":0}},
                    {"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z","reactions":{"total_count":0}}
                ]""")
            } else {
                refreshStarted.countDown()
                try {
                    assertTrue("refresh review comments not released", releaseRefresh.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseRefresh.countDown()
                }
                json("""[
                    {"id":1,"user":{"login":"eve"},"body":"Fresh comment","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T10:00:00Z","reactions":{"total_count":2,"rocket":2}},
                    {"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z","reactions":{"total_count":0}}
                ]""").addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
            }
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = { request ->
            if (request.method == "POST") {
                reacted = true
                json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            } else {
                json("[]")
            }
        }
        handlers["/repos/demo/sample/pulls/comments/2"] = {
            val reactions = if (reacted) """{"total_count":1,"heart":1}""" else """{"total_count":0}"""
            json("""{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","reactions":$reactions}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.reviewComments.map { it.id } == listOf(1L, 2L) && !d.reviewCommentsNext
        }
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("refresh review comments started") { refreshStarted.count == 0L }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("review comment reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.reviewCommentReactionsMine[2L]?.contains("heart") == true &&
                d.reviewComments.single { it.id == 2L }.reactions?.heart == 1
        }
        releaseRefresh.countDown()
        awaitUntil("refresh finished") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false && !d.pullContextLoading
        }
        val d = vm.state.value.detail!!
        assertEquals("Fresh comment", d.reviewComments.single { it.id == 1L }.body)
        assertEquals(2, d.reviewComments.single { it.id == 1L }.reactions?.rocket)
        assertEquals(1, d.reviewComments.single { it.id == 2L }.reactions?.heart)
        assertTrue(d.reviewCommentReactionsMine[2L]?.contains("heart") == true)
        assertTrue(d.reviewCommentsNext)
        assertEquals(1, d.reviewCommentsPage)
        assertNull(d.writeError)
    }

    @Test
    fun refreshStartingDuringReactionConfirmationKeepsConfirmedSummary() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var reacted = false
        val commentCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val confirmStarted = CountDownLatch(1)
        val releaseConfirm = CountDownLatch(1)
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            if (commentCalls.incrementAndGet() > 1) {
                refreshStarted.countDown()
                try {
                    assertTrue("refresh review comments not released", releaseRefresh.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseRefresh.countDown()
                }
            }
            json("""[{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z","reactions":{"total_count":0}}]""")
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = { request ->
            if (request.method == "POST") {
                reacted = true
                json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            } else {
                json("[]")
            }
        }
        handlers["/repos/demo/sample/pulls/comments/2"] = {
            confirmStarted.countDown()
            try {
                assertTrue("reaction confirmation not released", releaseConfirm.await(5, TimeUnit.SECONDS))
            } finally {
                releaseConfirm.countDown()
            }
            val reactions = if (reacted) """{"total_count":1,"heart":1}""" else """{"total_count":0}"""
            json("""{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","reactions":$reactions}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("reaction confirmation started") { confirmStarted.count == 0L }
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("refresh review comments started") { refreshStarted.count == 0L }
        releaseConfirm.countDown()
        awaitUntil("review comment reaction applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.reviewCommentReactionsMine[2L]?.contains("heart") == true &&
                d.reviewComments.single { it.id == 2L }.reactions?.heart == 1
        }
        releaseRefresh.countDown()
        awaitUntil("refresh finished") { vm.state.value.detail?.selectionRefreshing == false }
        val d = vm.state.value.detail!!
        assertEquals(1, d.reviewComments.single { it.id == 2L }.reactions?.heart)
        assertTrue(d.reviewCommentReactionsMine[2L]?.contains("heart") == true)
        assertEquals(1, d.reviewCommentReactionOverrides[2L]?.second?.heart)
        assertNull(d.writeError)
    }

    @Test
    fun backAndReopenCancelsStaleReviewCommentReactionConfirmation() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val confirmStarted = CountDownLatch(1)
        val releaseConfirm = CountDownLatch(1)
        val confirmAnswered = CountDownLatch(1)
        val commentCalls = java.util.concurrent.atomic.AtomicInteger(0)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            if (commentCalls.incrementAndGet() == 1) {
                json("""[{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z","reactions":{"total_count":0}}]""")
            } else {
                json("""[{"id":2,"user":{"login":"dave"},"body":"Fresh","path":"a.txt","diff_hunk":"@@ -1 +1 @@\n-old\n+new","created_at":"2027-01-01T11:00:00Z","reactions":{"total_count":2,"rocket":2}}]""")
            }
        }
        handlers["/repos/demo/sample/pulls/comments/2/reactions"] = { request ->
            if (request.method == "POST") json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            else json("[]")
        }
        handlers["/repos/demo/sample/pulls/comments/2"] = {
            confirmStarted.countDown()
            try {
                assertTrue("reaction confirmation not released", releaseConfirm.await(5, TimeUnit.SECONDS))
            } finally {
                releaseConfirm.countDown()
            }
            val response = json("""{"id":2,"user":{"login":"dave"},"body":"Stale","path":"a.txt","reactions":{"total_count":1,"heart":1}}""")
            confirmAnswered.countDown()
            response
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        val work = vm.state.value.detail!!.work.single()
        vm.showWork(work)
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.toggleReviewCommentReaction(2L, "heart")
        awaitUntil("reaction confirmation started") { confirmStarted.count == 0L }
        assertTrue(requests.any { it.path == "/repos/demo/sample/pulls/comments/2/reactions" && it.method == "POST" })
        assertTrue(vm.back())
        vm.showWork(work)
        awaitUntil("pull context reloaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && !d.commentsLoading &&
                d.reviewComments.singleOrNull { it.id == 2L }?.body == "Fresh"
        }
        releaseConfirm.countDown()
        assertTrue("reaction confirmation not answered", confirmAnswered.await(5, TimeUnit.SECONDS))
        awaitUntil("cancelled reaction write job finished") { vm.writeJobFinished() }
        val d = vm.state.value.detail!!
        assertEquals("Fresh", d.reviewComments.single { it.id == 2L }.body)
        assertEquals(2, d.reviewComments.single { it.id == 2L }.reactions?.rocket)
        assertEquals(0, d.reviewComments.single { it.id == 2L }.reactions?.heart)
        assertTrue(d.reviewCommentReactionsMine.isEmpty())
        assertTrue(d.reviewCommentReactionOverrides.isEmpty())
        assertFalse(d.writeBusy)
        assertNull(d.writeError)
        assertTrue(d.writeNotice != "Reaction updated")
    }

    @Test
    fun replyToReviewCommentAppendsServerReplyAndShowsNotice() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments/2/replies"] = {
            json("""{"id":900,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":2,"created_at":"2027-01-02T10:00:00Z"}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.replyToReviewComment(7, 2L, "Thanks")
        awaitUntil("reply applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d?.writeNotice == "Reply posted" &&
                d.reviewComments.any { it.id == 900L }
        }
        val d = vm.state.value.detail!!
        assertNull(d.writeError)
        assertEquals(2L, d.replyPostedCommentId)
        assertTrue(d.replyPostedSeq > 0L)
        assertEquals(listOf(2L, 900L), d.reviewComments.map { it.id })
        assertEquals(2, d.reviewComments.map { it.id }.distinct().size)
        val reply = d.reviewComments.single { it.id == 900L }
        assertEquals(2L, reply.inReplyToId)
        assertEquals("Thanks", reply.body)
        val replyRequests = requests.filter { it.path == "/repos/demo/sample/pulls/7/comments/2/replies" }
        assertEquals(1, replyRequests.size)
        assertEquals("POST", replyRequests.single().method)
        assertEquals("Bearer tok-alice", replyRequests.single().auth)
    }

    @Test
    fun replyToReviewCommentIgnoresBlankBodyAndInvalidTargets() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        val before = requests.size
        vm.replyToReviewComment(7, 2L, "  \n ")
        vm.replyToReviewComment(0, 2L, "Thanks")
        vm.replyToReviewComment(7, 0L, "Thanks")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        val d = vm.state.value.detail!!
        assertFalse(d.writeBusy)
        assertNull(d.writeNotice)
        assertNull(d.writeError)
        assertTrue(d.reviewComments.none { it.id == 900L })
    }

    @Test
    fun signedOutReplyToReviewCommentMakesNoRequest() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm()
        awaitInitialIdle(vm)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        val before = requests.size
        vm.replyToReviewComment(7, 2L, "Thanks")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        val d = vm.state.value.detail!!
        assertFalse(d.writeBusy)
        assertNull(d.writeNotice)
        assertNull(d.writeError)
        assertTrue(d.reviewComments.none { it.id == 900L })
    }

    @Test
    fun replyToReviewCommentFailureKeepsCommentsAndResetsBusy() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments/2/replies"] = {
            json("""{"message":"boom"}""", 500)
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        val before = vm.state.value.detail!!.reviewComments
        vm.replyToReviewComment(7, 2L, "Thanks")
        awaitUntil("reply failure recorded") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeError != null
        }
        val d = vm.state.value.detail!!
        assertNotNull(d.writeError)
        assertNull(d.writeNotice)
        assertFalse(d.writeBusy)
        assertNull(d.replyPostedCommentId)
        assertEquals(0L, d.replyPostedSeq)
        assertEquals(before, d.reviewComments)
        assertEquals(1, requests.count {
            it.path == "/repos/demo/sample/pulls/7/comments/2/replies" && it.method == "POST"
        })
    }

    @Test
    fun lateReplyDoesNotPolluteNewSelection() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val replyStarted = CountDownLatch(1)
        val releaseReply = CountDownLatch(1)
        val replyAnswered = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}},{"id":101,"number":8,"title":"Other","state":"open","html_url":"https://github.com/demo/sample/pull/8","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":101,"number":8,"title":"Other","state":"open","html_url":"https://github.com/demo/sample/pull/8","pull_request":{}}""")
        }
        handlers["/repos/demo/sample/pulls/8"] = {
            json("""{"number":8,"state":"open","merged":false,"draft":false,"head":{"ref":"feature/y"},"base":{"ref":"main"},"additions":1,"deletions":0,"changed_files":1}""")
        }
        handlers["/repos/demo/sample/pulls/8/reviews"] = { json("[]") }
        handlers["/repos/demo/sample/pulls/8/comments"] = {
            json("""[{"id":3,"user":{"login":"erin"},"body":"Other comment","path":"b.txt","created_at":"2027-01-01T11:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/issues/8/timeline"] = { json("[]") }
        handlers["/repos/demo/sample/pulls/7/comments/2/replies"] = {
            replyStarted.countDown()
            try {
                assertTrue("reply response not released", releaseReply.await(5, TimeUnit.SECONDS))
            } finally {
                releaseReply.countDown()
            }
            val response = json("""{"id":900,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":2}""")
            replyAnswered.countDown()
            response
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.map { it.number } == listOf(7, 8) && !d.loading
        }
        val work7 = vm.state.value.detail!!.work.single { it.number == 7 }
        val work8 = vm.state.value.detail!!.work.single { it.number == 8 }
        vm.showWork(work7)
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.replyToReviewComment(7, 2L, "Thanks")
        awaitUntil("reply POST started") { replyStarted.count == 0L }
        try {
            assertTrue(requests.any {
                it.path == "/repos/demo/sample/pulls/7/comments/2/replies" && it.method == "POST"
            })
            assertTrue(vm.back())
            vm.showWork(work8)
            awaitUntil("second pull context loaded") {
                val d = vm.state.value.detail
                d?.selectedWork?.number == 8 && !d.pullContextLoading && !d.commentsLoading &&
                    d.reviewComments.map { it.id } == listOf(3L)
            }
            releaseReply.countDown()
            assertTrue("reply response not answered", replyAnswered.await(5, TimeUnit.SECONDS))
        } finally {
            releaseReply.countDown()
        }
        awaitUntil("cancelled reply write job finished") { vm.writeJobFinished() }
        val d = vm.state.value.detail!!
        assertEquals(8, d.selectedWork?.number)
        assertEquals(listOf(3L), d.reviewComments.map { it.id })
        assertFalse(d.writeBusy)
        assertNull(d.writeError)
        assertTrue(d.writeNotice != "Reply posted")
    }

    @Test
    fun replyToReplyCardTargetsRootCommentIdAndAppendsReply() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            json("""[
                {"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","created_at":"2027-01-01T11:00:00Z"},
                {"id":900,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":2,"created_at":"2027-01-02T10:00:00Z"}
            ]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments/2/replies"] = {
            json("""{"id":901,"user":{"login":"alice"},"body":"Nested","path":"a.txt","in_reply_to_id":2,"created_at":"2027-01-02T10:05:00Z"}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.reviewComments.map { it.id } == listOf(2L, 900L)
        }
        vm.replyToReviewComment(7, 900L, "Nested")
        awaitUntil("reply applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeNotice == "Reply posted" &&
                d.reviewComments.any { it.id == 901L }
        }
        val d = vm.state.value.detail!!
        assertNull(d.writeError)
        assertEquals(listOf(2L, 900L, 901L), d.reviewComments.map { it.id })
        val reply = d.reviewComments.single { it.id == 901L }
        assertEquals(2L, reply.inReplyToId)
        assertEquals("Nested", reply.body)
        assertEquals(1, requests.count {
            it.path == "/repos/demo/sample/pulls/7/comments/2/replies" && it.method == "POST"
        })
        assertTrue(requests.none { it.path == "/repos/demo/sample/pulls/7/comments/900/replies" })
    }

    @Test
    fun refreshDuringReplyPostKeepsConfirmedReply() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val commentCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            if (commentCalls.incrementAndGet() > 1) {
                refreshStarted.countDown()
                try {
                    assertTrue("refresh review comments not released", releaseRefresh.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseRefresh.countDown()
                }
            }
            json("""[{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","created_at":"2027-01-01T11:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments/2/replies"] = {
            json("""{"id":900,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":2,"created_at":"2027-01-02T10:00:00Z"}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("refresh review comments started") { refreshStarted.count == 0L }
        try {
            vm.replyToReviewComment(7, 2L, "Thanks")
            awaitUntil("reply applied") {
                val d = vm.state.value.detail
                d?.writeBusy == false && d.writeNotice == "Reply posted" &&
                    d.reviewComments.any { it.id == 900L }
            }
            releaseRefresh.countDown()
            awaitUntil("refresh finished") {
                val d = vm.state.value.detail
                d?.selectionRefreshing == false && !d.pullContextLoading
            }
        } finally {
            releaseRefresh.countDown()
        }
        val d = vm.state.value.detail!!
        val reply = d.reviewComments.singleOrNull { it.id == 900L }
        assertNotNull(reply)
        assertEquals(2L, reply!!.inReplyToId)
        assertEquals("Thanks", reply.body)
        assertEquals("Reply posted", d.writeNotice)
        assertNull(d.writeError)
    }

    @Test
    fun replyToReviewCommentDeduplicatesExistingReplyWithServerContent() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            json("""[
                {"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","created_at":"2027-01-01T11:00:00Z"},
                {"id":900,"user":{"login":"alice"},"body":"Old reply","path":"a.txt","in_reply_to_id":2,"created_at":"2027-01-02T10:00:00Z"}
            ]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments/2/replies"] = {
            json("""{"id":900,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":2,"created_at":"2027-01-02T10:05:00Z"}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading &&
                d.reviewComments.map { it.id } == listOf(2L, 900L)
        }
        vm.replyToReviewComment(7, 2L, "Thanks")
        awaitUntil("reply applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeNotice == "Reply posted" &&
                d.reviewComments.singleOrNull { it.id == 900L }?.body == "Thanks"
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf(2L, 900L), d.reviewComments.map { it.id })
        assertEquals(1, d.reviewComments.count { it.id == 900L })
        val reply = d.reviewComments.single { it.id == 900L }
        assertEquals("Thanks", reply.body)
        assertEquals(2L, reply.inReplyToId)
        assertNull(d.writeError)
    }

    @Test
    fun refreshDuringReplyPostKeepsConfirmedReactionOnAppendedReply() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var reacted = false
        val commentCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments"] = {
            if (commentCalls.incrementAndGet() > 1) {
                refreshStarted.countDown()
                try {
                    assertTrue("refresh review comments not released", releaseRefresh.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseRefresh.countDown()
                }
            }
            json("""[{"id":2,"user":{"login":"dave"},"body":"Nit","path":"a.txt","created_at":"2027-01-01T11:00:00Z","reactions":{"total_count":0}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/comments/2/replies"] = {
            json("""{"id":900,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":2,"reactions":{"total_count":0}}""")
        }
        handlers["/repos/demo/sample/pulls/comments/900/reactions"] = { request ->
            if (request.method == "POST") {
                reacted = true
                json("""{"id":701,"content":"heart","user":{"login":"alice"}}""")
            } else {
                json("[]")
            }
        }
        handlers["/repos/demo/sample/pulls/comments/900"] = {
            val reactions = if (reacted) """{"total_count":1,"heart":1}""" else """{"total_count":0}"""
            json("""{"id":900,"user":{"login":"alice"},"body":"Thanks","path":"a.txt","in_reply_to_id":2,"reactions":$reactions}""")
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single())
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.reviewComments.any { it.id == 2L }
        }
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("refresh review comments started") { refreshStarted.count == 0L }
        try {
            vm.replyToReviewComment(7, 2L, "Thanks")
            awaitUntil("reply applied") {
                val d = vm.state.value.detail
                d?.writeBusy == false && d.writeNotice == "Reply posted" &&
                    d.reviewComments.any { it.id == 900L }
            }
            vm.toggleReviewCommentReaction(900L, "heart")
            awaitUntil("reply reaction applied") {
                val d = vm.state.value.detail
                d?.writeBusy == false &&
                    d.reviewComments.singleOrNull { it.id == 900L }?.reactions?.heart == 1
            }
            releaseRefresh.countDown()
            awaitUntil("refresh finished") {
                val d = vm.state.value.detail
                d?.selectionRefreshing == false && !d.pullContextLoading
            }
        } finally {
            releaseRefresh.countDown()
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf(2L, 900L), d.reviewComments.map { it.id })
        val reply = d.reviewComments.single { it.id == 900L }
        assertEquals(1, reply.reactions?.heart)
        assertEquals(2L, reply.inReplyToId)
        assertTrue(d.reviewCommentReactionsMine[900L]?.contains("heart") == true)
        assertNull(d.writeError)
    }

    @Test
    fun selectFilesLoadsPageOneOnceAndSwitchingBackKeepsFiles() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/files"] = {
            json("""[{"filename":"a.txt","status":"modified","additions":2,"deletions":1,"changes":3,"patch":"@@ -1 +1 @@\n-old\n+new"}]""")
        }
        openSamplePull(vm)
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files loaded") {
            val d = vm.state.value.detail
            d?.pullSection == PullSection.Files && !d.pullFilesLoading &&
                d.pullFiles.map { it.filename } == listOf("a.txt")
        }
        assertEquals(1, requests.count { it.path == "/repos/demo/sample/pulls/7/files" })
        vm.selectPullSection(PullSection.Discussion)
        awaitUntil("discussion selected") { vm.state.value.detail?.pullSection == PullSection.Discussion }
        assertEquals(1, vm.state.value.detail?.pullFiles?.size)
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files selected again") {
            val d = vm.state.value.detail
            d?.pullSection == PullSection.Files && !d.pullFilesLoading
        }
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, requests.count { it.path == "/repos/demo/sample/pulls/7/files" })
    }

    @Test
    fun loadPullFilesAppendDeduplicatesPagesKeepingNewerEntry() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/files"] = { request ->
            when (request.requestUrl?.queryParameter("page")) {
                "1" -> json("""[
                    {"filename":"a.txt","status":"modified","additions":1,"deletions":0,"changes":1},
                    {"filename":"b.txt","status":"modified","additions":1,"deletions":0,"changes":1}
                ]""").addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
                else -> json("""[
                    {"filename":"b.txt","status":"modified","additions":9,"deletions":2,"changes":11},
                    {"filename":"c.txt","status":"added","additions":4,"deletions":0,"changes":4}
                ]""")
            }
        }
        openSamplePull(vm)
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files page 1 loaded") {
            val d = vm.state.value.detail
            d?.pullFiles?.map { it.filename } == listOf("a.txt", "b.txt") &&
                d.pullFilesNext && !d.pullFilesLoading
        }
        vm.loadPullFiles(append = true)
        awaitUntil("files page 2 appended") {
            val d = vm.state.value.detail
            d?.pullFiles?.map { it.filename } == listOf("a.txt", "b.txt", "c.txt") &&
                d.pullFilesPage == 2 && !d.pullFilesNext && !d.pullFilesLoading
        }
        val d = vm.state.value.detail!!
        assertEquals(9, d.pullFiles.single { it.filename == "b.txt" }.additions)
        assertEquals(3, d.pullFiles.map { it.filename }.distinct().size)
        assertEquals(2, requests.count { it.path == "/repos/demo/sample/pulls/7/files" })
    }

    @Test
    fun pullFilesFailureSetsErrorAndKeepsExistingFiles() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/files"] = { request ->
            when (request.requestUrl?.queryParameter("page")) {
                "1" -> json("""[{"filename":"a.txt","status":"modified","additions":1,"deletions":0,"changes":1}]""")
                    .addHeader("Link", "<https://api.github.com/next>; rel=\"next\"")
                else -> json("""{"message":"failed"}""", 500)
            }
        }
        openSamplePull(vm)
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files page 1 loaded") {
            val d = vm.state.value.detail
            d?.pullFiles?.map { it.filename } == listOf("a.txt") &&
                d.pullFilesNext && !d.pullFilesLoading
        }
        vm.loadPullFiles(append = true)
        awaitUntil("files page 2 failed") {
            val d = vm.state.value.detail
            d?.pullFilesLoading == false && d.pullFilesError != null
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf("a.txt"), d.pullFiles.map { it.filename })
        assertEquals(1, d.pullFilesPage)
        assertTrue(d.pullFilesNext)
    }

    @Test
    fun switchingPullResetsFilesAndIgnoresLatePreviousResponse() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val filesStarted = CountDownLatch(1)
        val releaseFiles = CountDownLatch(1)
        val filesAnswered = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[
                {"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}},
                {"id":101,"number":8,"title":"Other","state":"open","html_url":"https://github.com/demo/sample/pull/8","pull_request":{}}
            ]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":101,"number":8,"title":"Other","state":"open","html_url":"https://github.com/demo/sample/pull/8","pull_request":{}}""")
        }
        handlers["/repos/demo/sample/pulls/8"] = {
            json("""{"number":8,"state":"open","merged":false,"draft":false,"head":{"ref":"feature/y"},"base":{"ref":"main"},"additions":1,"deletions":0,"changed_files":1}""")
        }
        handlers["/repos/demo/sample/pulls/8/reviews"] = { json("[]") }
        handlers["/repos/demo/sample/pulls/8/comments"] = { json("[]") }
        handlers["/repos/demo/sample/issues/8/timeline"] = { json("[]") }
        handlers["/repos/demo/sample/pulls/7/files"] = {
            filesStarted.countDown()
            try {
                assertTrue("files response not released", releaseFiles.await(5, TimeUnit.SECONDS))
            } finally {
                releaseFiles.countDown()
            }
            val response = json("""[{"filename":"late.txt","status":"added","additions":1,"deletions":0,"changes":1}]""")
            filesAnswered.countDown()
            response
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.map { it.number } == listOf(7, 8) && !d.loading
        }
        val work7 = vm.state.value.detail!!.work.single { it.number == 7 }
        val work8 = vm.state.value.detail!!.work.single { it.number == 8 }
        vm.showWork(work7)
        awaitUntil("pull 7 context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.pullReviews.isNotEmpty()
        }
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files request started") { filesStarted.count == 0L }
        try {
            assertTrue(vm.back())
            assertEquals(PullSection.Discussion, vm.state.value.detail?.pullSection)
            vm.showWork(work8)
            awaitUntil("pull 8 context loaded") {
                val d = vm.state.value.detail
                d?.selectedWork?.number == 8 && !d.pullContextLoading && !d.commentsLoading
            }
            releaseFiles.countDown()
            assertTrue("files response not answered", filesAnswered.await(5, TimeUnit.SECONDS))
        } finally {
            releaseFiles.countDown()
        }
        awaitUntil("cancelled files job finished") { vm.pullFilesJobFinished() }
        val d = vm.state.value.detail!!
        assertEquals(8, d.selectedWork?.number)
        assertEquals(PullSection.Discussion, d.pullSection)
        assertTrue(d.pullFiles.isEmpty())
        assertFalse(d.pullFilesLoading)
        assertNull(d.pullFilesError)
    }

    @Test
    fun backCancelsInFlightFilesLoadAndClearsState() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val filesStarted = CountDownLatch(1)
        val releaseFiles = CountDownLatch(1)
        val filesAnswered = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/files"] = {
            filesStarted.countDown()
            try {
                assertTrue("files response not released", releaseFiles.await(5, TimeUnit.SECONDS))
            } finally {
                releaseFiles.countDown()
            }
            val response = json("""[{"filename":"late.txt","status":"added","additions":1,"deletions":0,"changes":1}]""")
            filesAnswered.countDown()
            response
        }
        openSamplePull(vm)
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files request started") {
            filesStarted.count == 0L && vm.state.value.detail?.pullFilesLoading == true
        }
        try {
            assertTrue(vm.back())
            val cleared = vm.state.value.detail!!
            assertNull(cleared.selectedWork)
            assertEquals(PullSection.Discussion, cleared.pullSection)
            assertTrue(cleared.pullFiles.isEmpty())
            assertFalse(cleared.pullFilesLoading)
            assertNull(cleared.pullFilesError)
            releaseFiles.countDown()
            assertTrue("files response not answered", filesAnswered.await(5, TimeUnit.SECONDS))
        } finally {
            releaseFiles.countDown()
        }
        awaitUntil("cancelled files job finished") { vm.pullFilesJobFinished() }
        val d = vm.state.value.detail!!
        assertNull(d.selectedWork)
        assertTrue(d.pullFiles.isEmpty())
        assertFalse(d.pullFilesLoading)
        assertNull(d.pullFilesError)
    }

    @Test
    fun signedOutUserCanLoadPullFiles() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm()
        awaitInitialIdle(vm)
        handlers["/repos/demo/sample/pulls/7/files"] = {
            json("""[{"filename":"a.txt","status":"modified","additions":2,"deletions":1,"changes":3,"patch":"@@ -1 +1 @@\n-old\n+new"}]""")
        }
        assertTrue(vm.openInternalLink("https://github.com/demo/sample/pull/7"))
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.pullInfo != null
        }
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files loaded signed out") {
            val d = vm.state.value.detail
            d?.pullSection == PullSection.Files && !d.pullFilesLoading &&
                d.pullFiles.map { it.filename } == listOf("a.txt")
        }
        assertTrue(requests.none { it.path == "/repos/demo/sample/pulls/7/files" && it.auth != null })
    }

    @Test
    fun refreshSelectedInFilesReloadsPageOneAndKeepsFilesOnFailure() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        val filesFail = java.util.concurrent.atomic.AtomicBoolean(false)
        handlers["/repos/demo/sample/pulls/7/files"] = {
            if (filesFail.get()) {
                json("""{"message":"failed"}""", 500)
            } else {
                json("""[{"filename":"a.txt","status":"modified","additions":1,"deletions":0,"changes":1}]""")
            }
        }
        openSamplePull(vm)
        vm.selectPullSection(PullSection.Files)
        awaitUntil("files loaded") {
            val d = vm.state.value.detail
            d?.pullSection == PullSection.Files && !d.pullFilesLoading &&
                d.pullFiles.map { it.filename } == listOf("a.txt")
        }
        val beforeRefresh = requests.count { it.path == "/repos/demo/sample/pulls/7/files" }
        vm.refreshSelected()
        awaitUntil("files reloaded on refresh") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false &&
                requests.count { it.path == "/repos/demo/sample/pulls/7/files" } > beforeRefresh &&
                !d.pullFilesLoading
        }
        assertEquals(1, vm.state.value.detail!!.pullFiles.size)
        assertNull(vm.state.value.detail!!.pullFilesError)

        filesFail.set(true)
        val beforeFailure = requests.count { it.path == "/repos/demo/sample/pulls/7/files" }
        vm.refreshSelected()
        awaitUntil("files refresh failure recorded") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false &&
                requests.count { it.path == "/repos/demo/sample/pulls/7/files" } > beforeFailure &&
                !d.pullFilesLoading && d.pullFilesError != null
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf("a.txt"), d.pullFiles.map { it.filename })
        assertNotNull(d.pullFilesError)
    }

    private fun openSamplePull(vm: DeckViewModel) {
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single { it.number == 7 })
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.pullReviews.isNotEmpty()
        }
    }

    @Test
    fun submitReviewAppendsServerReviewAndShowsNotice() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                json("""{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-02T10:00:00Z"}""")
            } else {
                json("""[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]""")
            }
        }
        openSamplePull(vm)
        vm.submitReview(7, "APPROVE", "LGTM")
        awaitUntil("review applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeNotice == "Review submitted" &&
                d.pullReviews.any { it.id == 900L }
        }
        val d = vm.state.value.detail!!
        assertNull(d.writeError)
        assertTrue(d.reviewPostedSeq > 0L)
        assertEquals(listOf(1L, 900L), d.pullReviews.map { it.id })
        assertEquals(2, d.pullReviews.map { it.id }.distinct().size)
        assertEquals("alice", d.pullReviews.single { it.id == 900L }.user?.login)
        val posts = requests.filter { it.path == "/repos/demo/sample/pulls/7/reviews" && it.method == "POST" }
        assertEquals(1, posts.size)
        assertEquals("Bearer tok-alice", posts.single().auth)
    }

    @Test
    fun signedOutSubmitReviewMakesNoRequest() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm()
        awaitInitialIdle(vm)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        openSamplePull(vm)
        val before = requests.size
        vm.submitReview(7, "APPROVE", "")
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        val d = vm.state.value.detail!!
        assertFalse(d.writeBusy)
        assertNull(d.writeNotice)
        assertNull(d.writeError)
        assertEquals(listOf(1L), d.pullReviews.map { it.id })
        assertEquals(0L, d.reviewPostedSeq)
    }

    @Test
    fun submitReviewRejectsInvalidInputsBeforeNetwork() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        openSamplePull(vm)
        val before = requests.size
        val beforeReviews = vm.state.value.detail!!.pullReviews
        vm.submitReview(7, "REQUEST_CHANGES", "  \n ")
        vm.submitReview(7, "COMMENT", "")
        vm.submitReview(7, "DISMISS", "x")
        vm.submitReview(0, "APPROVE", "")
        vm.submitReview(-1, "APPROVE", "")
        vm.submitReview(7, "APPROVE", "a".repeat(65537))
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, requests.size)
        val d = vm.state.value.detail!!
        assertFalse(d.writeBusy)
        assertNull(d.writeNotice)
        assertNull(d.writeError)
        assertEquals(beforeReviews, d.pullReviews)
        assertEquals(0L, d.reviewPostedSeq)
        assertTrue(d.reviewSubmitOverrides.isEmpty())
    }

    @Test
    fun submitReviewFailureKeepsReviewsAndResetsBusy() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                json("""{"message":"boom"}""", 500)
            } else {
                json("""[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]""")
            }
        }
        openSamplePull(vm)
        val before = vm.state.value.detail!!.pullReviews
        vm.submitReview(7, "COMMENT", "Please fix")
        awaitUntil("review failure recorded") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeError != null
        }
        val d = vm.state.value.detail!!
        assertNotNull(d.writeError)
        assertNull(d.writeNotice)
        assertFalse(d.writeBusy)
        assertEquals(0L, d.reviewPostedSeq)
        assertEquals(before, d.pullReviews)
        assertTrue(d.reviewSubmitOverrides.isEmpty())
        assertEquals(1, requests.count {
            it.path == "/repos/demo/sample/pulls/7/reviews" && it.method == "POST"
        })
    }

    @Test
    fun lateReviewDoesNotPolluteNewSelection() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val reviewStarted = CountDownLatch(1)
        val releaseReview = CountDownLatch(1)
        val reviewAnswered = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}},{"id":101,"number":8,"title":"Other","state":"open","html_url":"https://github.com/demo/sample/pull/8","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/issues/8"] = {
            json("""{"id":101,"number":8,"title":"Other","state":"open","html_url":"https://github.com/demo/sample/pull/8","pull_request":{}}""")
        }
        handlers["/repos/demo/sample/pulls/8"] = {
            json("""{"number":8,"state":"open","merged":false,"draft":false,"head":{"ref":"feature/y"},"base":{"ref":"main"},"additions":1,"deletions":0,"changed_files":1}""")
        }
        handlers["/repos/demo/sample/pulls/8/reviews"] = { json("[]") }
        handlers["/repos/demo/sample/pulls/8/comments"] = {
            json("""[{"id":3,"user":{"login":"erin"},"body":"Other comment","path":"b.txt","created_at":"2027-01-01T11:00:00Z"}]""")
        }
        handlers["/repos/demo/sample/issues/8/timeline"] = { json("[]") }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                reviewStarted.countDown()
                try {
                    assertTrue("review response not released", releaseReview.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseReview.countDown()
                }
                val response = json("""{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM"}""")
                reviewAnswered.countDown()
                response
            } else {
                json("""[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]""")
            }
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.map { it.number } == listOf(7, 8) && !d.loading
        }
        val work7 = vm.state.value.detail!!.work.single { it.number == 7 }
        val work8 = vm.state.value.detail!!.work.single { it.number == 8 }
        vm.showWork(work7)
        awaitUntil("pull context loaded") {
            val d = vm.state.value.detail
            d?.selectedWork?.number == 7 && !d.pullContextLoading && d.pullReviews.any { it.id == 1L }
        }
        vm.submitReview(7, "APPROVE", "LGTM")
        awaitUntil("review POST started") { reviewStarted.count == 0L }
        try {
            assertTrue(requests.any {
                it.path == "/repos/demo/sample/pulls/7/reviews" && it.method == "POST"
            })
            assertTrue(vm.back())
            vm.showWork(work8)
            awaitUntil("second pull context loaded") {
                val d = vm.state.value.detail
                d?.selectedWork?.number == 8 && !d.pullContextLoading && !d.commentsLoading &&
                    d.pullReviews.isEmpty() && d.reviewComments.map { it.id } == listOf(3L)
            }
            releaseReview.countDown()
            assertTrue("review response not answered", reviewAnswered.await(5, TimeUnit.SECONDS))
        } finally {
            releaseReview.countDown()
        }
        awaitUntil("cancelled review write job finished") { vm.writeJobFinished() }
        val d = vm.state.value.detail!!
        assertEquals(8, d.selectedWork?.number)
        assertTrue(d.pullReviews.isEmpty())
        assertFalse(d.writeBusy)
        assertNull(d.writeError)
        assertTrue(d.writeNotice != "Review submitted")
        assertTrue(d.reviewSubmitOverrides.isEmpty())
    }

    @Test
    fun refreshDuringReviewSubmitKeepsConfirmedReview() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val reviewGets = java.util.concurrent.atomic.AtomicInteger(0)
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                json("""{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-02T10:00:00Z"}""")
            } else {
                if (reviewGets.incrementAndGet() > 1) {
                    refreshStarted.countDown()
                    try {
                        assertTrue("refresh reviews not released", releaseRefresh.await(5, TimeUnit.SECONDS))
                    } finally {
                        releaseRefresh.countDown()
                    }
                }
                json("""[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]""")
            }
        }
        openSamplePull(vm)
        vm.refreshSelected()
        assertTrue(vm.state.value.detail?.selectionRefreshing == true)
        awaitUntil("refresh reviews started") { refreshStarted.count == 0L }
        try {
            vm.submitReview(7, "APPROVE", "LGTM")
            awaitUntil("review applied") {
                val d = vm.state.value.detail
                d?.writeBusy == false && d.writeNotice == "Review submitted" &&
                    d.pullReviews.any { it.id == 900L }
            }
            releaseRefresh.countDown()
            awaitUntil("refresh finished") {
                val d = vm.state.value.detail
                d?.selectionRefreshing == false && !d.pullContextLoading
            }
        } finally {
            releaseRefresh.countDown()
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf(1L, 900L), d.pullReviews.map { it.id })
        val review = d.pullReviews.single { it.id == 900L }
        assertEquals("alice", review.user?.login)
        assertEquals("LGTM", review.body)
        assertEquals("Review submitted", d.writeNotice)
        assertNull(d.writeError)
    }

    @Test
    fun submitReviewReplacesExistingReviewWithServerContent() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                json("""{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"Updated","submitted_at":"2027-01-02T10:05:00Z"}""")
            } else {
                json("""[{"id":900,"user":{"login":"alice"},"state":"COMMENTED","body":"Old","submitted_at":"2027-01-02T10:00:00Z"}]""")
            }
        }
        openSamplePull(vm)
        vm.submitReview(7, "APPROVE", "Updated")
        awaitUntil("review applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeNotice == "Review submitted" &&
                d.pullReviews.singleOrNull { it.id == 900L }?.body == "Updated"
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf(900L), d.pullReviews.map { it.id })
        val review = d.pullReviews.single()
        assertEquals("Updated", review.body)
        assertEquals("APPROVED", review.state)
        assertNull(d.writeError)
    }

    @Test
    fun failedInitialReviewLoadAfterSubmitKeepsConfirmedReview() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        val reviewsStarted = CountDownLatch(1)
        val releaseReviews = CountDownLatch(1)
        val reviewAnswered = CountDownLatch(1)
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                json("""{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-02T10:00:00Z"}""")
            } else {
                reviewsStarted.countDown()
                try {
                    assertTrue("initial reviews not released", releaseReviews.await(5, TimeUnit.SECONDS))
                } finally {
                    releaseReviews.countDown()
                }
                val response = json("""{"message":"boom"}""", 500)
                reviewAnswered.countDown()
                response
            }
        }
        vm.openRepo(sampleRepo())
        awaitUntil("detail loaded") {
            val d = vm.state.value.detail
            d?.loading == false && d?.readmeLoaded == true
        }
        vm.selectDetailTab(DetailTab.Pulls)
        awaitUntil("pull list loaded") {
            val d = vm.state.value.detail
            d?.tab == DetailTab.Pulls && d.work.any { it.number == 7 } && !d.loading
        }
        vm.showWork(vm.state.value.detail!!.work.single { it.number == 7 })
        awaitUntil("initial reviews GET started") { reviewsStarted.count == 0L }
        try {
            vm.submitReview(7, "APPROVE", "LGTM")
            awaitUntil("review applied") {
                val d = vm.state.value.detail
                d?.writeBusy == false && d.writeNotice == "Review submitted" &&
                    d.pullReviews.any { it.id == 900L }
            }
            releaseReviews.countDown()
            assertTrue("initial reviews response not answered", reviewAnswered.await(5, TimeUnit.SECONDS))
        } finally {
            releaseReviews.countDown()
        }
        awaitUntil("pull context failure recorded") {
            val d = vm.state.value.detail
            d?.pullContextLoading == false && d.pullContextError != null
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf(900L), d.pullReviews.map { it.id })
        assertEquals("LGTM", d.pullReviews.single().body)
        assertEquals("Review submitted", d.writeNotice)
        assertFalse(d.writeBusy)
        assertNull(d.writeError)
    }

    @Test
    fun refreshAfterSubmitPrunesOverrideAndKeepsServerReview() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var posted = false
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                posted = true
                json("""{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-02T10:00:00Z"}""")
            } else {
                val items = if (posted) {
                    """[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"},{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-02T10:00:00Z"}]"""
                } else {
                    """[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-01T10:00:00Z"}]"""
                }
                json(items)
            }
        }
        openSamplePull(vm)
        vm.submitReview(7, "APPROVE", "LGTM")
        awaitUntil("review applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeNotice == "Review submitted" &&
                d.pullReviews.any { it.id == 900L }
        }
        assertEquals(1, vm.state.value.detail!!.reviewSubmitOverrides.size)
        vm.refreshSelected()
        awaitUntil("refresh finished") {
            val d = vm.state.value.detail
            d?.selectionRefreshing == false && !d.pullContextLoading && !d.reviewsLoading
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf(1L, 900L), d.pullReviews.map { it.id })
        assertTrue(d.reviewSubmitOverrides.isEmpty())
        assertNull(d.writeError)
    }

    @Test
    fun reloadReviewsAfterSubmitPrunesOverrideAndUsesServerBody() = runTest(mainDispatcher.scheduler) {
        val (vm, _) = createVm(singleAccountVault())
        awaitUntil("alice signed in") { vm.state.value.account?.login == "alice" && !vm.state.value.loading }
        var posted = false
        handlers["/repos/demo/sample/pulls"] = {
            json("""[{"id":100,"number":7,"title":"Fix bug","state":"open","html_url":"https://github.com/demo/sample/pull/7","pull_request":{}}]""")
        }
        handlers["/repos/demo/sample/pulls/7/reviews"] = { request ->
            if (request.method == "POST") {
                posted = true
                json("""{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM","submitted_at":"2027-01-02T10:00:00Z"}""")
            } else {
                val items = if (posted) {
                    """[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"ok","submitted_at":"2027-01-01T10:00:00Z"},{"id":900,"user":{"login":"alice"},"state":"APPROVED","body":"LGTM (edited)","submitted_at":"2027-01-02T10:00:00Z"}]"""
                } else {
                    """[{"id":1,"user":{"login":"carol"},"state":"APPROVED","body":"ok","submitted_at":"2027-01-01T10:00:00Z"}]"""
                }
                json(items)
            }
        }
        openSamplePull(vm)
        vm.submitReview(7, "APPROVE", "LGTM")
        awaitUntil("review applied") {
            val d = vm.state.value.detail
            d?.writeBusy == false && d.writeNotice == "Review submitted" &&
                d.pullReviews.any { it.id == 900L && it.body == "LGTM" }
        }
        assertEquals(1, vm.state.value.detail!!.reviewSubmitOverrides.size)
        vm.loadReviews(append = false)
        awaitUntil("reviews reloaded") {
            val d = vm.state.value.detail
            d?.reviewsLoading == false && d.pullReviews.any { it.id == 900L && it.body == "LGTM (edited)" }
        }
        val d = vm.state.value.detail!!
        assertEquals(listOf(1L, 900L), d.pullReviews.map { it.id })
        assertEquals("LGTM (edited)", d.pullReviews.last().body)
        assertTrue(d.reviewSubmitOverrides.isEmpty())
        assertNull(d.writeError)
    }
}
