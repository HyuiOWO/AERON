package com.aeron.browser.browser

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import androidx.core.net.toUri

// Enqueue via system DownloadManager (Downloads UI + storage permissions).
// `filename` is the Rust-planned name (Storage.planDownload) — pass it
// verbatim so the ledger row matches the file on disk. Returns the
// DownloadManager id, or -1 when enqueueing failed.
object DownloadUtil {
    fun enqueue(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        filename: String,
    ): Long {
        val manager =
            context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return -1L
        val uri = url.toUri()
        val request =
            DownloadManager.Request(uri).apply {
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setTitle(filename)
                setDescription(uri.host ?: url)
                userAgent?.let { addRequestHeader("User-Agent", it) }
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    filename,
                )
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }
        return runCatching { manager.enqueue(request) }.getOrDefault(-1L)
    }
}
