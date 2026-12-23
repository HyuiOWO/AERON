package com.aeron.browser.browser

import android.content.Context
import android.util.Log
import uniffi.aeron_core.Storage
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// Filter-list file downloads (split from AdblockManager in v0.6.3 PR4):
// HTTP with 15s timeouts, retry+backoff, ETag/Last-Modified caching.
// Errors are persisted as language-neutral codes (NO_URL / EMPTY_BODY /
// HTTP_<code> / NETWORK_ERROR) and translated by the settings UI (v0.6.3
// PR3); content validation happens in Rust when the engine rebuilds.
object FilterListDownloader {
    private const val TAG = "FilterListDownloader"

    internal var storage: Storage? = null

    fun downloadInto(
        app: Context,
        id: String,
        url: String,
    ): String {
        val st = storage
        if (url.isBlank()) {
            st?.setSetting("filter_${id}_error", "NO_URL")
            return "error"
        }
        val f = FilterListRegistry.file(app, id)
        var err: Throwable? = null
        for (a in 0..2) {
            try {
                val c =
                    (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15_000
                        readTimeout =
                            15_000
                        instanceFollowRedirects = true
                        st
                            ?.getSetting(
                                "filter_${id}_etag",
                            )?.takeIf { it.isNotBlank() }
                            ?.let { setRequestProperty("If-None-Match", it) }
                        st
                            ?.getSetting(
                                "filter_${id}_lastmod",
                            )?.takeIf { it.isNotBlank() }
                            ?.let { setRequestProperty("If-Modified-Since", it) }
                    }
                val code = c.responseCode
                if (code ==
                    HttpURLConnection.HTTP_NOT_MODIFIED
                ) {
                    st?.setSetting("filter_${id}_updated", System.currentTimeMillis().toString())
                    return "not-modified"
                }
                if (code != 200) {
                    st?.setSetting("filter_${id}_error", "HTTP_$code")
                    return "error"
                }
                val bytes = c.inputStream.readBytes()
                if (bytes.isEmpty()) {
                    st?.setSetting("filter_${id}_error", "EMPTY_BODY")
                    return "error"
                }
                c.getHeaderField("ETag")?.let { st?.setSetting("filter_${id}_etag", it) }
                c.getHeaderField("Last-Modified")?.let { st?.setSetting("filter_${id}_lastmod", it) }
                val tmp = File(f.parentFile, "$id.txt.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(f)) tmp.copyTo(f, overwrite = true)
                st?.setSetting("filter_${id}_updated", System.currentTimeMillis().toString())
                st?.setSetting("filter_${id}_error", "")
                return "ok"
            } catch (e: Throwable) {
                err = e
                if (a < 2) Thread.sleep(1_000L shl a)
            }
        }
        Log.e(TAG, "download $id failed", err)
        st?.setSetting("filter_${id}_error", "NETWORK_ERROR")
        return "error"
    }
}
