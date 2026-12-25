package com.aeron.browser.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebView

// startActivityForResult code for the WebView file chooser (v0.7.2 PR4);
// MainActivity forwards every result to the facade, which filters.
internal const val FILE_CHOOSER_REQUEST = 4211

// Web-feature execution (v0.7.2 PR4): file-chooser launch + result
// plumbing, JS alert/confirm/prompt dialogs on the hosting Activity, and
// system-framework printing. Pure platform execution — permission
// decisions live in Rust behind the VM (see BrowserEvents).
class WebFeatureActions(
    private val activity: () -> Activity?,
) {
    // At most one picker pending; a new one cancels the previous callback.
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null


    fun handleFileChooser(
        callback: ValueCallback<Array<Uri>>,
        acceptTypes: Array<String>,
        allowMultiple: Boolean,
    ) {
        cancelPending()
        pendingFileCallback = callback
        val act = activity()
        if (act == null) {
            cancelPending()
            return
        }
        try {
            val picker =
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = acceptTypes.firstOrNull { it.isNotBlank() } ?: "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                }
            act.startActivityForResult(Intent.createChooser(picker, null), FILE_CHOOSER_REQUEST)
        } catch (t: Throwable) {
            android.util.Log.e("WebFeatureActions", "file chooser launch failed", t)
            cancelPending()
        }
    }

    // Result sink wired from MainActivity.onActivityResult.
    fun onFileChooserResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != FILE_CHOOSER_REQUEST) return
        val callback = pendingFileCallback
        pendingFileCallback = null
        if (callback == null) return
        if (resultCode != Activity.RESULT_OK || data == null) {
            runCatching { callback.onReceiveValue(null) }
            return
        }
        val uris = mutableListOf<Uri>()
        data.data?.let { uris.add(it) }
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }
        runCatching {
            callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        }
    }

    // Cancel a pending picker, if any (tab teardown on the facade calls
    // this so a dead WebView never waits on a system picker).
    fun cancelPending() {
        val callback = pendingFileCallback
        pendingFileCallback = null
        if (callback != null) runCatching { callback.onReceiveValue(null) }
    }

    // alert/confirm/prompt on the hosting Activity (framework dialog: the
    // WebView runs on the main thread, so no posting is needed). Exactly
    // one JsResult answer wins; later dismiss/cancel noise is dropped.
    fun showJsDialog(
        webView: WebView,
        kind: String,
        message: String,
        defaultValue: String?,
        result: JsResult,
    ) {
        val act = activity()
        if (act == null) {
            runCatching { result.cancel() }
            return
        }
        try {
            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            fun resolve(block: () -> Unit) {
                if (done.compareAndSet(false, true)) runCatching(block)
            }
            val builder = android.app.AlertDialog.Builder(act)
            builder.setTitle(uniffi.aeron_core.displayHost(webView.url ?: ""))
            builder.setMessage(message)
            var input: android.widget.EditText? = null
            if (kind == "prompt") {
                val et = android.widget.EditText(act)
                et.setText(defaultValue ?: "")
                input = et
                builder.setView(et)
            }
            builder.setPositiveButton(android.R.string.ok) { _, _ ->
                resolve {
                    // Only JsPromptResult carries the entered text back.
                    val text = input?.text?.toString() ?: ""
                    if (result is android.webkit.JsPromptResult) {
                        result.confirm(text)
                    } else {
                        result.confirm()
                    }
                }
            }
            if (kind != "alert") {
                builder.setNegativeButton(android.R.string.cancel) { _, _ ->
                    resolve { result.cancel() }
                }
            }
            builder.setOnCancelListener { resolve { result.cancel() } }
            builder.setCancelable(true)
            builder.show()
        } catch (t: Throwable) {
            android.util.Log.e("WebFeatureActions", "js dialog failed", t)
            runCatching { result.cancel() }
        }
    }

    // Print / save-as-PDF through the system print framework (v0.7.2 PR4);
    // the platform routes to printers or the "Save as PDF" virtual printer.
    fun printPage(wv: WebView) {
        try {
            val act = activity() ?: return
            val pm =
                act.getSystemService(android.print.PrintManager::class.java) ?: return
            val jobName = wv.title?.takeIf { it.isNotBlank() } ?: "AERON"
            val adapter = wv.createPrintDocumentAdapter(jobName)
            pm.print(jobName, adapter, android.print.PrintAttributes.Builder().build())
        } catch (t: Throwable) {
            android.util.Log.e("WebFeatureActions", "print failed", t)
        }
    }
}
