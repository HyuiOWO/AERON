package com.aeron.browser.browser

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.Locale
import com.aeron.browser.AERONApplication
import com.aeron.browser.data.settings.SettingsDataStore
import com.aeron.browser.model.Tab
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap

// Chromium net error codes returned by WebResourceError.errorCode. These are not
// exposed as named constants on android.webkit.WebViewClient.
//   -3 = ERR_ABORTED        (navigation aborted / superseded by another request)
//   -2 = ERR_USER_CANCELLED (navigation cancelled, e.g. by the app)
private const val ERR_ABORTED = -3
private const val ERR_USER_CANCELLED = -2

/**
 * Owns one [WebView] per [Tab]. WebViews are created lazily and kept alive
 * (detached from the view tree when their tab is not visible) so that each
 * tab preserves its own back/forward history and scroll position.
 *
 * The active WebView is attached to the Compose tree via [getOrCreate]; the
 * manager keeps the others around until their tab is closed.
 */
class TabWebViewManager(private val context: android.content.Context) {

    /** Callbacks used to push WebView events back into the UI state. */
    interface BrowserEvents {
        fun onUrlChanged(tabId: String, url: String)
        fun onTitleChanged(tabId: String, title: String)
        fun onProgress(tabId: String, progress: Int)
        fun onPageFinished(tabId: String, url: String)
        fun onError(tabId: String)
        /** The renderer for [tabId] died; the UI should recreate its WebView. */
        fun onRenderProcessGone(tabId: String)
    }

    private val webViews = ConcurrentHashMap<String, WebView>()
    // Current page URL per tab, maintained on the main thread (load() and
    // onPageStarted) and READ from the background thread that runs
    // shouldInterceptRequest. This is the thread-safe replacement for calling
    // WebView.getUrl() from that background thread, which is what crashed the
    // app whenever a page was opened.
    private val pageUrls = ConcurrentHashMap<String, String>()
    @Volatile var events: BrowserEvents? = null

    fun getOrCreate(tab: Tab): WebView = webViews.getOrPut(tab.id) { createWebView(tab) }

    /** Navigate a tab to [url], creating its WebView if needed. */
    fun load(tab: Tab, url: String) {
        val existing = webViews[tab.id]
        pageUrls[tab.id] = url
        if (existing == null) {
            webViews[tab.id] = createWebView(tab.copy(url = url))
        } else {
            existing.loadUrl(url)
        }
    }

    fun webView(tabId: String): WebView? = webViews[tabId]

    fun goBack(id: String) {
        webViews[id]?.takeIf { it.canGoBack() }?.goBack()
    }

