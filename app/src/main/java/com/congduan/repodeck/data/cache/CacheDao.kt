package com.congduan.repodeck.data.cache

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

data class CacheSizeRow(
    @ColumnInfo(name = "cache_key") val key: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Int,
)

@Dao
interface CacheDao {
    @Query("SELECT * FROM response_cache WHERE scope = :scope AND cache_key = :key LIMIT 1")
    suspend fun get(scope: String, key: String): CacheEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: CacheEntry)

    @Query("UPDATE response_cache SET last_access_at = :at WHERE scope = :scope AND cache_key = :key")
    suspend fun touch(scope: String, key: String, at: Long)

    @Query("DELETE FROM response_cache WHERE scope = :scope AND cache_key = :key")
    suspend fun remove(scope: String, key: String)

    @Query("DELETE FROM response_cache WHERE scope = :scope AND cache_key = :key AND revision = :revision")
    suspend fun removeIfRevision(scope: String, key: String, revision: String)

    // substr avoids LIKE wildcard escaping issues for keys containing '_' or '%'.
    @Query("DELETE FROM response_cache WHERE scope = :scope AND substr(cache_key, 1, length(:prefix)) = :prefix")
    suspend fun removePrefix(scope: String, prefix: String)

    @Query("DELETE FROM response_cache WHERE scope = :scope")
    suspend fun clearScope(scope: String)

    @Query("DELETE FROM response_cache")
    suspend fun clearAll()

    @Query("SELECT COALESCE(SUM(size_bytes), 0) FROM response_cache WHERE scope = :scope")
    suspend fun totalBytes(scope: String): Long

    @Query("SELECT cache_key, size_bytes FROM response_cache WHERE scope = :scope ORDER BY last_access_at ASC")
    suspend fun sizesOldestFirst(scope: String): List<CacheSizeRow>

    @Query("DELETE FROM response_cache WHERE scope = :scope AND cache_key IN (:keys)")
    suspend fun deleteKeys(scope: String, keys: List<String>)
}
