package com.congduan.repodeck.data

import java.io.IOException
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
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
    private data class Result(val body: String, val next: Boolean, val code: Int)

    private suspend fun request(
        segments: List<String>,
        token: String?,
        query: Map<String, String> = emptyMap(),
        method: String = "GET",
        acceptNotFound: Boolean = false,
        body: String? = null,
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
                            if (!r.isSuccessful && !(acceptNotFound && r.code == 404)) {
                                val text = when (r.code) {
                                    401 -> "Token invalid or expired. Check your account."
                                    403 -> if (r.header("X-RateLimit-Remaining") == "0")
                                        "GitHub rate limit reached. Wait or sign in." else
                                        "Access denied. Check token permissions or wait for GitHub rate limits."
                                    404 -> "Not found or not accessible with this account."
                                    409 -> "Conflict: the content changed on GitHub. Reload and try again."
                                    422 -> "GitHub rejected the change. Check the input and your token permissions."
                                    429 -> "Too many requests. Please try again later."
                                    in 500..599 -> "GitHub is temporarily unavailable."
                                    else -> "GitHub request failed (HTTP ${r.code})."
                                }
                                throw GitHubException(r.code, text)
                            }
                            val next = r.header("Link")?.contains("rel=\"next\"") == true
                            val body = r.body?.let { body ->
                                val source = body.source()
                                val max = 5L * 1024 * 1024
                                if (source.request(max + 1)) throw IOException("Response too large.")
                                source.readUtf8()
                            }.orEmpty()
                            Result(body, next, r.code)
                        }
                        if (cont.isActive) cont.resume(result)
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            })
        }
    }

    private fun repoPath(owner: String, name: String, vararg rest: String) =
        listOf("repos", owner, name) + rest.toList()
    private fun pageQuery(page: Int, perPage: Int = 30) =
        mapOf("page" to page.toString(), "per_page" to perPage.toString())

    suspend fun search(query: String, sort: String, page: Int, token: String?): Page<Repo> {
        val result = request(listOf("search", "repositories"), token,
            pageQuery(page) + mapOf("q" to query, "sort" to sort, "order" to "desc"))
        return Page(json.decodeFromString<SearchResponse>(result.body).items, result.next && page < 34)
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
        val r = request(repoPath(repo.owner.login, repo.name, "issues", number.toString()), token)
        return json.decodeFromString(r.body)
    }

    suspend fun account(token: String): User =
        json.decodeFromString(request(listOf("user"), token).body)

    suspend fun myRepos(token: String, page: Int): Page<Repo> {
        val r = request(listOf("user", "repos"), token, pageQuery(page) +
            mapOf("sort" to "updated", "affiliation" to "owner,collaborator,organization_member"))
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun stars(token: String, page: Int): Page<Repo> {
        val r = request(listOf("user", "starred"), token, pageQuery(page) + mapOf("sort" to "created"))
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun inbox(token: String, page: Int, filter: InboxFilter = InboxFilter.Unread): Page<InboxItem> {
        val r = request(listOf("notifications"), token, pageQuery(page) + filter.query())
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun markThreadRead(threadId: String, token: String) {
        if (threadId.isBlank()) throw IOException("Invalid notification id.")
        request(listOf("notifications", "threads", threadId), token, method = "PATCH")
    }

    suspend fun markAllRead(token: String) {
        request(listOf("notifications"), token, method = "PUT")
    }

    suspend fun setThreadSubscription(threadId: String, token: String, ignored: Boolean) {
        if (threadId.isBlank()) throw IOException("Invalid notification id.")
        val payload = buildJsonObject { put("ignored", ignored) }.toString()
        request(listOf("notifications", "threads", threadId, "subscription"), token,
            method = "PUT", body = payload)
    }

    suspend fun release(repo: Repo, id: Long, token: String?): Release =
        json.decodeFromString(request(repoPath(repo.owner.login, repo.name, "releases", id.toString()), token).body)

    suspend fun repo(owner: String, name: String, token: String?): Repo =
        json.decodeFromString(request(repoPath(owner, name), token).body)

    suspend fun starred(repo: Repo, token: String): Boolean =
        request(listOf("user", "starred", repo.owner.login, repo.name), token, acceptNotFound = true).code == 204

    suspend fun setStar(repo: Repo, token: String, starred: Boolean) {
        request(listOf("user", "starred", repo.owner.login, repo.name), token,
            method = if (starred) "PUT" else "DELETE")
    }

    suspend fun branches(repo: Repo, token: String?, page: Int): Page<BranchRef> {
        val r = request(repoPath(repo.owner.login, repo.name, "branches"), token, pageQuery(page, 100))
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun tags(repo: Repo, token: String?, page: Int): Page<TagRef> {
        val r = request(repoPath(repo.owner.login, repo.name, "tags"), token, pageQuery(page, 100))
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun readmeEntry(repo: Repo, token: String?, ref: String? = null): ContentEntry? {
        val query = if (ref != null) mapOf("ref" to ref) else emptyMap()
        val r = request(repoPath(repo.owner.login, repo.name, "readme"), token, query, acceptNotFound = true)
        if (r.code == 404) return null
        return json.decodeFromString<ContentEntry>(r.body)
    }

    suspend fun readme(repo: Repo, token: String?, ref: String? = null): String? =
        readmeEntry(repo, token, ref)?.let { decodeText(it) }

    suspend fun contents(repo: Repo, path: String, token: String?, ref: String? = null): List<ContentEntry> {
        val parts = path.split('/').filter(String::isNotEmpty)
        val r = request(repoPath(repo.owner.login, repo.name, "contents") + parts, token,
            mapOf("ref" to (ref ?: repo.defaultBranch)))
        return json.decodeFromString<List<ContentEntry>>(r.body)
    }

    suspend fun fileEntry(repo: Repo, entry: ContentEntry, token: String?, ref: String? = null): ContentEntry {
        if (entry.type != "file" || entry.size > MAX_TEXT_BYTES)
            throw IOException("This file is not available as a small text file.")
        val parts = entry.path.split('/').filter(String::isNotEmpty)
        val r = request(repoPath(repo.owner.login, repo.name, "contents") + parts, token,
            mapOf("ref" to (ref ?: repo.defaultBranch)))
        val fetched = json.decodeFromString<ContentEntry>(r.body)
        decodeText(fetched)
        return fetched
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
        val payload = buildJsonObject {
            put("message", message.ifBlank { "Update $path" })
            put("content", encoded)
            put("sha", sha)
            put("branch", branch ?: repo.defaultBranch)
        }.toString()
        val parts = path.split('/').filter(String::isNotEmpty)
        request(repoPath(repo.owner.login, repo.name, "contents") + parts, token,
            method = "PUT", body = payload)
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
        val endpoint = if (pull) "pulls" else "issues"
        val r = request(repoPath(repo.owner.login, repo.name, endpoint, number.toString()), token,
            method = "PATCH", body = payload)
        return json.decodeFromString(r.body)
    }

    suspend fun comments(repo: Repo, number: Int, token: String?, page: Int): Page<WorkComment> {
        val r = request(repoPath(repo.owner.login, repo.name, "issues", number.toString(), "comments"),
            token, pageQuery(page))
        return Page(json.decodeFromString(r.body), r.next)
    }

    suspend fun createComment(repo: Repo, number: Int, token: String, body: String): WorkComment {
        val payload = buildJsonObject { put("body", body) }.toString()
        val r = request(repoPath(repo.owner.login, repo.name, "issues", number.toString(), "comments"),
            token, method = "POST", body = payload)
        return json.decodeFromString(r.body)
    }

    suspend fun updateComment(repo: Repo, commentId: Long, token: String, body: String): WorkComment {
        val payload = buildJsonObject { put("body", body) }.toString()
        val r = request(repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString()),
            token, method = "PATCH", body = payload)
        return json.decodeFromString(r.body)
    }

    suspend fun deleteComment(repo: Repo, commentId: Long, token: String) {
        request(repoPath(repo.owner.login, repo.name, "issues", "comments", commentId.toString()),
            token, method = "DELETE")
    }

    suspend fun work(repo: Repo, pulls: Boolean, state: String, token: String?, page: Int): Page<WorkItem> {
        val r = request(repoPath(repo.owner.login, repo.name, if (pulls) "pulls" else "issues"),
            token, pageQuery(page) + mapOf("state" to state, "sort" to "updated", "direction" to "desc"))
        val values = json.decodeFromString<List<WorkItem>>(r.body)
        return Page(if (pulls) values else values.filter { it.pullRequest == null }, r.next)
    }

    suspend fun releases(repo: Repo, token: String?, page: Int): Page<Release> {
        val r = request(repoPath(repo.owner.login, repo.name, "releases"), token, pageQuery(page))
        return Page(json.decodeFromString(r.body), r.next)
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
