package com.congduan.repodeck.data.cache

data class CachedResponse(
    val body: String,
    val etag: String?,
    val lastModified: String?,
    val next: Boolean,
    val revision: String,
)

/** Persistent response cache isolated by opaque scope strings; no tokens are ever stored. */
interface ResponseCache {
    suspend fun get(scope: String, key: String): CachedResponse?
    /** Stores the response and returns its unique revision, or null when it was not stored. */
    suspend fun put(scope: String, key: String, body: String, etag: String?, lastModified: String?, next: Boolean): String?
    suspend fun remove(scope: String, key: String)
    /** Deletes only the entry carrying [revision], so late cleanup cannot remove a later write. */
    suspend fun removeIfRevision(scope: String, key: String, revision: String)
    suspend fun removePrefix(scope: String, prefix: String)
    suspend fun clearScope(scope: String)
    suspend fun clearAll()
}
