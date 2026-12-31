package com.congduan.repodeck.ui

import com.congduan.repodeck.data.AccountVault
import com.congduan.repodeck.data.CredentialStore
import com.congduan.repodeck.data.GitHubApi
import com.congduan.repodeck.data.RefKind
import com.congduan.repodeck.data.Repo
import com.congduan.repodeck.data.StoredAccount
import com.congduan.repodeck.data.User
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private data class Rec(val method: String, val path: String, val auth: String?)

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
                requests += Rec(request.method.orEmpty(), path, request.getHeader("Authorization"))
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

    private fun createVm(initialVault: AccountVault = AccountVault()): Pair<DeckViewModel, FakeCredentialStore> {
        val store = FakeCredentialStore(initialVault)
        val vm = DeckViewModel(api, store, mainDispatcher)
        vms += vm
        return vm to store
    }

    private fun awaitUntil(label: String = "condition", timeoutMs: Long = 5_000, condition: () -> Boolean) {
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
}
