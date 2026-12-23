package com.aeron.browser.browser

import android.content.Context
import android.util.Log
import uniffi.aeron_core.CacheEntry
import uniffi.aeron_core.Storage
import uniffi.aeron_core.cacheEvictions
import uniffi.aeron_core.cacheTotalSize
import java.io.File

// On-disk cache bookkeeping (v0.6.2 PR3). Platform glue ONLY: Kotlin walks
// the directories and deletes files; every size total and eviction decision
// is computed by the Rust core (cache_total_size / cache_evictions) from
// the {name, size, last_used_ms} triples reported here. Settings live in
// Rust storage; the @Volatile copies are read on hot paths (WebView cache
// mode) without touching SQLite.
object CacheManager {
    private const val TAG = "CacheManager"
    const val THUMB_CAP_BYTES = 30L * 1024 * 1024

    @Volatile var allowSavedPages = true

    @Volatile var maxCacheMb = 250L

    fun thumbsDir(ctx: Context): File = File(ctx.cacheDir, "thumbs")

    fun faviconsDir(ctx: Context): File = File(ctx.cacheDir, "favicons")

    fun bind(storage: Storage) {
        runCatching {
            allowSavedPages = storage.getSetting("allow_saved_pages")?.toBooleanStrictOrNull() ?: true
            maxCacheMb = storage.getSetting("cache_max_mb")?.toLongOrNull()?.coerceIn(10, 2_000) ?: 250L
        }
    }

    fun setAllowSavedPages(
        storage: Storage?,
        v: Boolean,
    ) {
        allowSavedPages = v
        runCatching { storage?.setSetting("allow_saved_pages", v.toString()) }
    }

    fun setMaxCacheMb(
        storage: Storage?,
        mb: Long,
    ) {
        maxCacheMb = mb
        runCatching { storage?.setSetting("cache_max_mb", mb.toString()) }
    }

    fun entries(dir: File): List<CacheEntry> =
        try {
            dir.listFiles()?.map { CacheEntry(it.name, it.length(), it.lastModified()) } ?: emptyList()
        } catch (t: Throwable) {
            Log.e(TAG, "entries ${dir.name}", t)
            emptyList()
        }

    fun totalSize(dir: File): Long =
        try {
            cacheTotalSize(entries(dir))
        } catch (t: Throwable) {
            Log.e(TAG, "totalSize ${dir.name}", t)
            0L
        }

    fun dirSize(f: File): Long =
        try {
            when {
                !f.exists() -> 0L
                f.isFile -> f.length()
                else -> f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }
        } catch (t: Throwable) {
            0L
        }

    // Effective thumbnail budget: the 30 MB preview cap, further bounded by
    // the user-configured overall cache budget.
    private fun thumbCap(): Long = minOf(THUMB_CAP_BYTES, maxCacheMb * 1024 * 1024)

    fun evictThumbs(ctx: Context) = evict(thumbsDir(ctx), thumbCap())

    fun evictFavicons(ctx: Context) = evict(faviconsDir(ctx), THUMB_CAP_BYTES)

    fun evict(
        dir: File,
        capBytes: Long,
    ) {
        try {
            val dead = cacheEvictions(entries(dir), capBytes)
            var n = 0
            for (name in dead) if (File(dir, name).delete()) n++
            if (n > 0) Log.i(TAG, "evicted $n file(s) from ${dir.name}")
        } catch (t: Throwable) {
            Log.e(TAG, "evict ${dir.name}", t)
        }
    }

    fun clearDir(dir: File): Int {
        var n = 0
        try {
            dir.listFiles()?.forEach { if (it.delete()) n++ }
        } catch (t: Throwable) {
            Log.e(TAG, "clearDir ${dir.name}", t)
        }
        return n
    }
}
