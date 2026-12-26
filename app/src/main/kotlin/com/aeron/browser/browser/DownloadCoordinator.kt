package com.aeron.browser.browser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.URLUtil
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import com.aeron.browser.AERONApplication
import kotlinx.coroutines.flow.MutableStateFlow
import uniffi.aeron_core.Storage

/**
 * WebView download entry point (v0.7.4 PR3). Pipeline for every request:
 * storage-permission gate (API < 29, legacy) -> Rust filename plan
 * ([Storage.planDownload]: sanitize/dedupe/executable-check, so the
 * ledger filename always matches the file on disk) -> dangerous-extension
 * confirmation dialog (AERONApp renders [pendingConfirmation]) -> enqueue
 * via [DownloadUtil] -> ledger row via [Storage.recordDownload]. The
 * [DownloadTracker] then owns progress from there.
 */
object DownloadCoordinator {
    var activity: ComponentActivity? = null
    var storageLauncher: ActivityResultLauncher<String>? = null

    /** A download waiting for the executable-file confirmation dialog. */
    val pendingConfirmation = MutableStateFlow<PendingDownload?>(null)

    private var pendingPermission: PendingRequest? = null

    fun onDownloadRequested(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val act = activity
            if (act != null &&
                ContextCompat.checkSelfPermission(act, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                // Stash the raw request; the grant re-enters the full
                // pipeline (plan + confirmation) exactly once.
                pendingPermission = PendingRequest(url, userAgent, contentDisposition, mimeType)
                storageLauncher?.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        val storage = storageOf(context)
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val plan = storage?.planDownload(url, guessed, mimeType ?: "")
        if (plan?.needsConfirmation == true) {
            pendingConfirmation.value =
                PendingDownload(url, userAgent, plan.filename, plan.mime)
            return
        }
        val filename = plan?.filename ?: guessed
        val resolvedMime = plan?.mime ?: (mimeType ?: "")
        enqueueNow(context, storage, url, userAgent, filename, resolvedMime)
    }

    /** User accepted the dangerous-extension confirmation dialog. */
    fun confirmPending() {
        val pending = pendingConfirmation.value ?: return
        pendingConfirmation.value = null
        val act = activity ?: return
        enqueueNow(act, storageOf(act), pending.url, pending.userAgent, pending.filename, pending.mime)
    }

    /** User dismissed the confirmation dialog — nothing was downloaded. */
    fun cancelPending() {
        pendingConfirmation.value = null
    }

    fun onStoragePermissionResult(granted: Boolean) {
        val pending = pendingPermission ?: return
        pendingPermission = null
        val act = activity ?: return
        if (granted) {
            onDownloadRequested(act, pending.url, pending.userAgent, pending.contentDisposition, pending.mimeType)
        }
    }

    private fun enqueueNow(
        context: Context,
        storage: Storage?,
        url: String,
        userAgent: String?,
        filename: String,
        mime: String,
    ) {
        val systemId = DownloadUtil.enqueue(context, url, userAgent, null, mime, filename)
        if (systemId > 0) {
            storage?.recordDownload(systemId, url, filename, mime, -1L)
            DownloadTracker.onEnqueued(systemId)
        }
    }

    private fun storageOf(context: Context): Storage? {
        val app = context.applicationContext as? AERONApplication ?: return null
        return runCatching { app.storage }.getOrNull()
    }

    private data class PendingRequest(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
    )

    data class PendingDownload(
        val url: String,
        val userAgent: String?,
        val filename: String,
        val mime: String,
    )
}
