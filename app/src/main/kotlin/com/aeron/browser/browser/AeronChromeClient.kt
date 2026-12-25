package com.aeron.browser.browser

import android.graphics.Bitmap
import android.os.Message
import android.view.View
import android.net.Uri
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

// Per-tab WebChromeClient (extracted in v0.7.2 PR2): favicon capture,
// popup gating via PopupGuard, progress/title events, HTML5 fullscreen
// hand-off to the FullscreenController, and the v0.7.2 PR4 web-feature
// surfaces (file chooser, JS dialogs, per-site permissions) — all routed
// through [Host]; this class only translates WebView callbacks.
class AeronChromeClient(
    private val tabId: String,
    private val context: android.content.Context,
    private val events: () -> TabWebViewManager.BrowserEvents?,
    private val favicons: FaviconStore,
    private val host: Host,
) : WebChromeClient() {
    interface Host {
        fun showCustomView(tabId: String, view: View, callback: WebChromeClient.CustomViewCallback)

        // The tab currently shown fullscreen, if any.
        fun fullscreenTabId(): String?

        // Tear down the fullscreen overlay (page left fullscreen and
        // Rust did not ask to keep it for PiP).
        fun cleanupFullscreen()

        // Fully transparent poster so a fullscreen <video> shows no
        // white flash.
        fun videoPoster(): Bitmap

        // Small centered spinner over black while the video surface
        // prepares (null on failure).
        fun videoLoadingView(): View?

        // File chooser (v0.7.2 PR4): the facade launches the system picker
        // and answers the callback from MainActivity.onActivityResult.
        fun onShowFileChooser(
            callback: ValueCallback<Array<Uri>>,
            acceptTypes: Array<String>,
            allowMultiple: Boolean,
        )

        // JS dialogs (v0.7.2 PR4): alert/confirm/prompt rendered by the
        // facade on the hosting Activity; the answer goes to [result].
        fun showJsDialog(
            webView: WebView,
            kind: String,
            message: String,
            defaultValue: String?,
            result: JsResult,
        )

        // Per-site permissions (v0.7.2 PR4): decisions come from the
        // Rust-parsed store behind the VM; "ask" prompts via answer.
        fun permissionDecision(origin: String, resource: String): String

        fun onPermissionPrompt(
            origin: String,
            resources: List<String>,
            answer: (granted: Boolean, remember: Boolean) -> Unit,
        )
    }

    // Favicon cache by domain (v0.6.2 PR3): PNG encode runs on thumbIo,
    // never on main; eviction is CacheManager's job (30 MB cap).
    override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
        try {
            val host =
                uniffi.aeron_core.displayHost(
                    view.url ?: "",
                )
            ; if (icon != null &&
                host.isNotBlank()
            ) {
                favicons.save(host, icon)
            }
        } catch (
            t: Throwable,
        ) {
            android.util.Log.e("AeronChromeClient", "favicon save failed", t)
        }
    }

    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message,
    ): Boolean = PopupGuard.handle(
        context,
        tabId,
        view,
        isUserGesture,
        resultMsg,
    ) { url -> events()?.onPopupBlocked(tabId, url) }

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        events()?.onProgress(tabId, newProgress)
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        title?.let { events()?.onTitleChanged(tabId, it) }
    }

    // Per-site permissions (v0.7.2 PR4): stored decisions answer silently;
    // anything still "ask" prompts the user. Unknown resources and
    // unparsable origins deny — nothing is ever granted by default. A
    // stored deny on any requested resource denies the whole request
    // without prompting (the earlier block stands).
    override fun onPermissionRequest(request: PermissionRequest) {
        try {
            val origin =
                uniffi.aeron_core.originOf(request.origin?.toString() ?: "")
            val wanted =
                request.resources.mapNotNull { res ->
                    when (res) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "microphone"
                        else -> null
                    }
                }
            if (origin.isEmpty() || wanted.isEmpty()) {
                request.deny()
                return
            }
            val ask = wanted.filter { host.permissionDecision(origin, it) == "ask" }
            val anyDeny = wanted.any { host.permissionDecision(origin, it) == "deny" }
            when {
                anyDeny -> request.deny()
                ask.isEmpty() -> request.grant(request.resources)
                else ->
                    host.onPermissionPrompt(origin, ask) { granted, _ ->
                        if (granted) {
                            request.grant(request.resources)
                        } else {
                            request.deny()
                        }
                    }
            }
        } catch (t: Throwable) {
            android.util.Log.e("AeronChromeClient", "permission request failed", t)
            runCatching { request.deny() }
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: android.webkit.GeolocationPermissions.Callback?,
    ) {
        try {
            val canonical = uniffi.aeron_core.originOf(origin ?: "")
            if (canonical.isEmpty() || callback == null) {
                callback?.invoke(origin, false, false)
                return
            }
            when (host.permissionDecision(canonical, "location")) {
                "allow" -> callback.invoke(origin, true, false)
                "deny" -> callback.invoke(origin, false, false)
                else ->
                    host.onPermissionPrompt(canonical, listOf("location")) { granted, _ ->
                        callback.invoke(origin, granted, false)
                    }
            }
        } catch (t: Throwable) {
            android.util.Log.e("AeronChromeClient", "geolocation prompt failed", t)
            runCatching { callback?.invoke(origin, false, false) }
        }
    }

    // File uploads (v0.7.2 PR4): the facade launches ACTION_GET_CONTENT
    // and feeds the picker result back into the callback.
    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean {
        try {
            host.onShowFileChooser(
                filePathCallback,
                fileChooserParams.acceptTypes ?: arrayOf("*/*"),
                fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE,
            )
        } catch (t: Throwable) {
            android.util.Log.e("AeronChromeClient", "file chooser failed", t)
            runCatching { filePathCallback.onReceiveValue(null) }
        }
        return true
    }

    // JavaScript dialogs (v0.7.2 PR4): rendered by the facade on the
    // hosting Activity; true = the JsResult is answered asynchronously.
    override fun onJsAlert(
        view: WebView,
        url: String?,
        message: String?,
        result: JsResult?,
    ): Boolean {
        val r = result ?: return false
        host.showJsDialog(view, "alert", message ?: "", null, r)
        return true
    }

    override fun onJsConfirm(
        view: WebView,
        url: String?,
        message: String?,
        result: JsResult?,
    ): Boolean {
        val r = result ?: return false
        host.showJsDialog(view, "confirm", message ?: "", null, r)
        return true
    }

    override fun onJsPrompt(
        view: WebView,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: JsPromptResult?,
    ): Boolean {
        val r = result ?: return false
        host.showJsDialog(view, "prompt", message ?: "", defaultValue, r)
        return true
    }

    // Video fullscreen (v0.7.1): hand the page's custom view to the
    // manager, which overlays it on the Activity window.
    override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        host.showCustomView(tabId, view, callback)
    }

    override fun onHideCustomView() {
        // v0.7.2 PiP fix: the page leaves fullscreen when the window
        // shrinks into PiP. Rust decides whether the overlay must
        // survive (PiP entering/active); only then is cleanup skipped.
        val tab = host.fullscreenTabId()
        val keep =
            tab != null &&
                events()?.onPageExitedFullscreen(tab) == true
        if (!keep) host.cleanupFullscreen()
    }

    override fun getDefaultVideoPoster(): Bitmap = host.videoPoster()

    override fun getVideoLoadingProgressView(): View? = host.videoLoadingView()
}
