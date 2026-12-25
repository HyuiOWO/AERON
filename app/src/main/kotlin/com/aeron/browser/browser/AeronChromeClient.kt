package com.aeron.browser.browser

import android.graphics.Bitmap
import android.os.Message
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView

// Per-tab WebChromeClient (extracted in v0.7.2 PR2): favicon capture,
// popup gating via PopupGuard, progress/title events, the privacy
// always-deny permission policy, and HTML5 fullscreen hand-off to the
// FullscreenController through [Host].
class AeronChromeClient(
    private val tabId: String,
    private val context: android.content.Context,
    private val events: () -> TabWebViewManager.BrowserEvents?,
    private val favicons: FaviconStore,
    private val host: Host,
) : WebChromeClient() {
    interface Host {
        fun showCustomView(
            tabId: String,
            view: View,
            callback: WebChromeClient.CustomViewCallback,
        )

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

        // Privacy: never auto-grant camera / microphone / geolocation.
        override fun onPermissionRequest(request: PermissionRequest) {
            request.deny()
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String?,
            callback: android.webkit.GeolocationPermissions.Callback?,
        ) {
            callback?.invoke(origin, false, false)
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
}
