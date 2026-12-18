package com.aeron.browser.browser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.URLUtil
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat

/**
 * Coordinates a download requested from a WebView with the storage permissions
 * required on older Android versions.
 *
 * On API < 29 writing into the shared Downloads directory needs
 * [Manifest.permission.WRITE_EXTERNAL_STORAGE]; if it is missing we stash the
 * pending download and ask the foreground [activity] for it, then resume once
 * granted. On API >= 29 scoped storage lets [DownloadManager] write there
 * without any permission, so we proceed immediately.
 */
object DownloadCoordinator {

    var activity: ComponentActivity? = null
    var storageLauncher: ActivityResultLauncher<String>? = null
    private var pending: Pending? = null

    fun onDownloadRequested(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val act = activity
            if (act != null &&
                ContextCompat.checkSelfPermission(act, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                pending = Pending(url, userAgent, contentDisposition, mimeType, filename)
                storageLauncher?.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        DownloadUtil.enqueue(context, url, userAgent, contentDisposition, mimeType, filename)
    }

    fun onStoragePermissionResult(granted: Boolean) {
        val p = pending ?: return
        pending = null
        if (granted && activity != null) {
            DownloadUtil.enqueue(activity!!, p.url, p.userAgent, p.contentDisposition, p.mimeType, p.filename)
        }
    }

    private data class Pending(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
        val filename: String,
    )
}
