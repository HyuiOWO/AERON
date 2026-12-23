package com.aeron.browser.browser

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import androidx.core.net.toUri

// Enqueue via system DownloadManager (Downloads UI + storage permissions).
// `filename` is pre-resolved by the caller (URLUtil.guessFileName).
object DownloadUtil {
    fun enqueue(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        filename: String,
    ) {
        val manager =
            context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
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
        runCatching { manager.enqueue(request) }
    }
}
