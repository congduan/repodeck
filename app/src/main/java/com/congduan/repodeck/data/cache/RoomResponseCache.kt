package com.congduan.repodeck.data.cache

import androidx.room.withTransaction
import java.util.UUID

class RoomResponseCache(
    private val db: CacheDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) : ResponseCache {
    private val dao = db.cacheDao()

    override suspend fun get(scope: String, key: String): CachedResponse? {
        val entry = dao.get(scope, key) ?: return null
        if (entry.body.isEmpty()) return null
        dao.touch(scope, key, now())
        return CachedResponse(entry.body, entry.etag, entry.lastModified, entry.next, entry.revision)
    }

    override suspend fun put(
        scope: String,
        key: String,
        body: String,
        etag: String?,
        lastModified: String?,
        next: Boolean,
    ): String? {
        val sizeBytes = body.toByteArray(Charsets.UTF_8).size
        if (!CacheBudget.shouldStore(sizeBytes)) return null
        // Eviction and replacement must be one transaction so concurrent puts cannot exceed the cap.
        return db.withTransaction {
            // The replaced row is overwritten, so its old size must not count toward the budget.
            val existing = dao.sizesOldestFirst(scope).filter { it.key != key }
            val evict = CacheBudget.evictions(existing.map { it.sizeBytes }, sizeBytes)
            if (evict > 0) dao.deleteKeys(scope, existing.take(evict).map { it.key })
            val at = now()
            val revision = UUID.randomUUID().toString()
            dao.put(CacheEntry(scope, key, body, etag, lastModified, next, at, at, sizeBytes, revision))
            revision
        }
    }

    override suspend fun remove(scope: String, key: String) = dao.remove(scope, key)
    override suspend fun removeIfRevision(scope: String, key: String, revision: String) =
        dao.removeIfRevision(scope, key, revision)
    override suspend fun removePrefix(scope: String, prefix: String) = dao.removePrefix(scope, prefix)
    override suspend fun clearScope(scope: String) = dao.clearScope(scope)
    override suspend fun clearAll() = dao.clearAll()
}
