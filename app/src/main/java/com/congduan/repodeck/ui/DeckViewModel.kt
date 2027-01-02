package com.congduan.repodeck.ui

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.congduan.repodeck.RepodeckApplication
import com.congduan.repodeck.data.*
import com.congduan.repodeck.data.cache.ResponseCache
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Destination { Discover, Repositories, Stars, Inbox, Account }
enum class DetailTab { Overview, Code, Issues, Pulls, Releases }
enum class PullSection { Discussion, Files }

data class DetailState(
    val repo: Repo,
    val tab: DetailTab = DetailTab.Overview,
    val loading: Boolean = false,
    val error: String? = null,
    val readme: String? = null,
    val readmeSha: String? = null,
    val readmePath: String? = null,
    val readmeLoaded: Boolean = false,
    val readmeError: String? = null,
    val starred: Boolean? = null,
    val starBusy: Boolean = false,
    val path: String = "",
    val entries: List<ContentEntry> = emptyList(),
    val file: ContentEntry? = null,
    val fileText: String? = null,
    val work: List<WorkItem> = emptyList(),
    val releases: List<Release> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
    val itemState: String = "open",
    val selectedWork: WorkItem? = null,
    val selectedRelease: Release? = null,
    val selectionRefreshing: Boolean = false,
    val comments: List<WorkComment> = emptyList(),
    val commentsLoading: Boolean = false,
    val commentsNext: Boolean = false,
    val commentsPage: Int = 1,
    val pullInfo: PullRequestInfo? = null,
    val pullReviews: List<PullReview> = emptyList(),
    val reviewsPage: Int = 1,
    val reviewsNext: Boolean = false,
    val reviewsLoading: Boolean = false,
    val reviewComments: List<PullReviewComment> = emptyList(),
    val reviewCommentsPage: Int = 1,
    val reviewCommentsNext: Boolean = false,
    val reviewCommentsLoading: Boolean = false,
    val timeline: List<TimelineEvent> = emptyList(),
    val pullContextLoading: Boolean = false,
    val pullContextError: String? = null,
    val pullSection: PullSection = PullSection.Discussion,
    val pullFiles: List<PullFile> = emptyList(),
    val pullFilesPage: Int = 1,
    val pullFilesNext: Boolean = false,
    val pullFilesLoading: Boolean = false,
    val pullFilesError: String? = null,
    val writeBusy: Boolean = false,
    val writeError: String? = null,
    val writeNotice: String? = null,
    val workReactionsMine: Set<String> = emptySet(),
    val commentReactionsMine: Map<Long, Set<String>> = emptyMap(),
    val reviewCommentReactionsMine: Map<Long, Set<String>> = emptyMap(),
    val reviewCommentReactionOverrides: Map<Long, Pair<Long, ReactionSummary?>> = emptyMap(),
    val reviewReplyOverrides: Map<Long, Pair<Long, PullReviewComment>> = emptyMap(),
    val reviewSubmitOverrides: Map<Long, Pair<Long, PullReview>> = emptyMap(),
    val replyPostedCommentId: Long? = null,
    val replyPostedSeq: Long = 0L,
    val reviewPostedSeq: Long = 0L,
    val ref: String? = null,
    val refKind: RefKind = RefKind.Branch,
    val refsOpen: Boolean = false,
    val branches: List<BranchRef> = emptyList(),
    val tags: List<TagRef> = emptyList(),
    val refsLoading: Boolean = false,
    val refsPage: Int = 1,
    val branchesNext: Boolean = false,
    val tagsNext: Boolean = false,
    val refsError: String? = null,
    val linkEntry: Boolean = false,
) {
    val displayRef: String get() = ref ?: repo.defaultBranch
    val editingDisabled: Boolean get() = ref != null && refKind == RefKind.Tag
}

private data class DetailSnapshot(
    val path: String = "",
    val entries: List<ContentEntry> = emptyList(),
    val file: ContentEntry? = null,
    val fileText: String? = null,
    val work: List<WorkItem> = emptyList(),
    val releases: List<Release> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
)

private data class ListSnapshot(
    val repos: List<Repo> = emptyList(),
    val inbox: List<InboxItem> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
    val query: String = "",
    val sort: String = "stars",
    val inboxFilter: InboxFilter = InboxFilter.Unread,
    val offlineNotice: Boolean = false,
)

private data class RemovalOutcome(
    val ok: Boolean,
    val next: StoredAccount?,
    val error: String? = null,
)

data class DeckState(
    val destination: Destination = Destination.Discover,
    val query: String = "",
    val sort: String = "stars",
    val account: User? = null,
    val authenticating: Boolean = false,
    val authError: String? = null,
    val accounts: List<AccountSummary> = emptyList(),
    val switching: Boolean = false,
    val profileBusy: Boolean = false,
    val profileError: String? = null,
    val profileNotice: String? = null,
    val repos: List<Repo> = emptyList(),
    val inbox: List<InboxItem> = emptyList(),
    val inboxFilter: InboxFilter = InboxFilter.Unread,
    val inboxBusy: Boolean = false,
    val inboxNotice: String? = null,
    val inboxExternalUrl: String? = null,
    val page: Int = 1,
    val hasNext: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val offlineNotice: Boolean = false,
    val detail: DetailState? = null,
    val detailStack: List<DetailState> = emptyList(),
)

private const val MAX_REACTION_PAGES = 10

