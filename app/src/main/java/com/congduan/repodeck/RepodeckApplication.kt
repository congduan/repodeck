package com.congduan.repodeck

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.congduan.repodeck.data.cache.CacheDatabase
import com.congduan.repodeck.data.cache.ResponseCache
import com.congduan.repodeck.data.cache.RoomResponseCache

/** Caps image memory and disk usage for Markdown and avatar images. */
class RepodeckApplication : Application(), ImageLoaderFactory {
    val responseCache: ResponseCache by lazy { RoomResponseCache(CacheDatabase.get(this)) }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.10)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(48L * 1024 * 1024)
                    .build()
            }
            .components {
                // Coil has no built-in SVG support; README logos and badges are often SVG.
                add(SvgDecoder.Factory())
            }
            .build()
}