    fun goForward(id: String) {
        webViews[id]?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reload(id: String) = webViews[id]?.reload()
    fun stopLoading(id: String) = webViews[id]?.stopLoading()

    fun canGoBack(id: String): Boolean = webViews[id]?.canGoBack() ?: false
    fun canGoForward(id: String): Boolean = webViews[id]?.canGoForward() ?: false

    /** Inject JavaScript into a tab's WebView (used for "find in page"). */
    fun findAllAsync(id: String, query: String) = webViews[id]?.findAllAsync(query)
    fun clearMatches(id: String) = webViews[id]?.clearMatches()

    fun destroy(tabId: String) {
        webViews.remove(tabId)?.destroy()
    }

    fun destroyAll() {
        webViews.values.forEach { it.destroy() }
        webViews.clear()
    }

    /** Pause a single tab's WebView (stops JS timers / media). */
    fun pause(id: String) { webViews[id]?.onPause() }

    /** Resume a single tab's WebView. */
    fun resume(id: String) { webViews[id]?.onResume() }

    /** Pause every WebView (Activity moved to the background). */
    fun pauseAll() { webViews.values.forEach { it.onPause() } }

    /** Resume every WebView (Activity returned to the foreground). */
    fun resumeAll() { webViews.values.forEach { it.onResume() } }

    private fun createWebView(tab: Tab): WebView {
        val wv = WebView(context)
        // Fill the host container in both dimensions. Without explicit MATCH_PARENT
        // LayoutParams the WebView can be measured at the wrong size when it is
        // (re)attached to the Compose AndroidView host — pages that rely on the
        // full viewport (e.g. Speedometer) then render shifted / clipped.
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            // Privacy: don't let pages autoplay media, don't save form data.
            mediaPlaybackRequiresUserGesture = true
            saveFormData = false
            // Allow HTTPS pages to load mixed insecure content only in
            // compatibility mode (warns, but does not silently upgrade).
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            // Keep the system UA for maximum site compatibility.
        }
        wv.webViewClient = makeClient(tab.id)
        wv.webChromeClient = makeChromeClient(tab.id)
        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            (context.applicationContext as? AERONApplication)
                ?.onDownloadRequested(url, userAgent, contentDisposition, mimeType)
        }
        if (tab.url.isNotBlank()) wv.loadUrl(tab.url)
        return wv
    }

    private fun makeClient(tabId: String) = object : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            // NOTE: WebView does not reliably expose the initiator/source URL or
            // resource type for sub-resource requests. We use the page's current
            // URL as the source and "other" as the type — this catches the vast
            // majority of third-party ad/tracker domains but is not perfect
            // (see README "Known limitations"). Service-worker fetches and some
            // preloaded requests are not observable here at all.
            //
            // The MAIN FRAME is never intercepted: blocking it would blank the
            // page, and the page itself always uses its own URL as the source.
            if (request.isForMainFrame) return null
            if (!AdblockManager.adblockEnabled) return null
            val url = request.url.toString()
            // IMPORTANT: shouldInterceptRequest runs on a background thread, so
            // we must NOT touch the WebView (view.url would throw
            // CalledFromWrongThreadException / crash the app). Use the
            // thread-safe page URL captured on the main thread instead.
            val source = pageUrls[tabId] ?: url
            return if (AdblockManager.shouldBlock(url, source, "other")) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            url?.let {
                pageUrls[tabId] = it
                events?.onUrlChanged(tabId, it)
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            // Fires when the URL changes WITHOUT a full reload (SPA history
            // pushes, fragment changes, etc.). Keep the address bar in sync.
            url?.let {
                pageUrls[tabId] = it
                events?.onUrlChanged(tabId, it)
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // The renderer (a separate process) crashed or was killed. Returning
            // true tells WebView we handled it, so the host app is NOT torn down.
            // We drop the dead WebView from our maps; the UI recreates a fresh
            // one (see BrowserViewModel.onRenderProcessGone).
            webViews.remove(tabId)
            pageUrls.remove(tabId)
            events?.onRenderProcessGone(tabId)
            return true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            url?.let { events?.onPageFinished(tabId, it) }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (!request.isForMainFrame) return
            val code = error.errorCode
            // ERR_ABORTED (-3) / ERR_USER_CANCELLED (-2) are not real failures
            // (a navigation aborted or replaced by another). Do NOT show the
            // error overlay for them.
            if (code == ERR_ABORTED || code == ERR_USER_CANCELLED) return
            events?.onError(tabId)
        }

        // NOTE: we intentionally do NOT override onReceivedSslError. The default
        // WebViewClient implementation cancels the load on any SSL error, which
        // is exactly the behaviour we want (never ignore invalid certificates).
        // The android.webkit.SslError type is not resolvable against the compile
        // SDK used here, so overriding the method (which references SslError)
        // would fail to compile.

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val uri = request.url
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            // http(s) navigations are handled by the WebView itself.
            if (scheme == "http" || scheme == "https") return false
            // External / app schemes (tel:, mailto:, sms:, intent:, market:, …):
            // hand the URL to another app if one can handle it.
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                // The manager only holds the application Context, so launching an
                // activity from here requires this flag.
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                }
                // Whether we launched it or it's an unknown scheme, we "handle"
                // it so the WebView never shows an error page for it.
                true
            } catch (_: Exception) {
                true
            }
        }
    }

    private fun makeChromeClient(tabId: String) = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            events?.onProgress(tabId, newProgress)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            title?.let { events?.onTitleChanged(tabId, it) }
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
    }
}

