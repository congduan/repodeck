package com.congduan.repodeck.data

import com.congduan.repodeck.data.cache.CacheBudget
import com.congduan.repodeck.data.cache.CacheKeys
import com.congduan.repodeck.data.cache.ResponseCache
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class GitHubException(val status: Int, val userMessage: String) : IOException(userMessage)

class ResponseTooLargeException : IOException("Response too large.")

/**
 * No WebView, backend proxy, credential logging, redirects, or automatic retries for writes.
 * Only constructed GitHub REST endpoints get the Authorization header.
 */
class GitHubApi internal constructor(
    private val base: HttpUrl,
    private val client: OkHttpClient,
) {
    constructor() : this(
        "https://api.github.com/".toHttpUrl(),
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build(),
    )

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private data class Result(
        val body: String,
        val next: Boolean,
        val code: Int,
        val etag: String? = null,
        val lastModified: String? = null,
        val link: String? = null,
    )
    private data class Fetched(val result: Result, val fromCache: Boolean)

    @Volatile var responseCache: ResponseCache? = null
    @Volatile var cacheScope: String = "guest"
        private set
    // Bumped on every scope change so in-flight requests cannot write into an old scope.
    @Volatile private var cacheGeneration = 0

    fun setCacheScope(scope: String) {
        cacheScope = scope
        cacheGeneration++
    }

    private suspend fun request(
        segments: List<String>,
        token: String?,
        query: Map<String, String> = emptyMap(),
        method: String = "GET",
        acceptNotFound: Boolean = false,
        body: String? = null,
        etag: String? = null,
        lastModified: String? = null,
    ): Result {
        val url = base.newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2026-03-10")
            .header("User-Agent", "RepoDeck-Android/0.1")
            .apply {
                if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
                if (!etag.isNullOrEmpty()) header("If-None-Match", etag)
                if (!lastModified.isNullOrEmpty()) header("If-Modified-Since", lastModified)
                when {
                    method == "DELETE" -> delete()
                    body != null -> method(method, body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    method == "PUT" -> put(ByteArray(0).toRequestBody())
                    method == "POST" -> post(ByteArray(0).toRequestBody())
                    method == "PATCH" -> patch(ByteArray(0).toRequestBody())
                }
            }.build()
        return suspendCancellableCoroutine { cont ->
            val call = client.newCall(req)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(IOException("Network unavailable. Try again."))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use { r ->
                            val responseEtag = r.header("ETag")
                            val responseLastModified = r.header("Last-Modified")
                            // 304 is a successful revalidation, not an error.
                            if (r.code == 304) {
                                val link = r.header("Link")
                                val next = link?.contains("rel=\"next\"") == true
                                return@use Result("", next, 304, responseEtag, responseLastModified, link)
                            }
                            if (!r.isSuccessful && !(acceptNotFound && r.code == 404)) {
                                val text = when (r.code) {
                                    401 -> "Token invalid or expired. Check your account."
                                    403 -> if (r.header("X-RateLimit-Remaining") == "0") {
                                        val baseMessage = "GitHub rate limit reached. Wait or sign in."
                                        val suffix = rateLimitResetSuffix(r.header("X-RateLimit-Reset"))
                                        if (suffix.isNotEmpty()) baseMessage + suffix else baseMessage
                                    } else {
                                        "Access denied. Check token permissions or wait for GitHub rate limits."
                                    }
                                    404 -> "Not found or not accessible with this account."
                                    409 -> "Conflict: the content changed on GitHub. Reload and try again."
                                    422 -> "GitHub rejected the change. Check the input and your token permissions."
                                    429 -> {
                                        val seconds = r.header("Retry-After")?.trim()?.toLongOrNull()
                                        if (seconds != null && seconds > 0)
                                            "Too many requests. Try again in $seconds seconds."
                                        else "Too many requests. Please try again later."
                                    }
                                    in 500..599 -> "GitHub is temporarily unavailable."
                                    else -> "GitHub request failed (HTTP ${r.code})."
                                }
                                throw GitHubException(r.code, text)
                            }
                            val link = r.header("Link")
                            val next = link?.contains("rel=\"next\"") == true
                            val body = r.body?.let { body ->
                                val source = body.source()
                                val max = 5L * 1024 * 1024
                                if (source.request(max + 1)) throw ResponseTooLargeException()
                                source.readUtf8()
                            }.orEmpty()
                            Result(body, next, r.code, responseEtag, responseLastModified, link)
                        }
                        if (cont.isActive) cont.resume(result)
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            })
        }
    }

    private fun rateLimitResetSuffix(resetHeader: String?): String {
        val epoch = resetHeader?.trim()?.toLongOrNull() ?: return ""
        return try {
            val time = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm"))
            " Resets at $time."
        } catch (_: Exception) {
            ""
        }
    }

    private suspend fun fetchCached(
        key: String,
        segments: List<String>,
        token: String?,
        query: Map<String, String> = emptyMap(),
        acceptNotFound: Boolean = false,
    ): Fetched {
        val generation = cacheGeneration
        val scope = cacheScope
        val cache = responseCache
        // Cache entries are only valid when auth state and scope agree; any mismatch bypasses the cache.
        val cacheable = (token == null && scope == "guest") || (token != null && scope != "guest")
        if (!cacheable) {
            return Fetched(request(segments, token, query, acceptNotFound = acceptNotFound), false)
        }
        val cached = try {
            cache?.get(scope, key)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val result = try {
            request(segments, token, query, acceptNotFound = acceptNotFound,
                etag = cached?.etag, lastModified = cached?.lastModified)
        } catch (e: GitHubException) {
            // HTTP errors must surface; only a transport failure may fall back to cached data.
            throw e
        } catch (e: IOException) {
            if (e is ResponseTooLargeException) {
                // An oversized body is a server response, not an offline condition: drop stale data.
                if (cached != null && cache != null && generation == cacheGeneration) {
                    removeCachedEntry(cache, scope, key, cached.revision)
                }
                throw e
            }
            if (cached != null) {
                return Fetched(Result(cached.body, cached.next, 200, cached.etag, cached.lastModified), true)
            }
            throw e
        }
        if (result.code == 304) {
            if (cached != null) {
                val mergedEtag = result.etag ?: cached.etag
                val mergedLastModified = result.lastModified ?: cached.lastModified
                // A 304 carrying Link is authoritative even when it drops the next relation.
                val mergedNext = if (result.link != null) result.next else cached.next
                if (cache != null) {
                    writeGuarded(cache, scope, key, generation) {
                        it.put(scope, key, cached.body, mergedEtag, mergedLastModified, mergedNext)
                    }
                }
                return Fetched(Result(cached.body, mergedNext, 200, mergedEtag, mergedLastModified), false)
            }
            // The entry vanished between read and revalidation: retry once unconditionally.
            val retry = request(segments, token, query, acceptNotFound = acceptNotFound)
            cacheIfStorable(cache, scope, key, retry, generation)
            return Fetched(retry, false)
        }
        if (acceptNotFound && result.code == 404) {
            if (cached != null && cache != null) removeCachedEntry(cache, scope, key, cached.revision)
            return Fetched(result, false)
        }
        val stored = cacheIfStorable(cache, scope, key, result, generation)
        if (result.code == 200 && !stored && cached != null && cache != null && generation == cacheGeneration) {
            // A fresh body that no longer fits must not leave the previous stale entry readable offline.
            removeCachedEntry(cache, scope, key, cached.revision)
        }
        return Fetched(result, false)
    }

    /**
     * Writes only when no scope change happened before or during the write. A late write is removed
     * again because the scope change may already have cleared the old scope's entries.
     */
    private suspend fun writeGuarded(
        cache: ResponseCache,
        scope: String,
        key: String,
        generation: Int,
        block: suspend (ResponseCache) -> String?,
    ): Boolean {
        if (generation != cacheGeneration) return false
        val revision = try {
            block(cache)
        } catch (e: CancellationException) {
            // Cancellation leaves no revision to compensate with, so propagate as-is.
            throw e
        } catch (_: Exception) {
            return false
        }
        if (generation != cacheGeneration) {
            if (revision != null) removeCachedEntry(cache, scope, key, revision)
            return false
        }
        return revision != null
    }

    /** Cleanup must finish even if the caller was cancelled, so a stale entry cannot survive. */
    private suspend fun removeCachedEntry(cache: ResponseCache, scope: String, key: String, revision: String) {
        withContext(NonCancellable) {
            try {
                cache.removeIfRevision(scope, key, revision)
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun cacheIfStorable(
        cache: ResponseCache?,
        scope: String,
        key: String,
        result: Result,
        generation: Int,
    ): Boolean {
        if (generation != cacheGeneration) return false
        if (cache == null || result.code != 200 || result.body.isEmpty()) return false
        val size = result.body.toByteArray(Charsets.UTF_8).size
        if (!CacheBudget.shouldStore(size)) return false
        // A cache write failure must never break an otherwise successful read.
        return writeGuarded(cache, scope, key, generation) {
            it.put(scope, key, result.body, result.etag, result.lastModified, result.next)
        }
    }

    private suspend fun invalidateScope(scope: String, block: suspend (ResponseCache, String) -> Unit) {
        val cache = responseCache ?: return
        try {
            block(cache, scope)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun repoPath(owner: String, name: String, vararg rest: String) =
        listOf("repos", owner, name) + rest.toList()
    private fun pageQuery(page: Int, perPage: Int = 30) =
        mapOf("page" to page.toString(), "per_page" to perPage.toString())

    suspend fun search(query: String, sort: String, page: Int, token: String?): Page<Repo> {
        val fetched = fetchCached(
            CacheKeys.search(query, sort, page),
            listOf("search", "repositories"),
            token,
            pageQuery(page) + mapOf("q" to query, "sort" to sort, "order" to "desc"),
        )
        val result = fetched.result
        return Page(json.decodeFromString<SearchResponse>(result.body).items,
            result.next && page < 34, fetched.fromCache)
    }

    suspend fun updateProfile(
        token: String,
        name: String,
        bio: String,
        company: String,
        location: String,
        blog: String,
    ): User {
        val payload = buildJsonObject {
            put("name", name)
            put("bio", bio)
            put("company", company)
            put("location", location)
            put("blog", blog)
        }.toString()
        val r = request(listOf("user"), token, method = "PATCH", body = payload)
        return json.decodeFromString(r.body)
    }

    suspend fun workItem(repo: Repo, number: Int, token: String?): WorkItem {
        val fetched = fetchCached(
            CacheKeys.workItem(repo.owner.login, repo.name, number),
            repoPath(repo.owner.login, repo.name, "issues", number.toString()),
            token,
        )
        return json.decodeFromString(fetched.result.body)
    }

    suspend fun account(token: String): User =
        json.decodeFromString(request(listOf("user"), token).body)

    suspend fun myRepos(token: String, page: Int): Page<Repo> {
        val fetched = fetchCached(
            CacheKeys.myRepos(page),
            listOf("user", "repos"),
            token,
            pageQuery(page) + mapOf("sort" to "updated", "affiliation" to "owner,collaborator,organization_member"),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun stars(token: String, page: Int): Page<Repo> {
        val fetched = fetchCached(
            CacheKeys.stars(page),
            listOf("user", "starred"),
            token,
            pageQuery(page) + mapOf("sort" to "created"),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun inbox(token: String, page: Int, filter: InboxFilter = InboxFilter.Unread): Page<InboxItem> {
        val fetched = fetchCached(
            CacheKeys.inbox(page, filter.name),
            listOf("notifications"),
            token,
            pageQuery(page) + filter.query(),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun markThreadRead(threadId: String, token: String) {
        if (threadId.isBlank()) throw IOException("Invalid notification id.")
        val scopeAtStart = cacheScope
        request(listOf("notifications", "threads", threadId), token, method = "PATCH")
        invalidateScope(scopeAtStart) { cache, scope -> cache.removePrefix(scope, CacheKeys.INBOX_PREFIX) }
    }

    suspend fun markAllRead(token: String) {
        val scopeAtStart = cacheScope
        request(listOf("notifications"), token, method = "PUT")
        invalidateScope(scopeAtStart) { cache, scope -> cache.removePrefix(scope, CacheKeys.INBOX_PREFIX) }
    }

    suspend fun setThreadSubscription(threadId: String, token: String, ignored: Boolean) {
        if (threadId.isBlank()) throw IOException("Invalid notification id.")
        val scopeAtStart = cacheScope
        val payload = buildJsonObject { put("ignored", ignored) }.toString()
        request(listOf("notifications", "threads", threadId, "subscription"), token,
            method = "PUT", body = payload)
        invalidateScope(scopeAtStart) { cache, scope -> cache.removePrefix(scope, CacheKeys.INBOX_PREFIX) }
    }

    suspend fun release(repo: Repo, id: Long, token: String?): Release {
        val fetched = fetchCached(
            CacheKeys.release(repo.owner.login, repo.name, id),
            repoPath(repo.owner.login, repo.name, "releases", id.toString()),
            token,
        )
        return json.decodeFromString(fetched.result.body)
    }

    suspend fun repo(owner: String, name: String, token: String?): Repo {
        val fetched = fetchCached(
            CacheKeys.repo(owner, name),
            repoPath(owner, name),
            token,
        )
        return json.decodeFromString(fetched.result.body)
    }

    suspend fun starred(repo: Repo, token: String): Boolean =
        request(listOf("user", "starred", repo.owner.login, repo.name), token, acceptNotFound = true).code == 204

    suspend fun setStar(repo: Repo, token: String, starred: Boolean) {
        val scopeAtStart = cacheScope
        request(listOf("user", "starred", repo.owner.login, repo.name), token,
            method = if (starred) "PUT" else "DELETE")
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.SEARCH_PREFIX)
            cache.removePrefix(scope, CacheKeys.MY_REPOS_PREFIX)
            cache.removePrefix(scope, CacheKeys.STARS_PREFIX)
            cache.remove(scope, CacheKeys.repo(repo.owner.login, repo.name))
        }
    }

    suspend fun branches(repo: Repo, token: String?, page: Int): Page<BranchRef> {
        val fetched = fetchCached(
            CacheKeys.branches(repo.owner.login, repo.name, page),
            repoPath(repo.owner.login, repo.name, "branches"),
            token,
            pageQuery(page, 100),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun tags(repo: Repo, token: String?, page: Int): Page<TagRef> {
        val fetched = fetchCached(
            CacheKeys.tags(repo.owner.login, repo.name, page),
            repoPath(repo.owner.login, repo.name, "tags"),
            token,
            pageQuery(page, 100),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun readmeEntry(repo: Repo, token: String?, ref: String? = null): ContentEntry? {
        val query = if (ref != null) mapOf("ref" to ref) else emptyMap()
        val fetched = fetchCached(
            CacheKeys.readme(repo.owner.login, repo.name, ref),
            repoPath(repo.owner.login, repo.name, "readme"),
            token,
            query,
            acceptNotFound = true,
        )
        val r = fetched.result
        if (r.code == 404) return null
        return json.decodeFromString<ContentEntry>(r.body)
    }

    suspend fun readme(repo: Repo, token: String?, ref: String? = null): String? =
        readmeEntry(repo, token, ref)?.let { decodeText(it) }

    suspend fun contents(repo: Repo, path: String, token: String?, ref: String? = null): List<ContentEntry> {
        val parts = path.split('/').filter(String::isNotEmpty)
        val effectiveRef = ref ?: repo.defaultBranch
        val fetched = fetchCached(
            CacheKeys.contents(repo.owner.login, repo.name, effectiveRef, path),
            repoPath(repo.owner.login, repo.name, "contents") + parts,
            token,
            mapOf("ref" to effectiveRef),
        )
        return json.decodeFromString<List<ContentEntry>>(fetched.result.body)
    }

    suspend fun fileEntry(repo: Repo, entry: ContentEntry, token: String?, ref: String? = null): ContentEntry {
        if (entry.type != "file" || entry.size > MAX_TEXT_BYTES)
            throw IOException("This file is not available as a small text file.")
        val parts = entry.path.split('/').filter(String::isNotEmpty)
        val effectiveRef = ref ?: repo.defaultBranch
        val fetched = fetchCached(
            CacheKeys.contents(repo.owner.login, repo.name, effectiveRef, entry.path),
            repoPath(repo.owner.login, repo.name, "contents") + parts,
            token,
            mapOf("ref" to effectiveRef),
        )
        val decoded = json.decodeFromString<ContentEntry>(fetched.result.body)
        decodeText(decoded)
        return decoded
    }

    suspend fun file(repo: Repo, entry: ContentEntry, token: String?, ref: String? = null): String =
        decodeText(fileEntry(repo, entry, token, ref))

    /** Commits UTF-8 text to the repository via the contents API. The caller reloads to verify. */
    suspend fun updateFile(
        repo: Repo,
        path: String,
        sha: String,
        content: String,
        message: String,
        token: String,
        branch: String? = null,
    ) {
        val encoded = Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8))
        val scopeAtStart = cacheScope
        val payload = buildJsonObject {
            put("message", message.ifBlank { "Update $path" })
            put("content", encoded)
            put("sha", sha)
            put("branch", branch ?: repo.defaultBranch)
        }.toString()
        val parts = path.split('/').filter(String::isNotEmpty)
        request(repoPath(repo.owner.login, repo.name, "contents") + parts, token,
            method = "PUT", body = payload)
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.contentsPrefix(repo.owner.login, repo.name))
            cache.removePrefix(scope, CacheKeys.readmePrefix(repo.owner.login, repo.name))
        }
    }

    suspend fun updateWork(
        repo: Repo,
        pull: Boolean,
        number: Int,
        token: String,
        title: String? = null,
        body: String? = null,
        state: String? = null,
    ): WorkItem {
        val payload = buildJsonObject {
            if (title != null) put("title", title)
            if (body != null) put("body", body)
            if (state != null) put("state", state)
        }.toString()
        val scopeAtStart = cacheScope
        val endpoint = if (pull) "pulls" else "issues"
        val r = request(repoPath(repo.owner.login, repo.name, endpoint, number.toString()), token,
            method = "PATCH", body = payload)
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.remove(scope, CacheKeys.workItem(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.workPrefix(repo.owner.login, repo.name))
            cache.remove(scope, CacheKeys.pull(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.pullReviewsPrefix(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.pullReviewCommentsPrefix(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.pullFilesPrefix(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.timelinePrefix(repo.owner.login, repo.name, number))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun pull(repo: Repo, number: Int, token: String?): PullRequestInfo {
        val fetched = fetchCached(
            CacheKeys.pull(repo.owner.login, repo.name, number),
            repoPath(repo.owner.login, repo.name, "pulls", number.toString()),
            token,
        )
        return json.decodeFromString(fetched.result.body)
    }

    suspend fun pullReviews(repo: Repo, number: Int, token: String?, page: Int): Page<PullReview> {
        val fetched = fetchCached(
            CacheKeys.pullReviews(repo.owner.login, repo.name, number, page),
            repoPath(repo.owner.login, repo.name, "pulls", number.toString(), "reviews"),
            token,
            pageQuery(page),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun pullReviewComments(repo: Repo, number: Int, token: String?, page: Int): Page<PullReviewComment> {
        val fetched = fetchCached(
            CacheKeys.pullReviewComments(repo.owner.login, repo.name, number, page),
            repoPath(repo.owner.login, repo.name, "pulls", number.toString(), "comments"),
            token,
            pageQuery(page),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun pullFiles(repo: Repo, number: Int, token: String?, page: Int): Page<PullFile> {
        val fetched = fetchCached(
            CacheKeys.pullFiles(repo.owner.login, repo.name, number, page),
            repoPath(repo.owner.login, repo.name, "pulls", number.toString(), "files"),
            token,
            pageQuery(page),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun timeline(repo: Repo, number: Int, token: String?): List<TimelineEvent> {
        val fetched = fetchCached(
            CacheKeys.timeline(repo.owner.login, repo.name, number),
            repoPath(repo.owner.login, repo.name, "issues", number.toString(), "timeline"),
            token,
            pageQuery(1, perPage = 100),
        )
        return json.decodeFromString(fetched.result.body)
    }

    suspend fun comments(repo: Repo, number: Int, token: String?, page: Int): Page<WorkComment> {
        val fetched = fetchCached(
            CacheKeys.comments(repo.owner.login, repo.name, number, page),
            repoPath(repo.owner.login, repo.name, "issues", number.toString(), "comments"),
            token,
            pageQuery(page),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    suspend fun createComment(repo: Repo, number: Int, token: String, body: String): WorkComment {
        val scopeAtStart = cacheScope
        val payload = buildJsonObject { put("body", body) }.toString()
        val r = request(repoPath(repo.owner.login, repo.name, "issues", number.toString(), "comments"),
            token, method = "POST", body = payload)
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.commentsPrefix(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.timelinePrefix(repo.owner.login, repo.name, number))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun updateComment(repo: Repo, commentId: Long, token: String, body: String): WorkComment {
        val scopeAtStart = cacheScope
        val payload = buildJsonObject { put("body", body) }.toString()
        val r = request(repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString()),
            token, method = "PATCH", body = payload)
        // The comment id does not carry its issue number, so drop this repository's comment pages.
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.commentsRepoPrefix(repo.owner.login, repo.name))
            cache.removePrefix(scope, CacheKeys.timelineRepoPrefix(repo.owner.login, repo.name))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun deleteComment(repo: Repo, commentId: Long, token: String) {
        val scopeAtStart = cacheScope
        request(repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString()),
            token, method = "DELETE")
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.commentsRepoPrefix(repo.owner.login, repo.name))
            cache.removePrefix(scope, CacheKeys.timelineRepoPrefix(repo.owner.login, repo.name))
        }
    }

    suspend fun issueReactions(repo: Repo, number: Int, token: String?, page: Int): Page<Reaction> {
        val r = request(
            repoPath(repo.owner.login, repo.name, "issues", number.toString(), "reactions"),
            token,
            pageQuery(page, 100),
        )
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun commentReactions(repo: Repo, commentId: Long, token: String?, page: Int): Page<Reaction> {
        val r = request(
            repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString(), "reactions"),
            token,
            pageQuery(page, 100),
        )
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun addIssueReaction(repo: Repo, number: Int, token: String, content: String): Reaction {
        require(validReactionContent(content)) { "Unsupported reaction" }
        val scopeAtStart = cacheScope
        val payload = buildJsonObject { put("content", content) }.toString()
        val r = request(
            repoPath(repo.owner.login, repo.name, "issues", number.toString(), "reactions"),
            token, method = "POST", body = payload,
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.remove(scope, CacheKeys.workItem(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.workPrefix(repo.owner.login, repo.name))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun removeIssueReaction(repo: Repo, number: Int, reactionId: Long, token: String) {
        require(reactionId > 0) { "Invalid reaction" }
        val scopeAtStart = cacheScope
        request(
            repoPath(repo.owner.login, repo.name, "issues", number.toString(), "reactions", reactionId.toString()),
            token, method = "DELETE",
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.remove(scope, CacheKeys.workItem(repo.owner.login, repo.name, number))
            cache.removePrefix(scope, CacheKeys.workPrefix(repo.owner.login, repo.name))
        }
    }

    suspend fun addCommentReaction(repo: Repo, commentId: Long, token: String, content: String): Reaction {
        require(validReactionContent(content)) { "Unsupported reaction" }
        val scopeAtStart = cacheScope
        val payload = buildJsonObject { put("content", content) }.toString()
        val r = request(
            repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString(), "reactions"),
            token, method = "POST", body = payload,
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.commentsRepoPrefix(repo.owner.login, repo.name))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun removeCommentReaction(repo: Repo, commentId: Long, reactionId: Long, token: String) {
        require(reactionId > 0) { "Invalid reaction" }
        val scopeAtStart = cacheScope
        request(
            repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString(),
                "reactions", reactionId.toString()),
            token, method = "DELETE",
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.commentsRepoPrefix(repo.owner.login, repo.name))
        }
    }

    suspend fun pullReviewComment(repo: Repo, commentId: Long, token: String?): PullReviewComment {
        val r = request(
            repoPath(repo.owner.login, repo.name, "pulls", "comments", commentId.toString()),
            token,
        )
        return json.decodeFromString(r.body)
    }

    suspend fun replyToPullReviewComment(
        repo: Repo,
        number: Int,
        commentId: Long,
        token: String,
        body: String,
    ): PullReviewComment {
        require(number > 0) { "Invalid pull request number" }
        require(commentId > 0) { "Invalid review comment id" }
        require(body.isNotBlank()) { "Reply body cannot be blank" }
        val scopeAtStart = cacheScope
        val payload = buildJsonObject { put("body", body) }.toString()
        val r = request(
            repoPath(repo.owner.login, repo.name, "pulls", number.toString(), "comments",
                commentId.toString(), "replies"),
            token, method = "POST", body = payload,
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.pullReviewCommentsRepoPrefix(repo.owner.login, repo.name))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun submitPullReview(
        repo: Repo,
        number: Int,
        token: String,
        event: String,
        body: String?,
    ): PullReview {
        require(number > 0) { "Invalid pull request number" }
        require(validReviewEvent(event)) { "Unsupported review event" }
        if (event == "REQUEST_CHANGES" || event == "COMMENT") {
            require(!body.isNullOrBlank()) { "Review body cannot be blank" }
        }
        require(body == null || body.length <= 65536) { "Review body too long" }
        val scopeAtStart = cacheScope
        val payload = buildJsonObject {
            put("event", event)
            if (!body.isNullOrBlank()) put("body", body)
        }.toString()
        val r = request(
            repoPath(repo.owner.login, repo.name, "pulls", number.toString(), "reviews"),
            token, method = "POST", body = payload,
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.pullReviewsPrefix(repo.owner.login, repo.name, number))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun pullReviewCommentReactions(repo: Repo, commentId: Long, token: String?, page: Int): Page<Reaction> {
        val r = request(
            repoPath(repo.owner.login, repo.name, "pulls", "comments", commentId.toString(), "reactions"),
            token,
            pageQuery(page, 100),
        )
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun addPullReviewCommentReaction(repo: Repo, commentId: Long, token: String, content: String): Reaction {
        require(validReactionContent(content)) { "Unsupported reaction" }
        val scopeAtStart = cacheScope
        val payload = buildJsonObject { put("content", content) }.toString()
        val r = request(
            repoPath(repo.owner.login, repo.name, "pulls", "comments", commentId.toString(), "reactions"),
            token, method = "POST", body = payload,
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.pullReviewCommentsRepoPrefix(repo.owner.login, repo.name))
        }
        return json.decodeFromString(r.body)
    }

    suspend fun removePullReviewCommentReaction(repo: Repo, commentId: Long, reactionId: Long, token: String) {
        require(reactionId > 0) { "Invalid reaction" }
        val scopeAtStart = cacheScope
        request(
            repoPath(repo.owner.login, repo.name, "pulls", "comments", commentId.toString(),
                "reactions", reactionId.toString()),
            token, method = "DELETE",
        )
        invalidateScope(scopeAtStart) { cache, scope ->
            cache.removePrefix(scope, CacheKeys.pullReviewCommentsRepoPrefix(repo.owner.login, repo.name))
        }
    }

    suspend fun comment(repo: Repo, commentId: Long, token: String?): WorkComment {
        val r = request(
            repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString()),
            token,
        )
        return json.decodeFromString(r.body)
    }

    suspend fun work(repo: Repo, pulls: Boolean, state: String, token: String?, page: Int): Page<WorkItem> {
        val fetched = fetchCached(
            CacheKeys.work(repo.owner.login, repo.name, pulls, state, page),
            repoPath(repo.owner.login, repo.name, if (pulls) "pulls" else "issues"),
            token,
            pageQuery(page) + mapOf("state" to state, "sort" to "updated", "direction" to "desc"),
        )
        val r = fetched.result
        val values = json.decodeFromString<List<WorkItem>>(r.body)
        return Page(if (pulls) values else values.filter { it.pullRequest == null }, r.next, fetched.fromCache)
    }

    suspend fun releases(repo: Repo, token: String?, page: Int): Page<Release> {
        val fetched = fetchCached(
            CacheKeys.releases(repo.owner.login, repo.name, page),
            repoPath(repo.owner.login, repo.name, "releases"),
            token,
            pageQuery(page),
        )
        val r = fetched.result
        return Page(json.decodeFromString(r.body), r.next, fetched.fromCache)
    }

    companion object {
        const val MAX_TEXT_BYTES = 256 * 1024L

        fun decodeText(entry: ContentEntry): String {
            if (entry.size > MAX_TEXT_BYTES || entry.encoding != "base64" || entry.content == null)
                throw IOException("File is too large or is not available as text.")
            val raw = try {
                Base64.getDecoder().decode(entry.content.filterNot(Char::isWhitespace))
            } catch (_: IllegalArgumentException) { throw IOException("Invalid content encoding.") }
            if (raw.size > MAX_TEXT_BYTES || raw.any { it == 0.toByte() })
                throw IOException("Binary or oversized file. Open on GitHub instead.")
            val decoded = raw.decodeToString()
            if (decoded.contains('\uFFFD')) throw IOException("File is not valid UTF-8 text.")
            return decoded
        }
    }
}
