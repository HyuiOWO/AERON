package com.aeron.browser.browser

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.net.toUri

/**
 * Enqueue a download through the system [DownloadManager] so it appears in the
 * system Downloads UI and respects the user's storage permissions.
 */
object DownloadUtil {
    fun enqueue(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        val manager =
            context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
        val uri = url.toUri()
        val request = DownloadManager.Request(uri).apply {
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setTitle(sanitizeFileName(url))
            setDescription(uri.host ?: url)
            userAgent?.let { addRequestHeader("User-Agent", it) }
            setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                sanitizeFileName(url),
            )
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
        }
        runCatching { manager.enqueue(request) }
    }
}
