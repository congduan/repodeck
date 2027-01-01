package com.congduan.repodeck.data.cache

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Room
import androidx.room.RoomDatabase

@Entity(tableName = "response_cache", primaryKeys = ["scope", "cache_key"])
data class CacheEntry(
    val scope: String,
    @ColumnInfo(name = "cache_key") val key: String,
    val body: String,
    val etag: String?,
    @ColumnInfo(name = "last_modified") val lastModified: String?,
    val next: Boolean,
    @ColumnInfo(name = "stored_at") val storedAt: Long,
    @ColumnInfo(name = "last_access_at") val lastAccessAt: Long,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Int,
    val revision: String,
)

@Database(entities = [CacheEntry::class], version = 1, exportSchema = false)
abstract class CacheDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao

    companion object {
        @Volatile private var instance: CacheDatabase? = null

        fun get(context: Context): CacheDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CacheDatabase::class.java,
                    "repodeck-cache.db",
                ).build().also { instance = it }
            }
    }
}
