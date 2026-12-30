package com.congduan.repodeck.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.congduan.repodeck.data.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Destination { Discover, Repositories, Stars, Inbox, Account }
enum class DetailTab { Overview, Code, Issues, Pulls, Releases }

data class DetailState(
    val repo: Repo,
    val tab: DetailTab = DetailTab.Overview,
    val loading: Boolean = false,
    val error: String? = null,
    val readme: String? = null,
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
)

data class DeckState(
    val destination: Destination = Destination.Discover,
    val query: String = "",
    val sort: String = "stars",
    val account: User? = null,
    val authenticating: Boolean = false,
    val authError: String? = null,
    val repos: List<Repo> = emptyList(),
    val inbox: List<InboxItem> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val detail: DetailState? = null,
)

/** One immutable StateFlow; cancellation and session epochs prevent stale/private results leaking on account changes. */
class DeckViewModel(application: Application) : AndroidViewModel(application) {
    private val api = GitHubApi()
    private val store = TokenStore(application)
    private var token: String? = null
    private var sessionEpoch = 0L
    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var starJob: Job? = null
    private var authJob: Job? = null
    private val mutable = MutableStateFlow(DeckState())
    val state = mutable.asStateFlow()

    init {
        fetchList()
        authJob = viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { store.read() }
            if (saved != null) authenticate(saved, persist = false)
        }
    }

    private fun message(e: Exception): String = when (e) {
        is GitHubException -> e.userMessage
        is IOException -> e.message ?: "Network unavailable."
        else -> "Unable to complete the request. Please try again."
    }

    fun signIn(candidate: String) {
        if (state.value.authenticating) return
        val trimmed = candidate.trim()
        if (trimmed.isBlank() || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
            mutable.update { it.copy(authError = "Enter a valid GitHub personal access token.") }
            return
        }
        authJob?.cancel()
        authJob = viewModelScope.launch { authenticate(trimmed, persist = true) }
    }

    private suspend fun authenticate(candidate: String, persist: Boolean) {
        mutable.update { it.copy(authenticating = true, authError = null) }
        try {
            val user = api.account(candidate)
            if (persist) withContext(Dispatchers.IO) { store.write(candidate) }
            sessionEpoch++
            token = candidate
            listJob?.cancel(); detailJob?.cancel(); starJob?.cancel()
            mutable.update { it.copy(account = user, authenticating = false, detail = null,
                repos = emptyList(), inbox = emptyList(), page = 1, hasNext = false, loading = false, error = null) }
            fetchList()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutable.update { it.copy(authenticating = false, authError = message(e)) }
        }
    }

    fun signOut() {
        if (state.value.authenticating) return
        authJob?.cancel(); listJob?.cancel(); detailJob?.cancel(); starJob?.cancel()
        sessionEpoch++
        token = null
        mutable.value = DeckState(destination = Destination.Account, authenticating = true)
        // Block reconnect until deletion completes to avoid a clear/write race.
        authJob = viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) { store.clear() }
            mutable.update { it.copy(authenticating = false, authError = if (cleared) null else
                "Could not delete saved token. Clear app storage or revoke it in GitHub settings.") }
        }
    }

    fun go(destination: Destination) {
        listJob?.cancel(); detailJob?.cancel(); starJob?.cancel()
        mutable.update { it.copy(destination = destination, detail = null, repos = emptyList(),
            inbox = emptyList(), page = 1, hasNext = false, loading = false, error = null) }
        fetchList()
    }

    fun search(query: String) {
        mutable.update { it.copy(query = query.trim(), destination = Destination.Discover, detail = null) }
        fetchList()
    }

    fun changeSort(sort: String) {
        mutable.update { it.copy(sort = sort) }
        fetchList()
    }

    fun refresh() = fetchList()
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
            repos = if (append) it.repos else emptyList(),
            inbox = if (append) it.inbox else emptyList(),
            page = if (append) it.page else 1,
            hasNext = if (append) it.hasNext else false) }
        listJob = viewModelScope.launch {
            try {
                if (dest == Destination.Inbox) {
                    val data = api.inbox(checkNotNull(auth), page)
                    if (epoch == sessionEpoch && state.value.destination == dest) {
                        mutable.update { it.copy(inbox = (it.inbox + data.items).distinctBy(InboxItem::id),
                            page = page, hasNext = data.hasNext, loading = false) }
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
                            page = page, hasNext = data.hasNext, loading = false) }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (epoch == sessionEpoch && state.value.destination == dest)
                    mutable.update { it.copy(loading = false, error = message(e)) }
            }
        }
    }

    fun openRepo(repo: Repo) {
        detailJob?.cancel(); starJob?.cancel()
        mutable.update { it.copy(detail = DetailState(repo)) }
        loadDetail()
    }

    fun closeRepo() {
        detailJob?.cancel(); starJob?.cancel()
        mutable.update { it.copy(detail = null) }
    }

    fun selectDetailTab(tab: DetailTab) {
        if (state.value.detail?.starBusy == true) return
        mutable.update { s -> s.copy(detail = s.detail?.copy(tab = tab, path = "", file = null,
            fileText = null, entries = emptyList(), work = emptyList(), releases = emptyList(), page = 1,
            hasNext = false, selectedWork = null, selectedRelease = null, error = null)) }
        loadDetail()
    }

    fun selectWorkState(filter: String) {
        mutable.update { it.copy(detail = it.detail?.copy(itemState = filter, work = emptyList(),
            page = 1, hasNext = false, selectedWork = null)) }
        loadDetail()
    }

    fun openEntry(entry: ContentEntry) {
        if (entry.type == "dir") {
            mutable.update { it.copy(detail = it.detail?.copy(path = entry.path, file = null,
                fileText = null, entries = emptyList())) }
        } else if (entry.type == "file") {
            mutable.update { it.copy(detail = it.detail?.copy(file = entry, fileText = null)) }
        } else return
        loadDetail()
    }

    fun back(): Boolean {
        val d = state.value.detail ?: return false
        when {
            d.selectedWork != null -> mutable.update { it.copy(detail = d.copy(selectedWork = null)) }
            d.selectedRelease != null -> mutable.update { it.copy(detail = d.copy(selectedRelease = null)) }
            d.file != null -> {
                mutable.update { it.copy(detail = d.copy(file = null, fileText = null, error = null)) }
                loadDetail()
            }
            d.tab == DetailTab.Code && d.path.isNotEmpty() -> {
                mutable.update { it.copy(detail = d.copy(path = d.path.substringBeforeLast('/', ""),
                    entries = emptyList())) }
                loadDetail()
            }
            else -> closeRepo()
        }
        return true
    }

    fun showWork(item: WorkItem) {
        mutable.update { it.copy(detail = it.detail?.copy(selectedWork = item)) }
    }

    fun showRelease(release: Release) {
        mutable.update { it.copy(detail = it.detail?.copy(selectedRelease = release)) }
    }

    fun refreshDetail() = loadDetail()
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
                        val readme = try { api.readme(fresh, auth) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { readmeError = message(e); null }
                        val star = if (auth != null) {
                            try { api.starred(fresh, auth) }
                            catch (e: CancellationException) { throw e }
                            catch (_: IOException) { null }
                        } else null;
                        { value: DetailState -> value.copy(repo = fresh, readme = readme,
                            readmeLoaded = true, readmeError = readmeError, starred = star) }
                    }
                    DetailTab.Code -> {
                        val file = d.file
                        if (file != null) {
                            val content = api.file(d.repo, file, auth);
                            { value: DetailState -> value.copy(fileText = content) }
                        } else {
                            val entries = api.contents(d.repo, d.path, auth)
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
}
