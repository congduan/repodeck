package com.congduan.repodeck.data.cache

/** In-memory cache test double that also records invalidation calls. */
class FakeResponseCache : ResponseCache {
    private data class EntryKey(val scope: String, val key: String)

    private val entries = mutableMapOf<EntryKey, CachedResponse>()
    private var revisionCounter = 0

    private fun nextRevision(): String = "rev-${++revisionCounter}"
    var clearAllCalled: Boolean = false
    var failClearScope: Boolean = false
    var failClearAll: Boolean = false
    val clearedScopes = mutableListOf<String>()
    val removedPrefixes = mutableListOf<String>()
    val removedKeys = mutableListOf<String>()
    /** Optional hook invoked before a put stores its entry, for concurrency tests. */
    var onPut: (suspend (String, String) -> Unit)? = null

    fun seed(
        scope: String,
        key: String,
        body: String,
        etag: String? = null,
        lastModified: String? = null,
        next: Boolean = false,
    ) {
        synchronized(this) {
            entries[EntryKey(scope, key)] = CachedResponse(body, etag, lastModified, next, nextRevision())
        }
    }

    fun snapshot(scope: String, key: String): CachedResponse? = synchronized(this) {
        entries[EntryKey(scope, key)]?.copy()
    }

    fun keys(scope: String): Set<String> = synchronized(this) {
        entries.keys.filter { it.scope == scope }.map { it.key }.toSet()
    }

    fun isEmpty(scope: String): Boolean = keys(scope).isEmpty()

    override suspend fun get(scope: String, key: String): CachedResponse? = synchronized(this) {
        entries[EntryKey(scope, key)]?.copy()
    }

    override suspend fun put(
        scope: String,
        key: String,
        body: String,
        etag: String?,
        lastModified: String?,
        next: Boolean,
    ): String {
        onPut?.invoke(scope, key)
        return synchronized(this) {
            val revision = nextRevision()
            entries[EntryKey(scope, key)] = CachedResponse(body, etag, lastModified, next, revision)
            revision
        }
    }

    override suspend fun remove(scope: String, key: String) {
        synchronized(this) {
            entries.remove(EntryKey(scope, key))
            removedKeys += key
        }
    }

    override suspend fun removeIfRevision(scope: String, key: String, revision: String) {
        synchronized(this) {
            val entryKey = EntryKey(scope, key)
            if (entries[entryKey]?.revision == revision) {
                entries.remove(entryKey)
                removedKeys += key
            }
        }
    }

    override suspend fun removePrefix(scope: String, prefix: String) {
        synchronized(this) {
            removedPrefixes += prefix
            val matches = entries.keys.filter { it.scope == scope && it.key.startsWith(prefix) }
            matches.forEach { entries.remove(it) }
        }
    }

    override suspend fun clearScope(scope: String) {
        synchronized(this) {
            if (failClearScope) throw IllegalStateException("cache clear failed")
            clearedScopes += scope
            val matches = entries.keys.filter { it.scope == scope }
            matches.forEach { entries.remove(it) }
        }
    }

    override suspend fun clearAll() {
        synchronized(this) {
            if (failClearAll) throw IllegalStateException("cache clear failed")
            clearAllCalled = true
            entries.clear()
        }
    }
}
