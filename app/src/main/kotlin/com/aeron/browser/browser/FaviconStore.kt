package com.aeron.browser.browser

import android.graphics.Bitmap
import com.aeron.browser.browser.CacheManager
import java.io.File
import java.util.concurrent.Executor

// Favicon PNG persistence (v0.6.2, extracted in v0.7.2 PR2): the encode
// runs on the shared thumbnail IO executor, never on main; the 30 MB cap
// eviction stays CacheManager's job.
class FaviconStore(
    private val context: android.content.Context,
    private val io: Executor,
) {
    fun save(host: String, icon: Bitmap) {
        io.execute {
            runCatching {
                val dir = CacheManager.faviconsDir(context)
                dir.mkdirs()
                File(
                    dir,
                    host.replace("/", "_") + ".png",
                ).outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 90, it) }
                CacheManager.evictFavicons(context)
            }
        }
    }
}