/** One immutable StateFlow; cancellation and session epochs prevent stale/private results leaking on account changes. */
class DeckViewModel(
    private val api: GitHubApi,
    private val store: CredentialStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cache: ResponseCache? = null,
) : ViewModel() {
    private var token: String? = null
    private var vault = AccountVault()
    private var sessionEpoch = 0L
    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var starJob: Job? = null
    private var authJob: Job? = null
    private var writeJob: Job? = null
    private var commentJob: Job? = null
    private var selectionJob: Job? = null
    private var writeGeneration = 0L
    private var pullContextJob: Job? = null
    private var reviewsPageJob: Job? = null
    private var reviewCommentsPageJob: Job? = null
    private var pullFilesPageJob: Job? = null
    private var profileJob: Job? = null
    private var accountJob: Job? = null
    private val vaultLock = Mutex()
    private val detailCache = mutableMapOf<String, DetailSnapshot>()
    private val listCache = mutableMapOf<Destination, ListSnapshot>()
    private var refsJob: Job? = null
    private var linkJob: Job? = null
    private var inboxJob: Job? = null
    private var detailGeneration = 0L
    private val mutable = MutableStateFlow(DeckState())
    val state = mutable.asStateFlow()

    init {
        fetchList()
        authJob = viewModelScope.launch {
            // Hold sign-in until the saved vault has loaded so a new token cannot overwrite it.
            mutable.update { it.copy(authenticating = true) }
            try {
                val saved = withContext(ioDispatcher) { store.readVault() }
                val legacy = if (saved.accounts.isEmpty()) withContext(ioDispatcher) { store.readLegacyToken() } else null
                val active = saved.active()
                if (saved.accounts.isNotEmpty() && active != null) {
                    vault = saved
                    mutable.update { it.copy(accounts = saved.summaries()) }
                    authenticate(active.token, offlineFallback = active)
                } else if (legacy != null) {
                    authenticate(legacy)   // one-time migration; authenticate() rewrites the vault
                } else {
                    mutable.update { it.copy(authenticating = false) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutable.update { it.copy(authenticating = false, authError = message(e)) }
            }
        }
    }

    private fun message(e: Exception): String = when (e) {
        is GitHubException -> e.userMessage
        is IOException -> e.message ?: "Network unavailable."
        else -> "Unable to complete the request. Please try again."
    }

    /**
     * Serializes vault read-modify-write on the IO dispatcher so concurrent account changes cannot
     * resurrect a removed token or drop a newly saved one. Keystore failures report as false.
     */
    private suspend fun mutateVault(block: (AccountVault) -> AccountVault): Boolean = withContext(ioDispatcher) {
        try {
            vaultLock.withLock {
                val updated = block(vault)
                val ok = store.writeVault(updated)
                if (ok) vault = updated
                ok
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }
    }

    /** Removes the active account and promotes the next saved one, or wipes the vault when it was the last. */
    private suspend fun removeActiveAccount(): RemovalOutcome = withContext(ioDispatcher) {
        try {
            vaultLock.withLock {
                val departing = vault.active()
                val updated = vault.remove(vault.activeId ?: -1L)
                val next = updated.active()
                // Cache data must be cleared before credentials so a failed wipe leaves a retryable state.
                if (next == null) {
                    val cacheCleared = try {
                        cache?.clearAll()
                        true
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { false }
                    if (!cacheCleared) {
                        return@withLock RemovalOutcome(false, null,
                            "Could not clear cached data on this device. Sign out again or clear app storage.")
                    }
                    val ok = store.clearAll()
                    if (!ok) return@withLock RemovalOutcome(false, null)
                    vault = AccountVault()
                    // The last account is gone: public browsing must resume writing to the guest cache.
                    api.setCacheScope("guest")
                    RemovalOutcome(true, null)
                } else {
                    val cacheCleared = try {
                        departing?.let { cache?.clearScope("acct-${it.id}") }
                        true
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { false }
                    if (!cacheCleared) {
                        return@withLock RemovalOutcome(false, null,
                            "Could not clear cached data on this device. Sign out again or clear app storage.")
                    }
                    val ok = store.writeVault(updated)
                    if (!ok) return@withLock RemovalOutcome(false, null)
                    vault = updated
                    RemovalOutcome(true, next)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { RemovalOutcome(false, null) }
    }

    fun signIn(candidate: String) {
        if (state.value.authenticating || state.value.switching) return
        val trimmed = candidate.trim()
        if (trimmed.isBlank() || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
            mutable.update { it.copy(authError = "Enter a valid GitHub personal access token.") }
            return
        }
        authJob?.cancel()
        authJob = viewModelScope.launch { authenticate(trimmed) }
    }

    private suspend fun authenticate(candidate: String, offlineFallback: StoredAccount? = null) {
        mutable.update { it.copy(authenticating = true, authError = null) }
        try {
            val user = try {
                api.account(candidate)
            } catch (e: GitHubException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // Offline launch: keep the saved identity so cached screens stay readable.
                // The token is re-validated by the next online request (a 401 still surfaces).
                offlineFallback?.let { User(login = it.login, id = it.id) } ?: throw e
            }
            val stored = mutateVault { it.upsert(StoredAccount(user.id, user.login, candidate)) }
            if (!stored) throw IOException("Could not store credentials.")
            sessionEpoch++
            detailGeneration++
            linkJob?.cancel()
            token = candidate
            api.setCacheScope("acct-${user.id}")
            detailCache.clear(); listCache.clear()
            listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel(); inboxJob?.cancel()
            profileJob?.cancel(); accountJob?.cancel()
            mutable.update { it.copy(account = user, authenticating = false, switching = false,
                accounts = vault.summaries(), detail = null, detailStack = emptyList(), profileBusy = false, profileError = null, profileNotice = null,
                repos = emptyList(), inbox = emptyList(), inboxFilter = InboxFilter.Unread, inboxBusy = false,
                inboxNotice = null, inboxExternalUrl = null, page = 1, hasNext = false, loading = false, error = null,
                offlineNotice = false) }
            fetchList()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutable.update { it.copy(authenticating = false, authError = message(e)) }
        }
    }

    fun switchAccount(id: Long) {
        if (state.value.authenticating || state.value.switching) return
        val target = vault.accounts.firstOrNull { it.id == id } ?: return
        if (vault.activeId == id && state.value.account != null) return
        authJob?.cancel(); profileJob?.cancel(); accountJob?.cancel()
        listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel(); inboxJob?.cancel()
        sessionEpoch++
        detailGeneration++
        linkJob?.cancel()
        val epoch = sessionEpoch
        detailCache.clear(); listCache.clear()
        // The previous token stays installed until the new one is verified and persisted, so no request
        // can run with the target token while the UI still shows the previous account.
        mutable.update { it.copy(switching = true, authError = null, detail = null, detailStack = emptyList(),
            repos = emptyList(), inbox = emptyList(), inboxFilter = InboxFilter.Unread, inboxBusy = false,
            inboxNotice = null, inboxExternalUrl = null, page = 1, hasNext = false,
            loading = false, error = null, offlineNotice = false, profileBusy = false, profileError = null, profileNotice = null) }
        authJob = viewModelScope.launch {
            try {
                val user = api.account(target.token)
                val stored = mutateVault { it.upsert(StoredAccount(user.id, user.login, target.token)) }
                if (!stored) throw IOException("Could not store credentials.")
                if (epoch != sessionEpoch) return@launch
                // Content fetched with the previous token while verification ran must not survive the switch.
                sessionEpoch++
                detailGeneration++
                linkJob?.cancel()
                listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel(); inboxJob?.cancel()
                profileJob?.cancel(); accountJob?.cancel()
                detailCache.clear(); listCache.clear()
                token = target.token
                api.setCacheScope("acct-${user.id}")
                mutable.update { it.copy(account = user, switching = false, accounts = vault.summaries(),
                    detail = null, detailStack = emptyList(), repos = emptyList(), inbox = emptyList(),
                    inboxFilter = InboxFilter.Unread, inboxBusy = false, inboxNotice = null, inboxExternalUrl = null,
                    page = 1, hasNext = false,
                    loading = false, error = null, offlineNotice = false, profileBusy = false, profileError = null, profileNotice = null) }
                fetchList()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update { it.copy(switching = false,
                    authError = "Could not switch account: " + message(e), accounts = vault.summaries()) }
            }
        }
    }

    /** Removes a saved non-active account; cache is cleared before credentials so failures stay retryable. */
    private suspend fun removeSavedAccount(id: Long): RemovalOutcome = withContext(ioDispatcher) {
        try {
            vaultLock.withLock {
                val departing = vault.accounts.firstOrNull { it.id == id }
                    ?: return@withLock RemovalOutcome(true, vault.active())
                val updated = vault.remove(id)
                val cacheCleared = try {
                    cache?.clearScope("acct-${departing.id}")
                    true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { false }
                if (!cacheCleared) {
                    return@withLock RemovalOutcome(false, null,
                        "Could not clear cached data on this device. Try again or clear app storage.")
                }
                val ok = store.writeVault(updated)
                if (!ok) return@withLock RemovalOutcome(false, null)
                vault = updated
                RemovalOutcome(true, updated.active())
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { RemovalOutcome(false, null) }
    }

    fun removeAccount(id: Long) {
        if (state.value.authenticating || state.value.switching) return
        if (id == vault.activeId) {
            signOut()
            return
        }
        val epoch = sessionEpoch
        accountJob?.cancel()
        accountJob = viewModelScope.launch {
            val outcome = removeSavedAccount(id)
            if (epoch != sessionEpoch) return@launch
            if (outcome.ok) mutable.update { it.copy(accounts = vault.summaries()) }
            else mutable.update { it.copy(authError = outcome.error ?: "Could not delete saved token. Clear app storage or revoke it in GitHub settings.") }
        }
    }

    fun signOut() {
        if (state.value.authenticating || state.value.switching) return
        authJob?.cancel(); listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel()
        inboxJob?.cancel(); linkJob?.cancel()
        profileJob?.cancel(); accountJob?.cancel()
        sessionEpoch++
        token = null
        api.setCacheScope("guest")
        detailCache.clear(); listCache.clear()
        mutable.value = DeckState(destination = Destination.Account, authenticating = true, accounts = state.value.accounts)
        // Block reconnect until deletion completes to avoid a clear/write race.
        authJob = viewModelScope.launch {
            val outcome = removeActiveAccount()
            if (!outcome.ok) {
                mutable.update { it.copy(authenticating = false, authError =
                    outcome.error ?: "Could not delete saved token. Clear app storage or revoke it in GitHub settings.") }
                return@launch
            }
            val next = outcome.next
            if (next != null) {
                token = next.token
                mutable.update { it.copy(accounts = vault.summaries()) }
                authJob = viewModelScope.launch { authenticate(next.token) }
            } else {
                mutable.update { it.copy(authenticating = false, accounts = emptyList()) }
            }
        }
    }

    fun go(destination: Destination) {
        val current = state.value
        if (current.destination == destination && current.detail == null && current.loading) return
        detailGeneration++
        linkJob?.cancel()
        listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); refsJob?.cancel(); selectionJob?.cancel(); cancelPullJobs()
        if (current.destination != Destination.Account) {
            // A list that is still loading (or was cleared for a refresh) must not be cached as empty.
            if (current.loading) listCache.remove(current.destination)
            else listCache[current.destination] = ListSnapshot(current.repos, current.inbox, current.page,
                current.hasNext, current.query, current.sort, current.inboxFilter, current.offlineNotice)
        }
        detailCache.clear()
        val cached = if (destination == Destination.Account) null else listCache[destination]
        mutable.update {
            it.copy(destination = destination, detail = null, detailStack = emptyList(),
                repos = cached?.repos ?: emptyList(),
                inbox = cached?.inbox ?: emptyList(),
                page = cached?.page ?: 1,
                hasNext = cached?.hasNext ?: false,
                query = cached?.query ?: it.query,
                sort = cached?.sort ?: it.sort,
                inboxFilter = cached?.inboxFilter ?: it.inboxFilter,
                offlineNotice = cached?.offlineNotice ?: false,
                loading = false, error = null)
        }
        if (cached == null || destination == Destination.Account) fetchList()
    }

    fun search(query: String) {
        listCache.remove(Destination.Discover)
        detailGeneration++
        linkJob?.cancel()
        selectionJob?.cancel()
        mutable.update { it.copy(query = query.trim(), destination = Destination.Discover, detail = null, detailStack = emptyList()) }
        fetchList()
    }

    fun changeSort(sort: String) {
        listCache.remove(Destination.Discover)
        mutable.update { it.copy(sort = sort) }
        fetchList()
    }

    fun refresh() {
        listCache.remove(state.value.destination)
        fetchList()
    }
    fun loadMore() {
        val s = state.value
        if (s.hasNext && !s.loading) fetchList(append = true)
    }

    private fun fetchList(append: Boolean = false) {
        listJob?.cancel()
        val snapshot = state.value
        val dest = snapshot.destination
        val auth = token
        val epoch = sessionEpoch
        if (dest == Destination.Account || (auth == null && dest != Destination.Discover)) {
            mutable.update { it.copy(loading = false, error = null, hasNext = false) }
            return
        }
        val page = if (append) snapshot.page + 1 else 1
        mutable.update { it.copy(loading = true, error = null,
            offlineNotice = if (append) it.offlineNotice else false,
            repos = if (append) it.repos else emptyList(),
            inbox = if (append) it.inbox else emptyList(),
            page = if (append) it.page else 1,
            hasNext = if (append) it.hasNext else false) }
        listJob = viewModelScope.launch {
            try {
                if (dest == Destination.Inbox) {
                    val data = api.inbox(checkNotNull(auth), page, snapshot.inboxFilter)
                    if (epoch == sessionEpoch && state.value.destination == dest) {
                        mutable.update { it.copy(inbox = (it.inbox + data.items).distinctBy(InboxItem::id),
                            page = page, hasNext = data.hasNext, loading = false,
                            offlineNotice = if (append) (it.offlineNotice || data.fromCache) else data.fromCache) }
                    }
                } else {
                    val data = when (dest) {
                        Destination.Discover -> api.search(snapshot.query.ifBlank { "stars:>5000" }, snapshot.sort, page, auth)
                        Destination.Repositories -> api.myRepos(checkNotNull(auth), page)
                        Destination.Stars -> api.stars(checkNotNull(auth), page)
                        else -> error("Invalid destination")
                    }
                    if (epoch == sessionEpoch && state.value.destination == dest) {
                        mutable.update { it.copy(repos = (it.repos + data.items).distinctBy(Repo::id),
                            page = page, hasNext = data.hasNext, loading = false,
                            offlineNotice = if (append) (it.offlineNotice || data.fromCache) else data.fromCache) }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch && state.value.destination == dest)
                    mutable.update { it.copy(loading = false, error = message(e)) }
            }
        }
    }

    private fun snapshotOf(d: DetailState) = DetailSnapshot(d.path, d.entries, d.file, d.fileText,
        d.work, d.releases, d.page, d.hasNext)

    private fun detailKey(
        d: DetailState,
        tab: DetailTab = d.tab,
        itemState: String = d.itemState,
        path: String = d.path,
        filePath: String = d.file?.path ?: "",
    ): String = "${d.repo.id}|${d.ref ?: ""}|${d.refKind}|${tab.name}|$itemState|$path|$filePath"

    private fun savedSnapshot(d: DetailState) {
        detailCache[detailKey(d)] = snapshotOf(d)
    }

    fun openRepo(repo: Repo) {
        detailGeneration++
        linkJob?.cancel()
        detailJob?.cancel(); starJob?.cancel(); refsJob?.cancel(); selectionJob?.cancel(); cancelPullJobs()
        detailCache.clear()
        mutable.update { it.copy(detail = DetailState(repo), detailStack = emptyList()) }
        loadDetail()
    }

    fun closeRepo() {
        detailGeneration++
        linkJob?.cancel()
        detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel()
        detailCache.clear()
        mutable.update { it.copy(detail = null, detailStack = emptyList()) }
    }

    fun selectDetailTab(tab: DetailTab) {
        val cur = state.value.detail ?: return
        if (cur.starBusy || cur.tab == tab) return
        refsJob?.cancel()
        selectionJob?.cancel()
        cancelPullJobs()
        savedSnapshot(cur)
        val cached = detailCache[detailKey(cur, tab = tab)]
        mutable.update { s -> s.copy(detail = s.detail?.copy(
            tab = tab,
            selectedWork = null, selectedRelease = null, selectionRefreshing = false, comments = emptyList(),
            workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
            pullInfo = null, pullReviews = emptyList(), reviewsPage = 1, reviewsNext = false,
            reviewsLoading = false, reviewComments = emptyList(),
            reviewCommentsPage = 1, reviewCommentsNext = false, reviewCommentsLoading = false,
            timeline = emptyList(), pullContextLoading = false, pullContextError = null,
            pullSection = PullSection.Discussion, pullFiles = emptyList(), pullFilesPage = 1,
            pullFilesNext = false, pullFilesLoading = false, pullFilesError = null,
            writeBusy = false, writeError = null, writeNotice = null, error = null,
            refsOpen = false, refsLoading = false, loading = false,
            path = cached?.path ?: "", entries = cached?.entries ?: emptyList(),
            file = cached?.file, fileText = cached?.fileText,
            work = cached?.work ?: emptyList(), releases = cached?.releases ?: emptyList(),
            page = cached?.page ?: 1, hasNext = cached?.hasNext ?: false,
            linkEntry = false,
        )) }
        if (cached == null) loadDetail()
    }

    fun openRefPicker() {
        mutable.update { s ->
            val cur = s.detail
            if (cur == null) s else s.copy(detail = cur.copy(refsOpen = true, refsError = null))
        }
        val d = state.value.detail ?: return
        if (d.branches.isEmpty() && d.tags.isEmpty() && !d.refsLoading) loadRefs(append = false)
    }

    fun closeRefPicker() {
        mutable.update { s ->
            val cur = s.detail
            if (cur == null) s else s.copy(detail = cur.copy(refsOpen = false))
        }
    }

    fun loadRefs(append: Boolean = false) {
        val d = state.value.detail ?: return
        if (d.refsLoading) return
        val fetchBranches = !append || d.branchesNext
        val fetchTags = !append || d.tagsNext
        if (!fetchBranches && !fetchTags) return
        val auth = token
        val epoch = sessionEpoch
        val repoId = d.repo.id
        val page = if (append) d.refsPage + 1 else 1
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId) s.copy(detail = cur.copy(refsLoading = true, refsError = null)) else s
        }
        refsJob?.cancel()
        refsJob = viewModelScope.launch {
            try {
                val br = if (fetchBranches) api.branches(d.repo, auth, page) else null
                val tg = if (fetchTags) api.tags(d.repo, auth, page) else null
                if (epoch == sessionEpoch && state.value.detail?.repo?.id == repoId) {
                    mutable.update { s ->
                        val cur = s.detail
                        if (cur?.repo?.id == repoId) s.copy(detail = cur.copy(
                            branches = if (br != null) ((if (append) cur.branches else emptyList()) + br.items).distinctBy { it.name } else cur.branches,
                            tags = if (tg != null) ((if (append) cur.tags else emptyList()) + tg.items).distinctBy { it.name } else cur.tags,
                            branchesNext = if (br != null) br.hasNext else cur.branchesNext,
                            tagsNext = if (tg != null) tg.hasNext else cur.tagsNext,
                            refsPage = page,
                            refsLoading = false,
                        )) else s
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch && state.value.detail?.repo?.id == repoId) {
                    mutable.update { s ->
                        val cur = s.detail
                        if (cur?.repo?.id == repoId) s.copy(detail = cur.copy(refsLoading = false, refsError = message(e))) else s
                    }
                }
            }
        }
    }

    fun selectRef(name: String, kind: RefKind) {
        val tab = state.value.detail?.tab
        mutable.update { s ->
            val cur = s.detail
            if (cur == null) s else s.copy(detail = cur.copy(
                ref = name, refKind = kind, refsOpen = false, refsError = null,
                workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
                path = "", file = null, fileText = null, entries = emptyList(),
                readme = null, readmeSha = null, readmePath = null, readmeLoaded = false, readmeError = null,
                error = null, writeError = null, writeNotice = null,
            ))
        }
        if (tab == DetailTab.Code || tab == DetailTab.Overview) loadDetail()
    }

    fun selectWorkState(filter: String) {
        val cur = state.value.detail ?: return
        if (cur.itemState == filter) return
        savedSnapshot(cur)
        val cached = detailCache[detailKey(cur, itemState = filter)]
        selectionJob?.cancel()
        mutable.update { it.copy(detail = it.detail?.copy(itemState = filter,
            work = cached?.work ?: emptyList(), page = cached?.page ?: 1,
            hasNext = cached?.hasNext ?: false, selectedWork = null, selectionRefreshing = false,
            workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
            loading = false, error = null)) }
        if (cached == null) loadDetail()
    }

    fun openEntry(entry: ContentEntry) {
        val cur = state.value.detail ?: return
        if (entry.type != "dir" && entry.type != "file") return
        savedSnapshot(cur)
        val nextPath = if (entry.type == "dir") entry.path else cur.path
        val nextFile = if (entry.type == "file") entry else null
        val cached = detailCache[detailKey(cur, path = nextPath, filePath = nextFile?.path ?: "")]
        mutable.update { it.copy(detail = it.detail?.copy(
            path = nextPath, file = nextFile,
            fileText = cached?.fileText, entries = cached?.entries ?: emptyList(),
            loading = false, error = null, linkEntry = false,
        )) }
        if (cached == null) loadDetail()
    }

    fun back(): Boolean {
        val d = state.value.detail ?: return false
        // A pending in-app link must not open after the user leaves the current view.
        linkJob?.cancel()
        detailGeneration++
        val linkRoot = d.linkEntry
        when {
            !linkRoot && d.selectedWork != null -> {
                commentJob?.cancel()
                writeJob?.cancel()
                selectionJob?.cancel()
                cancelPullJobs()
                mutable.update { it.copy(detail = d.copy(selectedWork = null, selectionRefreshing = false,
                    writeBusy = false,
                    comments = emptyList(), workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
                    commentsLoading = false, commentsPage = 1, commentsNext = false,
                    pullInfo = null, pullReviews = emptyList(), reviewsPage = 1, reviewsNext = false,
                    reviewsLoading = false, reviewComments = emptyList(),
                    reviewCommentsPage = 1, reviewCommentsNext = false, reviewCommentsLoading = false,
                    timeline = emptyList(), pullContextLoading = false, pullContextError = null,
                    pullSection = PullSection.Discussion, pullFiles = emptyList(), pullFilesPage = 1,
                    pullFilesNext = false, pullFilesLoading = false, pullFilesError = null)) }
            }
            !linkRoot && d.selectedRelease != null -> {
                selectionJob?.cancel()
                mutable.update { it.copy(detail = d.copy(selectedRelease = null, selectionRefreshing = false)) }
            }
            !linkRoot && d.file != null -> {
                savedSnapshot(d)
                val cached = detailCache[detailKey(d, filePath = "")]
                mutable.update { it.copy(detail = d.copy(file = null, fileText = cached?.fileText,
                    entries = cached?.entries ?: emptyList(), error = null)) }
                if (cached == null) loadDetail()
            }
            !linkRoot && d.tab == DetailTab.Code && d.path.isNotEmpty() -> {
                savedSnapshot(d)
                val parent = d.path.substringBeforeLast('/', "")
                val cached = detailCache[detailKey(d, path = parent, filePath = "")]
                mutable.update { it.copy(detail = d.copy(path = parent,
                    entries = cached?.entries ?: emptyList(), file = null, fileText = null)) }
                if (cached == null) loadDetail()
            }
            else -> {
                val stack = state.value.detailStack
                if (stack.isNotEmpty()) {
                    detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel()
                    // A snapshot taken while its content was still loading cannot resume on its own.
                    val previous = stack.last()
                    val resumeDetail = previous.loading || previous.writeBusy || previous.starBusy
                    val resumeWork = previous.writeBusy && previous.selectedWork != null
                    val resumeComments = (previous.commentsLoading || previous.writeBusy) &&
                        previous.selectedWork != null
                    val resumePullContext = (previous.pullContextLoading || resumeComments ||
                        previous.pullContextError != null) &&
                        (previous.selectedWork?.let {
                            it.pullRequest != null || previous.tab == DetailTab.Pulls
                        } == true)
                    val resumeRefs = previous.refsLoading
                    val visible = previous.copy(loading = false, starBusy = false, writeBusy = false,
                        writeError = null, writeNotice = null, commentsLoading = false, refsLoading = false,
                        workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
                        reviewCommentsLoading = false, reviewsLoading = false,
                        pullContextLoading = false, pullFilesLoading = false, selectionRefreshing = false,
                        error = null)
                    mutable.update { it.copy(detail = visible, error = null,
                        detailStack = stack.dropLast(1)) }
                    // An interrupted write may or may not have reached the server: re-read instead of replaying.
                    if (resumeDetail) loadDetail()
                    if (resumeWork) previous.selectedWork?.let { refreshSelectedWork(it.number) }
                    if (resumeComments) previous.selectedWork?.let { loadComments(it.number, append = false) }
                    if (resumePullContext) previous.selectedWork?.let { loadPullContext(it, pull = true) }
                    if (resumeRefs) loadRefs()
                } else closeRepo()
            }
        }
        return true
    }

    fun showWork(item: WorkItem) {
        selectionJob?.cancel()
        writeJob?.cancel()
        cancelPullJobs()
        val isPull = item.pullRequest != null || state.value.detail?.tab == DetailTab.Pulls
        mutable.update { it.copy(detail = it.detail?.copy(selectedWork = item, selectionRefreshing = false,
            workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
            comments = emptyList(), commentsPage = 1, commentsNext = false, commentsLoading = false,
            pullInfo = null, pullReviews = emptyList(), reviewsPage = 1, reviewsNext = false,
            reviewsLoading = false, reviewComments = emptyList(),
            reviewCommentsPage = 1, reviewCommentsNext = false, reviewCommentsLoading = false,
            timeline = emptyList(), pullContextLoading = false, pullContextError = null,
            pullSection = PullSection.Discussion, pullFiles = emptyList(), pullFilesPage = 1,
            pullFilesNext = false, pullFilesLoading = false, pullFilesError = null,
            writeBusy = false, writeError = null, writeNotice = null, linkEntry = false)) }
        loadComments(item.number, append = false)
        if (isPull) loadPullContext(item, pull = true)
    }

    fun selectPullSection(section: PullSection) {
        val d = state.value.detail ?: return
        val work = d.selectedWork ?: return
        val repoId = d.repo.id
        val number = work.number
        var changed = false
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                changed = true
                s.copy(detail = cur.copy(pullSection = section, pullFilesError = null))
            } else s
        }
        if (!changed) return
        if (section == PullSection.Files) {
            val cur = state.value.detail ?: return
            if (cur.pullFiles.isEmpty() && !cur.pullFilesLoading && !cur.pullContextLoading) {
                loadPullFiles(append = false)
            }
        }
    }

    fun showRelease(release: Release) {
        selectionJob?.cancel()
        mutable.update { it.copy(detail = it.detail?.copy(selectedRelease = release,
            selectionRefreshing = false, linkEntry = false,
            workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L)) }
    }

    /**
     * Pull-to-refresh for the selected Issue/PR or Release detail. Keeps the existing content
     * visible and reports failures through writeError instead of clearing loaded data.
     */
    fun refreshSelected() {
        val d = state.value.detail ?: return
        if (d.selectionRefreshing) return
        val work = d.selectedWork
        val release = d.selectedRelease
        if (work == null && release == null) return
        val auth = token
        val epoch = sessionEpoch
        val repo = d.repo
        val repoId = repo.id
        val number = work?.number
        val releaseId = release?.id
        val writeGen = writeGeneration
        val pull = work != null && (work.pullRequest != null || d.tab == DetailTab.Pulls)
        val reloadFiles = pull && (d.pullSection == PullSection.Files || d.pullFiles.isNotEmpty())
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number &&
                cur.selectedRelease?.id == releaseId)
                s.copy(detail = cur.copy(selectionRefreshing = true, writeError = null))
            else s
        }
        selectionJob = viewModelScope.launch {
            var refreshError: String? = null
            try {
                if (work != null && number != null) {
                    val fresh = try {
                        api.workItem(repo, number, auth)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        refreshError = message(e)
                        null
                    }
                    if (fresh != null && epoch == sessionEpoch) {
                        mutable.update { s ->
                            val cur = s.detail
                            if (writeGeneration == writeGen &&
                                cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                                val updated = fresh.copy(pullRequest = cur.selectedWork.pullRequest)
                                s.copy(detail = cur.copy(
                                    selectedWork = updated,
                                    workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
                                    work = cur.work.map {
                                        if (it.number == number) it.copy(
                                            title = updated.title,
                                            body = updated.body,
                                            state = updated.state,
                                            pullRequest = updated.pullRequest,
                                            reactions = updated.reactions ?: it.reactions,
                                        ) else it
                                    },
                                ))
                            } else s
                        }
                    }
                    if (epoch != sessionEpoch) return@launch
                    commentJob?.cancel()
                    loadCommentsInternal(number, append = false, expectedWriteGeneration = writeGen)
                    val commentsJob = commentJob
                    val filesJobBefore = pullFilesPageJob
                    var pullJob: Job? = null
                    if (pull) {
                        loadPullContext(work, pull = true, keepExisting = true)
                        pullJob = pullContextJob
                    }
                    commentsJob?.join()
                    pullJob?.join()
                    if (reloadFiles && epoch == sessionEpoch) {
                        val contextStartedFiles = pullFilesPageJob !== filesJobBefore
                        pullFilesPageJob?.join()
                        if (!contextStartedFiles) {
                            val cur = state.value.detail
                            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                                loadPullFiles(append = false)
                                pullFilesPageJob?.join()
                            }
                        }
                    }
                    if (pull) {
                        val cur = state.value.detail
                        if (cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                            refreshError = refreshError ?: cur.pullContextError
                        }
                    }
                } else if (release != null && releaseId != null) {
                    val fresh = try {
                        api.release(repo, releaseId, auth)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        refreshError = message(e)
                        null
                    }
                    if (fresh != null && epoch == sessionEpoch) {
                        mutable.update { s ->
                            val cur = s.detail
                            if (writeGeneration == writeGen &&
                                cur?.repo?.id == repoId && cur.selectedRelease?.id == releaseId) {
                                s.copy(detail = cur.copy(
                                    selectedRelease = fresh,
                                    releases = cur.releases.map { if (it.id == releaseId) fresh else it },
                                ))
                            } else s
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refreshError = message(e)
            }
            if (epoch == sessionEpoch) {
                mutable.update { s ->
                    val cur = s.detail ?: return@update s
                    val matches = cur.repo.id == repoId && if (number != null) {
                        cur.selectedWork?.number == number
                    } else {
                        cur.selectedRelease?.id == releaseId
                    }
                    if (!matches) return@update s
                    s.copy(detail = cur.copy(
                        selectionRefreshing = false,
                        writeError = refreshError ?: cur.writeError,
                    ))
                }
            }
        }
    }

    fun refreshDetail() {
        state.value.detail?.let { detailCache.remove(detailKey(it)) }
        loadDetail()
    }
    fun loadMoreDetail() {
        val d = state.value.detail ?: return
        if (d.hasNext && !d.loading) loadDetail(append = true)
    }

    private fun loadDetail(append: Boolean = false) {
        detailJob?.cancel()
        val d = state.value.detail ?: return
        val auth = token
        val epoch = sessionEpoch
        val page = if (append) d.page + 1 else 1
        mutable.update { it.copy(detail = it.detail?.copy(loading = true, error = null,
            page = if (append) d.page else 1)) }
        detailJob = viewModelScope.launch {
            try {
                val transform: (DetailState) -> DetailState = when (d.tab) {
                    DetailTab.Overview -> {
                        val fresh = api.repo(d.repo.owner.login, d.repo.name, auth)
                        var readmeError: String? = null
                        var readmeEntry: ContentEntry? = null
                        val readme = try {
                            readmeEntry = api.readmeEntry(fresh, auth, d.ref)
                            readmeEntry?.let { GitHubApi.decodeText(it) }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { readmeError = message(e); null }
                        val star = if (auth != null) {
                            try { api.starred(fresh, auth) }
                            catch (e: CancellationException) { throw e }
                            catch (_: IOException) { null }
                        } else null;
                        { value: DetailState -> value.copy(repo = fresh, readme = readme,
                            readmeSha = readmeEntry?.sha, readmePath = readmeEntry?.path,
                            readmeLoaded = true, readmeError = readmeError, starred = star) }
                    }
                    DetailTab.Code -> {
                        val file = d.file
                        if (file != null) {
                            val fetched = api.fileEntry(d.repo, file, auth, d.ref)
                            val content = GitHubApi.decodeText(fetched);
                            { value: DetailState -> value.copy(file = fetched, fileText = content) }
                        } else {
                            val entries = api.contents(d.repo, d.path, auth, d.ref)
                                .sortedWith(compareBy<ContentEntry> { it.type != "dir" }.thenBy { it.name.lowercase() });
                            { value: DetailState -> value.copy(entries = entries) }
                        }
                    }
                    DetailTab.Issues, DetailTab.Pulls -> {
                        val r = api.work(d.repo, d.tab == DetailTab.Pulls, d.itemState, auth, page);
                        { value: DetailState -> value.copy(work = ((if (append) value.work else emptyList()) +
                            r.items).distinctBy(WorkItem::id), hasNext = r.hasNext, page = page) }
                    }
                    DetailTab.Releases -> {
                        val r = api.releases(d.repo, auth, page);
                        { value: DetailState -> value.copy(releases = ((if (append) value.releases else emptyList()) +
                            r.items).distinctBy(Release::id), hasNext = r.hasNext, page = page) }
                    }
                }
                if (epoch == sessionEpoch && state.value.detail?.repo?.id == d.repo.id) {
                    mutable.update { s -> s.copy(detail = s.detail?.let(transform)?.copy(loading = false)) }
                    state.value.detail?.takeIf { it.repo.id == d.repo.id && it.tab == d.tab }?.let { savedSnapshot(it) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch && state.value.detail?.repo?.id == d.repo.id)
                    mutable.update { it.copy(detail = it.detail?.copy(loading = false, error = message(e))) }
            }
        }
    }

    fun toggleStar() {
        val auth = token ?: return
        val d = state.value.detail ?: return
        val current = d.starred ?: return
        if (d.starBusy) return
        val epoch = sessionEpoch
        mutable.update { it.copy(detail = it.detail?.copy(starBusy = true, error = null)) }
        starJob = viewModelScope.launch {
            try {
                api.setStar(d.repo, auth, !current)
                // Confirm server state; no optimistic success on a failed or ambiguous request.
                val verified = api.starred(d.repo, auth)
                if (epoch == sessionEpoch && state.value.detail?.repo?.id == d.repo.id)
                    mutable.update { it.copy(detail = it.detail?.copy(starred = verified, starBusy = false)) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch && state.value.detail?.repo?.id == d.repo.id)
                    mutable.update { it.copy(detail = it.detail?.copy(starBusy = false,
                        starred = null, error = message(e) + " Refresh to verify star state.")) }
            }
        }
    }

    // ---- Editing & comments ----

    /** Test hook: true once the last write job has completed; a cancelled job reports completed only after it finishes unwinding. */
    internal fun writeJobFinished(): Boolean = writeJob?.isCompleted ?: true

    internal fun pullFilesJobFinished(): Boolean = pullFilesPageJob?.isCompleted ?: true

    private fun launchWrite(notice: String, block: suspend (Repo, String) -> Unit) {
        val auth = token ?: return
        val d = state.value.detail ?: return
        if (d.writeBusy) return
        val epoch = sessionEpoch
        val repoId = d.repo.id
        val expectedRef = d.ref
        val expectedKind = d.refKind
        mutable.update { it.copy(detail = it.detail?.copy(writeBusy = true, writeError = null, writeNotice = null)) }
        writeJob = viewModelScope.launch {
            try {
                block(d.repo, auth)
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id != repoId) return@update s
                    val sameRef = cur.ref == expectedRef && cur.refKind == expectedKind
                    s.copy(detail = cur.copy(
                        writeBusy = false,
                        writeNotice = if (sameRef) notice else cur.writeNotice,
                    ))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id != repoId) return@update s
                    val sameRef = cur.ref == expectedRef && cur.refKind == expectedKind
                    s.copy(detail = cur.copy(
                        writeBusy = false,
                        writeError = if (sameRef) message(e) else cur.writeError,
                    ))
                }
            }
        }
    }

    private fun applyWorkUpdate(repoId: Long, updated: WorkItem) {
        writeGeneration++
        mutable.update { s ->
            val cur = s.detail ?: return@update s
            if (cur.repo.id != repoId) return@update s
            val selected = if (cur.selectedWork?.number == updated.number) {
                updated.copy(pullRequest = cur.selectedWork.pullRequest,
                    reactions = updated.reactions ?: cur.selectedWork.reactions)
            } else cur.selectedWork
            s.copy(detail = cur.copy(
                selectedWork = selected,
                work = cur.work.map {
                    if (it.number == updated.number) it.copy(title = updated.title, body = updated.body, state = updated.state,
                        reactions = updated.reactions ?: it.reactions) else it
                },
            ))
        }
    }

    fun editWork(number: Int, pull: Boolean, title: String, body: String) {
        launchWrite("Updated #$number") { repo, auth ->
            val updated = api.updateWork(repo, pull, number, auth, title = title, body = body)
            applyWorkUpdate(repo.id, updated)
            if (pull) reloadPullContextAfterWrite(repo.id, number)
        }
    }

    fun setWorkState(number: Int, pull: Boolean, state: String) {
        val notice = if (state == "closed") "Closed #$number" else "Reopened #$number"
        launchWrite(notice) { repo, auth ->
            val updated = api.updateWork(repo, pull, number, auth, state = state)
            applyWorkUpdate(repo.id, updated)
            if (pull) reloadPullContextAfterWrite(repo.id, number)
        }
    }

    /** Re-reads a selected issue/PR after an interrupted write; the write itself is never replayed. */
    private fun refreshSelectedWork(number: Int) {
        val auth = token
        val d = state.value.detail ?: return
        val epoch = sessionEpoch
        writeJob?.cancel()
        writeJob = viewModelScope.launch {
            try {
                val fresh = api.workItem(d.repo, number, auth)
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == d.repo.id && cur.selectedWork?.number == number)
                        s.copy(detail = cur.copy(selectedWork = fresh.copy(pullRequest = cur.selectedWork.pullRequest)))
                    else s
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
    }

    fun loadComments(number: Int, append: Boolean = false) {
        loadCommentsInternal(number, append, expectedWriteGeneration = null)
    }

    private fun loadCommentsInternal(number: Int, append: Boolean, expectedWriteGeneration: Long?) {
        val d = state.value.detail ?: return
        if (d.commentsLoading && append) return
        val auth = token
        val epoch = sessionEpoch
        val repoId = d.repo.id
        val repo = d.repo
        val page = if (append) d.commentsPage + 1 else 1
        commentJob?.cancel()
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                s.copy(detail = cur.copy(commentsLoading = true))
            else s
        }
        commentJob = viewModelScope.launch {
            try {
                val r = api.comments(repo, number, auth, page)
                if (epoch == sessionEpoch && coroutineContext[Job] === commentJob) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id != repoId || cur.selectedWork?.number != number) return@update s
                    if (expectedWriteGeneration != null && writeGeneration != expectedWriteGeneration) {
                        s.copy(detail = cur.copy(commentsLoading = false))
                    } else {
                        s.copy(detail = cur.copy(
                            comments = ((if (append) cur.comments else emptyList()) + r.items).distinctBy(WorkComment::id),
                            commentsLoading = false, commentsPage = page, commentsNext = r.hasNext,
                        ))
                    }
                }
            } catch (e: CancellationException) {
                if (epoch == sessionEpoch && coroutineContext[Job] === commentJob) {
                    mutable.update { s ->
                        val cur = s.detail
                        if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                            s.copy(detail = cur.copy(commentsLoading = false))
                        else s
                    }
                }
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch && coroutineContext[Job] === commentJob) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id != repoId || cur.selectedWork?.number != number) return@update s
                    if (expectedWriteGeneration != null && writeGeneration != expectedWriteGeneration) {
                        s.copy(detail = cur.copy(commentsLoading = false))
                    } else {
                        s.copy(detail = cur.copy(commentsLoading = false, writeError = message(e)))
                    }
                }
            }
        }
    }

    private suspend fun <T> captureContext(block: suspend () -> T): Pair<T?, String?> =
        try {
            block() to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null to message(e)
        }

    private fun applyReviewCommentReactionOverrides(
        items: List<PullReviewComment>,
        overrides: Map<Long, Pair<Long, ReactionSummary?>>,
        fetchGeneration: Long,
    ): Pair<List<PullReviewComment>, Map<Long, Pair<Long, ReactionSummary?>>> {
        val reconciled = items.map { item ->
            val override = overrides[item.id]?.takeIf { it.first > fetchGeneration }
            if (override != null) item.copy(reactions = override.second) else item
        }
        val remaining = overrides.filterValues { it.first > fetchGeneration }
        return reconciled to remaining
    }

    private fun applyReviewCommentReplyOverrides(
        items: List<PullReviewComment>,
        overrides: Map<Long, Pair<Long, PullReviewComment>>,
        fetchGeneration: Long,
    ): Pair<List<PullReviewComment>, Map<Long, Pair<Long, PullReviewComment>>> {
        val active = overrides.filterValues { it.first > fetchGeneration }
        val reconciled = items.map { item ->
            active[item.id]?.second ?: item
        }
        val presentIds = reconciled.mapTo(HashSet()) { it.id }
        val appended = active.entries
            .filter { it.key !in presentIds }
            .sortedBy { it.key }
            .map { it.value.second }
        return (reconciled + appended) to active
    }

    private fun applyReviewOverrides(
        items: List<PullReview>,
        overrides: Map<Long, Pair<Long, PullReview>>,
        fetchGeneration: Long,
    ): Pair<List<PullReview>, Map<Long, Pair<Long, PullReview>>> {
        val active = overrides.filterValues { it.first > fetchGeneration }
        val reconciled = items.map { item -> active[item.id]?.second ?: item }
        val presentIds = reconciled.mapTo(HashSet()) { it.id }
        val appended = active.entries
            .filter { it.key !in presentIds }
            .sortedBy { it.key }
            .map { it.value.second }
        return (reconciled + appended) to active
    }

    /** Loads PR metadata, reviews, inline review comments and the first timeline page independently. */
    private fun loadPullContext(
        work: WorkItem,
        pull: Boolean = work.pullRequest != null,
        keepExisting: Boolean = false,
    ) {
        if (!pull) return
        val d = state.value.detail ?: return
        val auth = token
        val epoch = sessionEpoch
        val repoId = d.repo.id
        val repo = d.repo
        val number = work.number
        cancelPullJobs()
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                s.copy(detail = if (keepExisting) cur.copy(
                    pullContextLoading = true, pullContextError = null,
                ) else cur.copy(
                    pullContextLoading = true, pullContextError = null,
                    pullInfo = null, pullReviews = emptyList(), reviewsPage = 1, reviewsNext = false,
                    reviewsLoading = false, reviewComments = emptyList(),
                    reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
                    reviewCommentsPage = 1, reviewCommentsNext = false, reviewCommentsLoading = false,
                    timeline = emptyList(),
                    pullSection = PullSection.Discussion, pullFiles = emptyList(), pullFilesPage = 1,
                    pullFilesNext = false, pullFilesLoading = false, pullFilesError = null,
                )) else s
        }
        val genAtStart = writeGeneration
        pullContextJob = viewModelScope.launch {
            try {
                // The pull request list payload has no reactions summary; the issue payload does.
                val (info, reviews, comments, events, issueDetail) = supervisorScope {
                    val infoDeferred = async { captureContext { api.pull(repo, number, auth) } }
                    val reviewsDeferred = async { captureContext { api.pullReviews(repo, number, auth, 1) } }
                    val commentsDeferred = async { captureContext { api.pullReviewComments(repo, number, auth, 1) } }
                    val timelineDeferred = async { captureContext { api.timeline(repo, number, auth) } }
                    val detailDeferred = if (keepExisting) null else async { captureContext { api.workItem(repo, number, auth) } }
                    Quint(
                        infoDeferred.await(), reviewsDeferred.await(),
                        commentsDeferred.await(), timelineDeferred.await(), detailDeferred?.await(),
                    )
                }
                val firstError = listOf(info.second, reviews.second, comments.second, events.second)
                    .firstOrNull { it != null }
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    val freshInfo = info.first
                    val freshReviews = reviews.first
                    val freshComments = comments.first
                    val freshTimeline = events.first
                    val freshDetail = issueDetail?.first
                        ?.takeIf { writeGeneration == genAtStart && !keepExisting }
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                        val selected = cur.selectedWork
                        val updatedSelected = if (freshDetail != null && selected != null)
                            selected.copy(reactions = freshDetail.reactions ?: selected.reactions) else selected
                        val reconciledComments = freshComments?.let {
                            val (withReplies, remainingReplies) =
                                applyReviewCommentReplyOverrides(it.items, cur.reviewReplyOverrides, genAtStart)
                            val (withReactions, remainingReactions) =
                                applyReviewCommentReactionOverrides(withReplies, cur.reviewCommentReactionOverrides, genAtStart)
                            Triple(withReactions, remainingReactions, remainingReplies)
                        }
                        val reconciledReviews = freshReviews?.let {
                            applyReviewOverrides(it.items, cur.reviewSubmitOverrides, genAtStart)
                        } ?: applyReviewOverrides(cur.pullReviews, cur.reviewSubmitOverrides, genAtStart)
                        s.copy(detail = cur.copy(
                        selectedWork = updatedSelected,
                        work = if (freshDetail == null) cur.work else cur.work.map {
                            if (it.number == number) it.copy(reactions = freshDetail.reactions ?: it.reactions) else it
                        },
                        pullInfo = freshInfo ?: if (keepExisting) cur.pullInfo else null,
                        pullReviews = reconciledReviews.first,
                        reviewSubmitOverrides = reconciledReviews.second,
                        reviewsPage = if (freshReviews != null) 1 else if (keepExisting) cur.reviewsPage else 1,
                        reviewsNext = if (freshReviews != null) freshReviews.hasNext else if (keepExisting) cur.reviewsNext else false,
                        reviewsLoading = false,
                        reviewComments = reconciledComments?.first
                            ?: if (keepExisting) cur.reviewComments else emptyList(),
                        reviewCommentsPage = if (freshComments != null) 1 else if (keepExisting) cur.reviewCommentsPage else 1,
                        reviewCommentsNext = if (freshComments != null) freshComments.hasNext else if (keepExisting) cur.reviewCommentsNext else false,
                        reviewCommentsLoading = false,
                        reviewCommentReactionOverrides = reconciledComments?.second
                            ?: cur.reviewCommentReactionOverrides,
                        reviewReplyOverrides = reconciledComments?.third
                            ?: cur.reviewReplyOverrides,
                        timeline = freshTimeline ?: if (keepExisting) cur.timeline else emptyList(),
                        pullContextLoading = false,
                        pullContextError = firstError,
                    ))
                    } else s
                }
                if (epoch == sessionEpoch) {
                    val after = state.value.detail
                    if (after?.repo?.id == repoId && after.selectedWork?.number == number &&
                        after.pullSection == PullSection.Files && after.pullFiles.isEmpty() &&
                        !after.pullFilesLoading && !after.pullContextLoading) {
                        loadPullFiles(append = false)
                    }
                }
            } catch (e: CancellationException) {
                if (epoch == sessionEpoch && coroutineContext[Job] === pullContextJob) {
                    mutable.update { s ->
                        val cur = s.detail
                        if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                            s.copy(detail = cur.copy(pullContextLoading = false))
                        else s
                    }
                }
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                        s.copy(detail = cur.copy(pullContextLoading = false, pullContextError = message(e)))
                    else s
                }
            }
        }
    }

    private data class Quint<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)

    private fun cancelPullJobs() {
        pullContextJob?.cancel()
        reviewsPageJob?.cancel()
        reviewCommentsPageJob?.cancel()
        pullFilesPageJob?.cancel()
    }

    /** Reloads PR context after a write changed the selected pull request (state, title or body). */
    private fun reloadPullContextAfterWrite(repoId: Long, number: Int) {
        val d = state.value.detail ?: return
        val selected = d.selectedWork ?: return
        if (d.repo.id != repoId || selected.number != number) return
        if (selected.pullRequest == null && d.tab != DetailTab.Pulls) return
        loadPullContext(selected, pull = true)
    }

    fun loadReviews(append: Boolean = false) {
        val d = state.value.detail ?: return
        val work = d.selectedWork ?: return
        if (work.pullRequest == null && d.tab != DetailTab.Pulls) return
        if (d.pullContextLoading || d.reviewsLoading) return
        if (append && !d.reviewsNext) return
        val auth = token
        val epoch = sessionEpoch
        val repoId = d.repo.id
        val number = work.number
        val page = if (append) d.reviewsPage + 1 else 1
        val genAtStart = writeGeneration
        reviewsPageJob?.cancel()
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                s.copy(detail = cur.copy(reviewsLoading = true))
            else s
        }
        reviewsPageJob = viewModelScope.launch {
            try {
                val r = api.pullReviews(d.repo, number, auth, page)
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                        val combined = ((if (append) cur.pullReviews else emptyList()) + r.items)
                            .distinctBy(PullReview::id)
                        val (reconciled, remainingOverrides) =
                            applyReviewOverrides(combined, cur.reviewSubmitOverrides, genAtStart)
                        s.copy(detail = cur.copy(
                            pullReviews = reconciled,
                            reviewsLoading = false,
                            reviewsPage = page,
                            reviewsNext = r.hasNext,
                            reviewSubmitOverrides = remainingOverrides,
                        ))
                    } else s
                }
            } catch (e: CancellationException) {
                if (epoch == sessionEpoch && coroutineContext[Job] === reviewsPageJob) {
                    mutable.update { s ->
                        val cur = s.detail
                        if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                            s.copy(detail = cur.copy(reviewsLoading = false))
                        else s
                    }
                }
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                        s.copy(detail = cur.copy(
                            reviewsLoading = false,
                            pullContextError = cur.pullContextError ?: message(e),
                        ))
                    else s
                }
            }
        }
    }

    fun loadReviewComments(append: Boolean = false) {
        val d = state.value.detail ?: return
        val work = d.selectedWork ?: return
        if (work.pullRequest == null && d.tab != DetailTab.Pulls) return
        if (d.pullContextLoading || d.reviewCommentsLoading) return
        if (append && !d.reviewCommentsNext) return
        val auth = token
        val epoch = sessionEpoch
        val repoId = d.repo.id
        val number = work.number
        val page = if (append) d.reviewCommentsPage + 1 else 1
        val genAtStart = writeGeneration
        reviewCommentsPageJob?.cancel()
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                s.copy(detail = cur.copy(reviewCommentsLoading = true))
            else s
        }
        reviewCommentsPageJob = viewModelScope.launch {
            try {
                val r = api.pullReviewComments(d.repo, number, auth, page)
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                        val combined = ((if (append) cur.reviewComments else emptyList()) + r.items)
                            .distinctBy(PullReviewComment::id)
                        val (withReplies, remainingReplyOverrides) = applyReviewCommentReplyOverrides(
                            combined, cur.reviewReplyOverrides, genAtStart,
                        )
                        val (reconciledItems, remainingOverrides) = applyReviewCommentReactionOverrides(
                            withReplies, cur.reviewCommentReactionOverrides, genAtStart,
                        )
                        s.copy(detail = cur.copy(
                            reviewComments = reconciledItems,
                            reviewCommentsLoading = false,
                            reviewCommentsPage = page,
                            reviewCommentsNext = r.hasNext,
                            reviewCommentReactionOverrides = remainingOverrides,
                            reviewReplyOverrides = remainingReplyOverrides,
                        ))
                    } else s
                }
            } catch (e: CancellationException) {
                if (epoch == sessionEpoch && coroutineContext[Job] === reviewCommentsPageJob) {
                    mutable.update { s ->
                        val cur = s.detail
                        if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                            s.copy(detail = cur.copy(reviewCommentsLoading = false))
                        else s
                    }
                }
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                        s.copy(detail = cur.copy(
                            reviewCommentsLoading = false,
                            pullContextError = cur.pullContextError ?: message(e),
                        ))
                    else s
                }
            }
        }
    }

    fun loadPullFiles(append: Boolean = false) {
        val d = state.value.detail ?: return
        val work = d.selectedWork ?: return
        if (work.pullRequest == null && d.tab != DetailTab.Pulls) return
        if (d.pullContextLoading || d.pullFilesLoading) return
        if (append && !d.pullFilesNext) return
        val auth = token
        val epoch = sessionEpoch
        val repoId = d.repo.id
        val repo = d.repo
        val number = work.number
        val page = if (append) d.pullFilesPage + 1 else 1
        pullFilesPageJob?.cancel()
        mutable.update { s ->
            val cur = s.detail
            if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                s.copy(detail = cur.copy(pullFilesLoading = true, pullFilesError = null))
            else s
        }
        pullFilesPageJob = viewModelScope.launch {
            try {
                val r = api.pullFiles(repo, number, auth, page)
                if (epoch == sessionEpoch && coroutineContext[Job] === pullFilesPageJob) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number) {
                        val merged = LinkedHashMap<String, PullFile>()
                        (if (append) cur.pullFiles else emptyList()).forEach { merged[it.filename] = it }
                        r.items.forEach { merged[it.filename] = it }
                        s.copy(detail = cur.copy(
                            pullFiles = merged.values.toList(),
                            pullFilesLoading = false,
                            pullFilesPage = page,
                            pullFilesNext = r.hasNext,
                        ))
                    } else s
                }
            } catch (e: CancellationException) {
                if (epoch == sessionEpoch && coroutineContext[Job] === pullFilesPageJob) {
                    mutable.update { s ->
                        val cur = s.detail
                        if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                            s.copy(detail = cur.copy(pullFilesLoading = false))
                        else s
                    }
                }
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch && coroutineContext[Job] === pullFilesPageJob) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repoId && cur.selectedWork?.number == number)
                        s.copy(detail = cur.copy(
                            pullFilesLoading = false,
                            pullFilesError = message(e),
                        ))
                    else s
                }
            }
        }
    }

    fun postComment(number: Int, body: String) {
        if (body.isBlank()) return
        launchWrite("Comment posted") { repo, auth ->
            val c = api.createComment(repo, number, auth, body)
            writeGeneration++
            mutable.update { s ->
                val cur = s.detail
                if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(
                    comments = if (cur.comments.any { it.id == c.id })
                        cur.comments.map { if (it.id == c.id) c else it }
                    else cur.comments + c,
                )) else s
            }
        }
    }

    fun replyToReviewComment(number: Int, commentId: Long, body: String) {
        if (body.isBlank() || number <= 0 || commentId <= 0) return
        // GitHub only accepts top-level review comment ids on the replies endpoint.
        val targetCommentId = state.value.detail?.reviewComments
            ?.firstOrNull { it.id == commentId }?.inReplyToId ?: commentId
        val gen = detailGeneration
        launchWrite("Reply posted") { repo, auth ->
            val reply = api.replyToPullReviewComment(repo, number, targetCommentId, auth, body)
            writeGeneration++
            val confirmedGen = writeGeneration
            mutable.update { s ->
                val cur = s.detail
                if (gen == detailGeneration && cur?.repo?.id == repo.id &&
                    cur.selectedWork?.number == number) s.copy(detail = cur.copy(
                    reviewComments = if (cur.reviewComments.any { it.id == reply.id })
                        cur.reviewComments.map { if (it.id == reply.id) reply else it }
                    else cur.reviewComments + reply,
                    reviewReplyOverrides = cur.reviewReplyOverrides +
                        (reply.id to (confirmedGen to reply)),
                    replyPostedCommentId = commentId,
                    replyPostedSeq = confirmedGen,
                )) else s
            }
        }
    }

    fun submitReview(number: Int, event: String, body: String) {
        if (number <= 0 || !validReviewEvent(event)) return
        if (event != "APPROVE" && body.isBlank()) return
        if (body.length > 65536) return
        val gen = detailGeneration
        launchWrite("Review submitted") { repo, auth ->
            val review = api.submitPullReview(repo, number, auth, event, body)
            writeGeneration++
            val confirmedGen = writeGeneration
            mutable.update { s ->
                val cur = s.detail
                if (gen == detailGeneration && cur?.repo?.id == repo.id &&
                    cur.selectedWork?.number == number) s.copy(detail = cur.copy(
                    pullReviews = if (cur.pullReviews.any { it.id == review.id })
                        cur.pullReviews.map { if (it.id == review.id) review else it }
                    else cur.pullReviews + review,
                    reviewSubmitOverrides = cur.reviewSubmitOverrides +
                        (review.id to (confirmedGen to review)),
                    reviewPostedSeq = confirmedGen,
                )) else s
            }
        }
    }

    fun editComment(number: Int, commentId: Long, body: String) {
        if (body.isBlank()) return
        launchWrite("Comment updated") { repo, auth ->
            val updated = api.updateComment(repo, commentId, auth, body)
            writeGeneration++
            mutable.update { s ->
                val cur = s.detail
                if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(
                    comments = cur.comments.map { if (it.id == commentId) it.copy(body = updated.body) else it },
                )) else s
            }
        }
    }

    fun deleteComment(number: Int, commentId: Long) {
        launchWrite("Comment deleted") { repo, auth ->
            api.deleteComment(repo, commentId, auth)
            writeGeneration++
            mutable.update { s ->
                val cur = s.detail
                if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(
                    comments = cur.comments.filterNot { it.id == commentId },
                )) else s
            }
        }
    }

    private suspend fun findViewerReactions(
        login: String,
        content: String,
        fetchPage: suspend (Int) -> Page<Reaction>,
    ): Pair<Set<String>, Long?> {
        val mineContents = mutableSetOf<String>()
        var existingId: Long? = null
        var complete = true
        for (page in 1..MAX_REACTION_PAGES) {
            val result = fetchPage(page)
            for (reaction in result.items) {
                if (reaction.user?.login == login) {
                    mineContents += reaction.content
                    if (existingId == null && reaction.content == content) existingId = reaction.id
                }
            }
            if (!result.hasNext) break
            if (page == MAX_REACTION_PAGES) complete = false
        }
        if (!complete && existingId == null)
            throw IOException("Too many reactions on this item to update safely.")
        return mineContents to existingId
    }

    fun toggleReaction(number: Int, commentId: Long?, content: String) {
        if (!validReactionContent(content)) return
        if (token == null) return
        val login = state.value.account?.login ?: return
        val d = state.value.detail ?: return
        if (d.writeBusy) return
        val cid = commentId
        launchWrite("Reaction updated") { repo, auth ->
            val (mineContents, existingId) = findViewerReactions(login, content) { page ->
                if (cid == null) {
                    api.issueReactions(repo, number, auth, page)
                } else {
                    api.commentReactions(repo, cid, auth, page)
                }
            }
            val id = existingId
            val removing = id != null
            if (id != null) {
                if (cid == null) api.removeIssueReaction(repo, number, id, auth)
                else api.removeCommentReaction(repo, cid, id, auth)
            } else {
                if (cid == null) api.addIssueReaction(repo, number, auth, content)
                else api.addCommentReaction(repo, cid, auth, content)
            }
            writeGeneration++
            val mine = toggleMine(mineContents, content, !removing)
            if (cid == null) {
                val updated = api.workItem(repo, number, auth)
                applyWorkUpdate(repo.id, updated)
                mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repo.id && cur.selectedWork?.number == number)
                        s.copy(detail = cur.copy(workReactionsMine = mine))
                    else s
                }
            } else {
                val updated = api.comment(repo, cid, auth)
                mutable.update { s ->
                    val cur = s.detail
                    if (cur?.repo?.id == repo.id && cur.selectedWork?.number == number)
                        s.copy(detail = cur.copy(
                            comments = cur.comments.map { if (it.id == cid) it.copy(reactions = updated.reactions) else it },
                            commentReactionsMine = cur.commentReactionsMine + (cid to mine),
                        ))
                    else s
                }
            }
        }
    }

    fun toggleReviewCommentReaction(commentId: Long, content: String) {
        if (!validReactionContent(content)) return
        if (token == null) return
        val login = state.value.account?.login ?: return
        val d = state.value.detail ?: return
        if (d.reviewComments.none { it.id == commentId }) return
        if (d.writeBusy) return
        val number = d.selectedWork?.number
        val gen = detailGeneration
        launchWrite("Reaction updated") { repo, auth ->
            val (mineContents, existingId) = findViewerReactions(login, content) { page ->
                api.pullReviewCommentReactions(repo, commentId, auth, page)
            }
            val removing = existingId != null
            if (existingId != null) {
                api.removePullReviewCommentReaction(repo, commentId, existingId, auth)
            } else {
                api.addPullReviewCommentReaction(repo, commentId, auth, content)
            }
            // Supersede fetches that started before the mutation.
            writeGeneration++
            val mine = toggleMine(mineContents, content, !removing)
            val updated = api.pullReviewComment(repo, commentId, auth)
            val current = state.value.detail
            if (gen != detailGeneration || current?.repo?.id != repo.id ||
                current.selectedWork?.number != number) throw CancellationException()
            // Advance only after the confirmation GET and validation so fetches started while the
            // confirmation was pending captured an older generation and keep the confirmed override.
            writeGeneration++
            val confirmedGen = writeGeneration
            mutable.update { s ->
                val cur = s.detail
                if (gen == detailGeneration && cur?.repo?.id == repo.id && cur.selectedWork?.number == number)
                    s.copy(detail = cur.copy(
                        reviewComments = cur.reviewComments.map {
                            if (it.id == commentId) it.copy(reactions = updated.reactions) else it
                        },
                        reviewCommentReactionsMine = cur.reviewCommentReactionsMine + (commentId to mine),
                        reviewCommentReactionOverrides = cur.reviewCommentReactionOverrides +
                            (commentId to (confirmedGen to updated.reactions)),
                    ))
                else s
            }
        }
    }

    fun saveReadme(content: String, message: String) {
        val d = state.value.detail ?: return
        if (d.editingDisabled) return
        val sha = d.readmeSha ?: return
        val path = d.readmePath ?: "README.md"
        val branch = if (d.refKind == RefKind.Branch) d.ref else null
        val savedRef = d.ref
        val savedKind = d.refKind
        launchWrite("README updated") { repo, auth ->
            api.updateFile(repo, path, sha, content, message, auth, branch = branch)
            val fresh = api.readmeEntry(repo, auth, d.ref)
            val text = fresh?.let { GitHubApi.decodeText(it) }
            mutable.update { s ->
                val cur = s.detail
                if (cur?.repo?.id == repo.id && cur.ref == savedRef && cur.refKind == savedKind) s.copy(detail = cur.copy(
                    readme = text, readmeSha = fresh?.sha, readmePath = fresh?.path, readmeError = null,
                )) else s
            }
        }
    }

    fun saveFile(content: String, message: String) {
        val d = state.value.detail ?: return
        if (d.editingDisabled) return
        val entry = d.file ?: return
        val sha = entry.sha ?: return
        val branch = if (d.refKind == RefKind.Branch) d.ref else null
        val savedRef = d.ref
        val savedKind = d.refKind
        launchWrite("File updated") { repo, auth ->
            api.updateFile(repo, entry.path, sha, content, message, auth, branch = branch)
            val fresh = api.fileEntry(repo, entry, auth, d.ref)
            val text = GitHubApi.decodeText(fresh)
            mutable.update { s ->
                val cur = s.detail
                if (cur?.repo?.id == repo.id && cur.ref == savedRef && cur.refKind == savedKind && cur.file?.path == entry.path) s.copy(detail = cur.copy(
                    file = fresh, fileText = text,
                )) else s
            }
        }
    }

    // ---- Profile editing ----

    fun saveProfile(name: String, bio: String, company: String, location: String, blog: String) {
        val auth = token ?: return
        if (state.value.profileBusy || state.value.authenticating || state.value.switching) return
        val epoch = sessionEpoch
        val previousLogin = state.value.account?.login
        mutable.update { it.copy(profileBusy = true, profileError = null, profileNotice = null) }
        profileJob = viewModelScope.launch {
            try {
                val updated = api.updateProfile(auth, name.trim(), bio.trim(), company.trim(), location.trim(), blog.trim())
                if (epoch != sessionEpoch) return@launch
                if (updated.login != previousLogin) {
                    mutateVault { it.rename(updated.id, updated.login) }
                }
                if (epoch == sessionEpoch) mutable.update {
                    it.copy(account = updated, profileBusy = false, profileNotice = "Profile updated",
                        accounts = vault.summaries())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update {
                    it.copy(profileBusy = false, profileError = message(e))
                }
            }
        }
    }

    // ---- Inbox management ----

    fun setInboxFilter(filter: InboxFilter) {
        if (state.value.inboxFilter == filter) return
        listCache.remove(Destination.Inbox)
        mutable.update {
            it.copy(inboxFilter = filter, inbox = emptyList(), page = 1, hasNext = false,
                error = null, inboxNotice = null, inboxExternalUrl = null)
        }
        fetchList()
    }

    fun clearInboxNotice() {
        mutable.update { it.copy(inboxNotice = null, inboxExternalUrl = null) }
    }

    private fun inboxErrorMessage(e: Exception): String =
        if (e is GitHubException) {
            NotificationRoutes.notificationPermissionMessage(e.status, e.userMessage) ?: message(e)
        } else message(e)

    /** Drops the cached inbox after a server-side change and reflects it in the current list. */
    private fun applyInboxRead(id: String) {
        listCache.remove(Destination.Inbox)
        mutable.update { s ->
            val next = if (s.inboxFilter == InboxFilter.Unread) s.inbox.filterNot { it.id == id }
            else s.inbox.map { if (it.id == id) it.copy(unread = false) else it }
            s.copy(inbox = next)
        }
        if (state.value.destination == Destination.Inbox && state.value.inboxFilter == InboxFilter.Unread) fetchList()
    }

    fun markRead(item: InboxItem) {
        val auth = token ?: return
        if (state.value.inboxBusy) return
        val epoch = sessionEpoch
        mutable.update { it.copy(inboxBusy = true) }
        inboxJob = viewModelScope.launch {
            try {
                api.markThreadRead(item.id, auth)
                if (epoch == sessionEpoch) {
                    mutable.update { it.copy(inboxBusy = false) }
                    applyInboxRead(item.id)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update {
                    it.copy(inboxBusy = false, inboxNotice = inboxErrorMessage(e))
                }
            }
        }
    }

    fun markAllRead() {
        val auth = token ?: return
        if (state.value.inboxBusy) return
        val epoch = sessionEpoch
        mutable.update { it.copy(inboxBusy = true) }
        inboxJob = viewModelScope.launch {
            try {
                api.markAllRead(auth)
                if (epoch == sessionEpoch) {
                    listCache.remove(Destination.Inbox)
                    mutable.update { s ->
                        s.copy(inbox = s.inbox.map { it.copy(unread = false) }, inboxBusy = false)
                    }
                    if (state.value.destination == Destination.Inbox) fetchList()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update {
                    it.copy(inboxBusy = false, inboxNotice = inboxErrorMessage(e))
                }
            }
        }
    }

    fun unsubscribe(item: InboxItem) {
        val auth = token ?: return
        if (state.value.inboxBusy) return
        val epoch = sessionEpoch
        mutable.update { it.copy(inboxBusy = true) }
        inboxJob = viewModelScope.launch {
            try {
                api.setThreadSubscription(item.id, auth, ignored = true)
                if (epoch == sessionEpoch) {
                    listCache.remove(Destination.Inbox)
                    mutable.update { s ->
                        s.copy(inbox = s.inbox.filterNot { it.id == item.id },
                            inboxBusy = false, inboxNotice = "Unsubscribed from thread.")
                    }
                    if (state.value.destination == Destination.Inbox && state.value.inboxFilter == InboxFilter.Unread) fetchList()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update {
                    it.copy(inboxBusy = false, inboxNotice = inboxErrorMessage(e))
                }
            }
        }
    }

    fun openNotification(item: InboxItem) {
        mutable.update { it.copy(inboxNotice = null, inboxExternalUrl = null) }
        val route = NotificationRoutes.parse(item.subject, item.repository.fullName)
        if (route is NotificationRoute.Unsupported) {
            mutable.update {
                it.copy(
                    inboxNotice = "This notification (${item.subject.type}) cannot be opened in the app yet.",
                    inboxExternalUrl = route.browserUrl,
                )
            }
            return
        }
        val auth = token
        val epoch = sessionEpoch
        if (item.unread && auth != null) {
            val markEpoch = epoch
            inboxJob = viewModelScope.launch {
                try {
                    api.markThreadRead(item.id, auth)
                    if (markEpoch == sessionEpoch) applyInboxRead(item.id)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    // A permission failure on the background mark-read still deserves a visible reason.
                    if (markEpoch == sessionEpoch && e is GitHubException &&
                        NotificationRoutes.notificationPermissionMessage(e.status, e.userMessage) != null
                    ) {
                        mutable.update { it.copy(inboxNotice = inboxErrorMessage(e)) }
                    }
                }
            }
        }
        linkJob?.cancel()
        val gen = detailGeneration
        linkJob = viewModelScope.launch {
            try {
                var work: WorkItem? = null
                var release: Release? = null
                var failure: Exception? = null
                when (route) {
                    is NotificationRoute.Work -> {
                        work = try { api.workItem(item.repository, route.number, auth) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failure = e; null }
                    }
                    is NotificationRoute.Release -> {
                        release = try { api.release(item.repository, route.id, auth) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failure = e; null }
                    }
                    is NotificationRoute.Unsupported -> return@launch
                }
                if (gen != detailGeneration || epoch != sessionEpoch) return@launch
                val failed = failure
                if (failed != null) {
                    // Keep the user in the inbox with a reason instead of silently opening the list view.
                    mutable.update { it.copy(inboxNotice = "Could not open this notification: " + message(failed)) }
                    return@launch
                }
                val next = when (route) {
                    is NotificationRoute.Work -> DetailState(
                        repo = item.repository,
                        tab = if (route.pull || work?.pullRequest != null) DetailTab.Pulls else DetailTab.Issues,
                        itemState = "all",
                        selectedWork = work,
                    )
                    is NotificationRoute.Release -> DetailState(
                        repo = item.repository,
                        tab = DetailTab.Releases,
                        selectedRelease = release,
                    )
                    is NotificationRoute.Unsupported -> return@launch
                }
                detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel()
                detailCache.clear()
                switchDetail(next)
                if (work != null) {
                    loadComments(work.number)
                    if (route is NotificationRoute.Work && (route.pull || work.pullRequest != null))
                        loadPullContext(work, pull = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == detailGeneration && epoch == sessionEpoch) mutable.update { it.copy(error = message(e)) }
            }
        }
    }

    // ---- In-app link navigation ----

    // Transient flags are kept here so the restore path can tell which reads to resume; it clears them.
    private fun snapshot(d: DetailState): DetailState =
        d.copy(writeError = null, writeNotice = null, error = null, selectionRefreshing = false,
            workReactionsMine = emptySet(), commentReactionsMine = emptyMap(), reviewCommentReactionsMine = emptyMap(), reviewCommentReactionOverrides = emptyMap(), reviewReplyOverrides = emptyMap(), reviewSubmitOverrides = emptyMap(), reviewPostedSeq = 0L,
            replyPostedCommentId = null, replyPostedSeq = 0L)

    private fun switchDetail(newDetail: DetailState) {
        mutable.update { s ->
            val stack = s.detail?.let { pushBounded(s.detailStack, snapshot(it)) } ?: s.detailStack
            s.copy(error = null, detailStack = stack, detail = newDetail.copy(linkEntry = true))
        }
    }

    /** Opens github.com repository links inside the app. Returns false for external or unknown URLs. */
    fun openInternalLink(url: String): Boolean {
        val route = LinkPolicy.githubRoute(url) ?: return false
        val owner = route.owner
        val name = route.name
        val kind = route.kind
        val auth = token
        val epoch = sessionEpoch
        linkJob?.cancel()
        val gen = detailGeneration
        linkJob = viewModelScope.launch {
            try {
                val repo = api.repo(owner, name, auth)
                if (gen != detailGeneration || epoch != sessionEpoch) return@launch
                val workKinds = setOf("issues", "pull", "pulls")
                val number = if (kind in workKinds) route.rest.getOrNull(0)?.toIntOrNull() else null
                val item = number?.let {
                    try { api.workItem(repo, it, auth) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
                if (gen != detailGeneration || epoch != sessionEpoch) return@launch
                val isPull = kind == "pull" || kind == "pulls" || (item != null && item.pullRequest != null)
                val next = when (kind) {
                    "issues", "pull", "pulls" -> {
                        DetailState(
                            repo = repo,
                            tab = if (isPull) DetailTab.Pulls else DetailTab.Issues,
                            itemState = "all",
                            selectedWork = item,
                            loading = item == null,
                        )
                    }
                    "blob", "tree" -> {
                        val ref = route.rest.getOrNull(0)
                        val path = route.rest.drop(1).joinToString("/")
                        DetailState(
                            repo = repo,
                            tab = DetailTab.Code,
                            ref = ref,
                            refKind = RefKind.Branch,
                            path = if (kind == "tree") path else path.substringBeforeLast('/', ""),
                            file = if (kind == "blob" && path.isNotEmpty()) {
                                ContentEntry(name = path.substringAfterLast('/'), path = path, type = "file", size = 0)
                            } else null,
                            loading = true,
                        )
                    }
                    "releases" -> DetailState(repo = repo, tab = DetailTab.Releases, loading = true)
                    else -> DetailState(repo = repo)
                }
                // The destination is resolved: only now is it safe to drop the current detail.
                detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); selectionJob?.cancel(); cancelPullJobs(); refsJob?.cancel()
                detailCache.clear()
                switchDetail(next)
                if (item != null) {
                    loadComments(item.number)
                    if (isPull) loadPullContext(item, pull = true)
                } else loadDetail()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch && gen == detailGeneration) mutable.update { it.copy(error = message(e)) }
            }
        }
        return true
    }

    companion object {
        fun factory(application: Application): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val cache = (application as RepodeckApplication).responseCache
                DeckViewModel(GitHubApi().apply { responseCache = cache }, TokenStore(application), cache = cache)
            }
        }
    }
}
