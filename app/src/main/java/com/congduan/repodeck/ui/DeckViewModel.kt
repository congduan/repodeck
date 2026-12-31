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
    val comments: List<WorkComment> = emptyList(),
    val commentsLoading: Boolean = false,
    val commentsNext: Boolean = false,
    val commentsPage: Int = 1,
    val writeBusy: Boolean = false,
    val writeError: String? = null,
    val writeNotice: String? = null,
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
) {
    val displayRef: String get() = ref ?: repo.defaultBranch
    val editingDisabled: Boolean get() = ref != null && refKind == RefKind.Tag
}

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
    private var writeJob: Job? = null
    private var commentJob: Job? = null
    private var refsJob: Job? = null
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
            listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); refsJob?.cancel()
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
        authJob?.cancel(); listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); refsJob?.cancel()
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
        listJob?.cancel(); detailJob?.cancel(); starJob?.cancel(); refsJob?.cancel()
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
        detailJob?.cancel(); starJob?.cancel(); refsJob?.cancel()
        mutable.update { it.copy(detail = DetailState(repo)) }
        loadDetail()
    }

    fun closeRepo() {
        detailJob?.cancel(); starJob?.cancel(); writeJob?.cancel(); commentJob?.cancel(); refsJob?.cancel()
        mutable.update { it.copy(detail = null) }
    }

    fun selectDetailTab(tab: DetailTab) {
        if (state.value.detail?.starBusy == true) return
        refsJob?.cancel()
        mutable.update { s -> s.copy(detail = s.detail?.copy(tab = tab, path = "", file = null,
            fileText = null, entries = emptyList(), work = emptyList(), releases = emptyList(), page = 1,
            hasNext = false, selectedWork = null, selectedRelease = null, comments = emptyList(),
            writeBusy = false, writeError = null, writeNotice = null, error = null, refsOpen = false,
            refsLoading = false)) }
        loadDetail()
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
                path = "", file = null, fileText = null, entries = emptyList(),
                readme = null, readmeSha = null, readmePath = null, readmeLoaded = false, readmeError = null,
                error = null, writeError = null, writeNotice = null,
            ))
        }
        if (tab == DetailTab.Code || tab == DetailTab.Overview) loadDetail()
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
            d.selectedWork != null -> {
                commentJob?.cancel()
                mutable.update { it.copy(detail = d.copy(selectedWork = null, comments = emptyList(),
                    commentsLoading = false, commentsPage = 1, commentsNext = false)) }
            }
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
        mutable.update { it.copy(detail = it.detail?.copy(selectedWork = item,
            comments = emptyList(), commentsPage = 1, commentsNext = false, commentsLoading = false,
            writeError = null, writeNotice = null)) }
        loadComments(item.number, append = false)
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
        mutable.update { s ->
            val cur = s.detail ?: return@update s
            if (cur.repo.id != repoId) return@update s
            val selected = if (cur.selectedWork?.number == updated.number) {
                updated.copy(pullRequest = cur.selectedWork.pullRequest)
            } else cur.selectedWork
            s.copy(detail = cur.copy(
                selectedWork = selected,
                work = cur.work.map {
                    if (it.number == updated.number) it.copy(title = updated.title, body = updated.body, state = updated.state) else it
                },
            ))
        }
    }

    fun editWork(number: Int, pull: Boolean, title: String, body: String) {
        launchWrite("Updated #$number") { repo, auth ->
            val updated = api.updateWork(repo, pull, number, auth, title = title, body = body)
            applyWorkUpdate(repo.id, updated)
        }
    }

    fun setWorkState(number: Int, pull: Boolean, state: String) {
        val notice = if (state == "closed") "Closed #$number" else "Reopened #$number"
        launchWrite(notice) { repo, auth ->
            val updated = api.updateWork(repo, pull, number, auth, state = state)
            applyWorkUpdate(repo.id, updated)
        }
    }

    fun loadComments(number: Int, append: Boolean = false) {
        val d = state.value.detail ?: return
        if (d.commentsLoading && append) return
        val auth = token
        val epoch = sessionEpoch
        val page = if (append) d.commentsPage + 1 else 1
        mutable.update { s ->
            val cur = s.detail
            if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(commentsLoading = true)) else s
        }
        commentJob = viewModelScope.launch {
            try {
                val r = api.comments(d.repo, number, auth, page)
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(
                        comments = ((if (append) cur.comments else emptyList()) + r.items).distinctBy(WorkComment::id),
                        commentsLoading = false, commentsPage = page, commentsNext = r.hasNext,
                    )) else s
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == sessionEpoch) mutable.update { s ->
                    val cur = s.detail
                    if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(commentsLoading = false, writeError = message(e))) else s
                }
            }
        }
    }

    fun postComment(number: Int, body: String) {
        if (body.isBlank()) return
        launchWrite("Comment posted") { repo, auth ->
            val c = api.createComment(repo, number, auth, body)
            mutable.update { s ->
                val cur = s.detail
                if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(comments = cur.comments + c)) else s
            }
        }
    }

    fun editComment(number: Int, commentId: Long, body: String) {
        if (body.isBlank()) return
        launchWrite("Comment updated") { repo, auth ->
            val updated = api.updateComment(repo, commentId, auth, body)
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
            mutable.update { s ->
                val cur = s.detail
                if (cur?.selectedWork?.number == number) s.copy(detail = cur.copy(
                    comments = cur.comments.filterNot { it.id == commentId },
                )) else s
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
}
