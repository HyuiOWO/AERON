package com.aeron.browser.browser

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.aeron.browser.AERONApplication
import uniffi.aeron_core.TabState
import java.io.*
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

// Chromium net error codes returned by WebResourceError.errorCode. These are not
// exposed as named constants on android.webkit.WebViewClient.
//   -3 = ERR_ABORTED        (navigation aborted / superseded by another request)
//   -2 = ERR_USER_CANCELLED (navigation cancelled, e.g. by the app)
private const val ERR_ABORTED = -3
private const val ERR_USER_CANCELLED = -2

// Reads the first <video> shape on the page ('portrait' / 'landscape' / '');
// runs on the WebView's JS engine, result arrives via the evaluateJavascript
// callback on the main thread (v0.7.1 fullscreen orientation choice).
private const val PORTRAIT_VIDEO_JS =
    "(function(){var v=document.querySelector('video');if(!v)return '';" +
        "return v.videoHeight>v.videoWidth?'portrait':'landscape';})()"

// Owns one WebView per tab (Rust TabState metadata). WebViews are created
// lazily and kept alive (detached when their tab is not visible) so each tab
// preserves its back/forward history and scroll position. The active WebView
// attaches via getOrCreate; others stay until their tab is closed.
class TabWebViewManager(private val context: android.content.Context) {
    // Callbacks used to push WebView events back into the UI state.
    interface BrowserEvents {
        fun onPageStarted(tabId: String, url: String)

        fun onUrlChanged(tabId: String, url: String)

        fun onTitleChanged(tabId: String, title: String)

        fun onProgress(tabId: String, progress: Int)

        fun onPageFinished(tabId: String, url: String)

        fun onError(tabId: String)

        fun onPageScrolled(tabId: String, y: Int)

        // A fresh preview file landed for [tabId] (background capture done).
        fun onThumbnailReady(tabId: String)

        // The renderer for [tabId] died; the UI should recreate its WebView.
        fun onRenderProcessGone(tabId: String)

        // A non-gesture window.open was blocked as a popup (v0.6.3 PR2).
        fun onPopupBlocked(tabId: String, url: String)

        // Find in page (v0.7.0): the platform search finished a round; Rust
        // keeps the counts. Default no-op so simple fakes stay valid.
        fun onFindResult(tabId: String, current: Int, total: Int) {}

        // Video fullscreen (v0.7.1): the platform custom view appeared /
        // disappeared for [tabId]; Rust keeps the marker + Back priority.
        fun onVideoFullscreenEntered(tabId: String) {}

        fun onVideoFullscreenExited(tabId: String) {}
    }

    // Hosting Activity for window/decor operations (fullscreen, PiP),
    // wired by MainActivity; null before first creation / after destroy.
    @Volatile var activityRef: Activity? = null

    // HTML5 fullscreen custom-view state (v0.7.1). Main-thread only: the
    // WebChromeClient callbacks and every mutator below run there.
    private var fsView: View? = null
    private var fsCallback: WebChromeClient.CustomViewCallback? = null
    private var fsContainer: FrameLayout? = null
    private var fsTabId: String? = null
    private var fsPrevOrientation: Int =
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    private val webViews = ConcurrentHashMap<String, WebView>()

    // Current page URL per tab, maintained on the main thread (load() and
    // onPageStarted) and READ from the background thread that runs
    // shouldInterceptRequest. This is the thread-safe replacement for calling
    // WebView.getUrl() from that background thread, which is what crashed the
    // app whenever a page was opened.
    private val pageUrls = ConcurrentHashMap<String, String>()

    @Volatile var events: BrowserEvents? = null

    fun getOrCreate(tab: TabState): WebView = webViews.getOrPut(tab.id) { createWebView(tab) }

    /** Navigate a tab to [url], creating its WebView if needed. */
    fun load(tab: TabState, url: String) {
        val existing = webViews[tab.id]
        pageUrls[tab.id] = url
        if (existing == null) {
            webViews[tab.id] = createWebView(tab.copy(url = url))
        } else {
            applyCacheMode(tab.id, existing)
            existing.loadUrl(url)
        }
    }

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

    fun destroy(tabId: String) {
        if (fsTabId == tabId) {
            // Exit synchronously on the main thread so no black overlay can
            // outlive its tab; other threads hop over via the handler.
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                exitFullscreen()
            } else {
                mainHandler.post { exitFullscreen() }
            }
        }
        pendingCaptures.remove(tabId)?.let { mainHandler.removeCallbacks(it) }
        val dead = webViews.remove(tabId)
        cosmeticInjector.detach(tabId)
        val wasIncognito =
            incognitoTabs.remove(tabId) == true
        mainHandler.post {
            runCatching {
                if (wasIncognito) {
                    dead?.clearCache(true)
                    dead?.clearHistory()
                }
                dead?.destroy()
            }
        }
        pageUrls.remove(tabId)
        findGenerations.remove(tabId)
        defaultUas.remove(tabId)
        desktopTabs.remove(tabId)
        thumbIo.execute {
            try {
                thumbsDir().listFiles()?.forEach { if (it.name.startsWith("$tabId-")) it.delete() }
            } catch (
                t: Throwable,
            ) {
                android.util.Log.e("TabWebViewManager", "thumb cleanup failed", t)
            }
        }
    }

    private val thumbIo = Executors.newSingleThreadExecutor()

    private fun thumbsDir(): File = File(context.cacheDir, "thumbs")

    // Preview file for a Rust-issued thumbnail key (tab grid). The file may
    // not exist yet — callers fall back to a placeholder.
    fun thumbnailFile(thumbKey: String): File = File(thumbsDir(), thumbKey.replace("/", "_") + ".webp")

    // Thumbnail capture (v0.6.2 hotfix - thread split): all WebView/View
    // reads happen on the MAIN thread (WebView methods throw
    // CalledFromWrongThreadException off-main; running the 600ms debounce
    // on "aeron-thumb" crashed the app after every PageFinished). Only
    // PixelCopy/crop/encode/write run on captureHandler/thumbIo, using the
    // main-thread snapshot (CaptureSnap) - never the WebView. Posting
    // onThumbnailReady back to main keeps VM/Rust dispatch on one thread.
    // Every step is try/catch-wrapped: a failed capture leaves the
    // placeholder, it must never crash the app. Never WebView.draw on the
    // main thread, so the tab grid/switching cannot jank. Pixels are
    // scaled by one uniform factor (from the width) and top-cropped into
    // a pooled 360x270 (4:3) bitmap, written as WEBP on thumbIo.
    // PageFinished asks for a debounced capture (~600ms idle, main
    // looper); switching away and app background capture immediately.

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    // Per-tab incognito flags + WebView cache policy (v0.6.2 PR3): the mode
    // string comes from Rust cache_mode_for(url, online, incognito,
    // allow_saved); Kotlin only maps it to WebSettings constants, on main.
    private val incognitoTabs = ConcurrentHashMap<String, Boolean>()

    private fun isOnline(): Boolean = try {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val net = cm?.activeNetwork
        val caps =
            if (net !=
                null
            ) {
                cm.getNetworkCapabilities(net)
            } else {
                null
            }
        ; caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) ==
            true
    } catch (t: Throwable) {
        true
    }

    fun isSavedCopy(tabId: String): Boolean =
        !isOnline() && incognitoTabs[tabId] != true && CacheManager.allowSavedPages

    fun refreshCacheModes() {
        mainHandler.post {
            try {
                webViews.forEach { (id, wv) -> applyCacheMode(id, wv) }
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "refreshCacheModes failed", t)
            }
        }
    }

    fun allWebViews(): List<WebView> = webViews.values.toList()

    fun allowPopupOnce(tabId: String) = PopupGuard.allowOnce(tabId)

    // Find in page (v0.7.0): Rust owns the bar state and supplies the query
    // variants (as typed, then diacritic-stripped); this runs the platform
    // WebView find on the main thread, trying variants in order until one
    // matches, then reports (current, total) via BrowserEvents.onFindResult.
    // A per-tab generation guards against stale listener callbacks from a
    // superseded search. All steps are posted to the main handler and
    // wrapped in try/catch (a find failure must never crash browsing).
    private val findGenerations = ConcurrentHashMap<String, Int>()

    // Desktop mode (v0.7.0): the platform UA captured before any override,
    // and the applied flag per tab. Rust decides per host (user_agent_for);
    // Kotlin only stores the platform string and applies the result.
    private val defaultUas = ConcurrentHashMap<String, String>()
    private val desktopTabs = ConcurrentHashMap<String, Boolean>()

    fun setDesktopMode(tabId: String, enabled: Boolean) {
        mainHandler.post {
            try {
                desktopTabs[tabId] = enabled
                val wv = webViews[tabId] ?: return@post
                val platformUa = defaultUas[tabId] ?: wv.settings.userAgentString ?: ""
                wv.settings.userAgentString = uniffi.aeron_core.userAgentFor(platformUa, enabled)
                wv.settings.useWideViewPort = true
                wv.settings.loadWithOverviewMode = true
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "setDesktopMode failed", t)
            }
        }
    }

    fun findInPage(tabId: String, queries: List<String>) {
        mainHandler.post {
            try {
                val wv = webViews[tabId] ?: return@post
                if (queries.isEmpty()) {
                    events?.onFindResult(tabId, 0, 0)
                    return@post
                }
                val generation =
                    findGenerations.merge(tabId, 1) { old, _ -> old + 1 } ?: 1
                findInWebView(tabId, wv, queries, 0, generation)
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "findInPage failed", t)
            }
        }
    }

    private fun findInWebView(tabId: String, wv: WebView, queries: List<String>, index: Int, generation: Int) {
        if (index >= queries.size) {
            events?.onFindResult(tabId, 0, 0)
            return
        }
        wv.setFindListener(
            object : WebView.FindListener {
                override fun onFindResultReceived(activeMatchOrdinal: Int, numberOfMatches: Int, isDone: Boolean) {
                    try {
                        if (!isDone) return
                        if (findGenerations[tabId] != generation) return
                        if (numberOfMatches > 0) {
                            events?.onFindResult(tabId, activeMatchOrdinal + 1, numberOfMatches)
                        } else {
                            findInWebView(tabId, wv, queries, index + 1, generation)
                        }
                    } catch (t: Throwable) {
                        android.util.Log.e("TabWebViewManager", "find listener failed", t)
                    }
                }
            },
        )
        wv.findAllAsync(queries[index])
    }

    fun findNextInPage(tabId: String, forward: Boolean) {
        mainHandler.post {
            try {
                webViews[tabId]?.findNext(forward)
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "findNext failed", t)
            }
        }
    }

    fun clearFind(tabId: String) {
        mainHandler.post {
            try {
                findGenerations.merge(tabId, 1) { old, _ -> old + 1 }
                webViews[tabId]?.apply {
                    clearMatches()
                    setFindListener(null)
                }
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "clearFind failed", t)
            }
        }
    }

    private fun applyCacheMode(id: String, wv: WebView) {
        try {
            val mode =
                try {
                    uniffi.aeron_core.cacheModeFor(
                        wv.url ?: "",
                        isOnline(),
                        incognitoTabs[id] == true,
                        CacheManager.allowSavedPages,
                    )
                } catch (
                    t: Throwable,
                ) {
                    "default"
                }
            ; wv.settings.cacheMode =
                when (mode) {
                    "no_cache" -> WebSettings.LOAD_NO_CACHE
                    "cache_else_network" -> WebSettings.LOAD_CACHE_ELSE_NETWORK
                    else -> WebSettings.LOAD_DEFAULT
                }
        } catch (
            t: Throwable,
        ) {
            android.util.Log.e("TabWebViewManager", "applyCacheMode failed", t)
        }
    }

    init {
        try {
            context.getSystemService(android.net.ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(n: android.net.Network) {
                        refreshCacheModes()
                    }

                    override fun onLost(n: android.net.Network) {
                        refreshCacheModes()
                    }
                },
            )
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "network callback failed", t)
        }
    }

    private val captureThread = android.os.HandlerThread("aeron-thumb").apply { start() }
    private val captureHandler = android.os.Handler(captureThread.looper)

    private data class CaptureSnap(
        val window: android.view.Window,
        val decorW: Int,
        val decorH: Int,
        val viewW: Int,
        val locX: Int,
        val locY: Int,
        val id: String,
        val key: String,
    )

    private val pendingCaptures = ConcurrentHashMap<String, Runnable>()
    private val bitmapPool = ArrayDeque<Bitmap>()

    // Set by the ViewModel: (tabId, thumbKey) of the foreground tab, captured
    // when the app backgrounds (see pauseAll). Null before VM init.
    var foregroundThumb: (() -> Pair<String, String>?)? = null
    private val cosmeticInjector = CosmeticInjector({ id -> pageUrls[id] }, mainHandler)

    private fun obtainBitmap(w: Int, h: Int): Bitmap = synchronized(bitmapPool) {
        bitmapPool.firstOrNull { it.width == w && it.height == h }?.also { bitmapPool.remove(it) }
    } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

    private fun recycleBitmap(b: Bitmap) {
        synchronized(bitmapPool) {
            if (bitmapPool.size <
                3
            ) {
                bitmapPool.add(b)
            } else {
                b.recycle()
            }
        }
    }

    /** Debounced idle-time capture (600ms after the request, per tab). */
    fun scheduleCapture(id: String, thumbKey: String) {
        try {
            pendingCaptures.remove(id)?.let { mainHandler.removeCallbacks(it) }
            val r =
                Runnable {
                    pendingCaptures.remove(id)
                    captureThumbnail(id, thumbKey)
                }
            pendingCaptures[id] =
                r
            mainHandler.postDelayed(r, 600)
        } catch (
            t: Throwable,
        ) {
            android.util.Log.e("TabWebViewManager", "scheduleCapture failed", t)
        }
    }

    /** Capture now: WebView state snapshotted on main, PixelCopy on the capture thread; failures skip, never crash. */
    fun captureThumbnail(id: String, thumbKey: String) {
        try {
            mainHandler.post { captureOnMain(id, thumbKey) }
        } catch (
            t: Throwable,
        ) {
            android.util.Log.e("TabWebViewManager", "captureThumbnail failed", t)
        }
    }

    private fun captureOnMain(id: String, thumbKey: String) {
        try {
            val wv =
                webViews[id] ?: return
            if (thumbKey.isEmpty() ||
                wv.width <= 0 ||
                wv.height <= 0 ||
                pageUrls[id].orEmpty().let { it.isBlank() || it == "about:blank" } ||
                wv.progress < 100 ||
                !wv.isAttachedToWindow
            ) {
                return
            }
            val window =
                generateSequence(wv.context) {
                    (it as? android.content.ContextWrapper)?.baseContext
                }.filterIsInstance<android.app.Activity>().firstOrNull()?.window
                    ?: return
            val decor = window.decorView
            if (decor.width <= 0 || decor.height <= 0) return
            val loc = IntArray(2)
            wv.getLocationOnScreen(loc)
            captureHandler.post {
                captureInBackground(
                    CaptureSnap(window, decor.width, decor.height, wv.width, loc[0], loc[1], id, thumbKey),
                )
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "captureOnMain failed", t)
        }
    }

    private fun captureInBackground(s: CaptureSnap) {
        try {
            val src = Bitmap.createBitmap(s.decorW, s.decorH, Bitmap.Config.ARGB_8888)
            try {
                android.view.PixelCopy.request(
                    s.window,
                    src,
                    object : android.view.PixelCopy.OnPixelCopyFinishedListener {
                        override fun onPixelCopyFinished(result: Int) {
                            try {
                                if (result !=
                                    android.view.PixelCopy.SUCCESS
                                ) {
                                    src.recycle()
                                    return
                                }
                                val out = obtainBitmap(360, 270)
                                val canvas = Canvas(out)
                                val sc =
                                    360f / s.viewW
                                canvas.drawColor(Color.WHITE)
                                canvas.scale(sc, sc)
                                canvas.translate(-s.locX.toFloat(), -s.locY.toFloat())
                                canvas.drawBitmap(src, 0f, 0f, null)
                                src.recycle()
                                val file = thumbnailFile(s.key)
                                thumbIo.execute {
                                    try {
                                        thumbsDir().mkdirs()
                                        FileOutputStream(file).use { out.compress(Bitmap.CompressFormat.WEBP, 80, it) }
                                        thumbsDir().listFiles()?.forEach {
                                            if (it.name.startsWith("${s.id}-") &&
                                                it != file
                                            ) {
                                                it.delete()
                                            }
                                        }
                                    } catch (
                                        t: Throwable,
                                    ) {
                                        android.util.Log.e("TabWebViewManager", "thumbnail write failed", t)
                                    }
                                    recycleBitmap(out)
                                    thumbIo.execute { runCatching { CacheManager.evictThumbs(context) } }
                                    mainHandler.post {
                                        try {
                                            events?.onThumbnailReady(s.id)
                                        } catch (
                                            t: Throwable,
                                        ) {
                                            android.util.Log.e("TabWebViewManager", "onThumbnailReady failed", t)
                                        }
                                    }
                                }
                            } catch (
                                t: Throwable,
                            ) {
                                android.util.Log.e("TabWebViewManager", "PixelCopy callback failed", t)
                                runCatching { src.recycle() }
                            }
                        }
                    },
                    captureHandler,
                )
            } catch (
                t: Throwable,
            ) {
                android.util.Log.e("TabWebViewManager", "PixelCopy.request failed", t)
                src.recycle()
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "captureInBackground failed", t)
        }
    }

    /** Pause a single tab's WebView (stops JS timers / media). */
    fun pause(id: String) {
        webViews[id]?.onPause()
    }

    /** Resume a single tab's WebView. */
    fun resume(id: String) {
        webViews[id]?.onResume()
    }

    /** Pause every WebView (Activity moved to the background). */
    fun pauseAll() {
        foregroundThumb?.invoke()?.let { (id, key) ->
            pendingCaptures.remove(id)?.let { mainHandler.removeCallbacks(it) }
            captureThumbnail(id, key)
        }
        webViews.values.forEach { runCatching { it.onPause() } }
    }

    /** Resume every WebView (Activity returned to the foreground). */
    fun resumeAll() {
        webViews.values.forEach { runCatching { it.onResume() } }
    }

    /** Whether a video is currently shown in the fullscreen overlay. */
    val inFullscreen: Boolean get() = fsView != null

    /**
     * Show the page-requested fullscreen [view] (v0.7.1): a black container
     * over the whole Activity window holds it MATCH_PARENT while the app UI
     * stays composed underneath (removing the Compose host would detach the
     * WebView that owns the view). Only one custom view at a time: a second
     * request is refused through its own callback. Main thread only.
     */
    fun showCustomView(tabId: String, view: View, callback: WebChromeClient.CustomViewCallback) {
        try {
            if (fsView != null) {
                runCatching { callback.onCustomViewHidden() }
                return
            }
            val act =
                activityRef ?: run {
                    runCatching { callback.onCustomViewHidden() }
                    return
                }
            val decor = act.window.decorView as? ViewGroup
            if (decor == null) {
                runCatching { callback.onCustomViewHidden() }
                return
            }
            fsPrevOrientation = act.requestedOrientation
            val container = FrameLayout(act)
            container.setBackgroundColor(android.graphics.Color.BLACK)
            container.keepScreenOn = true
            view.keepScreenOn = true
            container.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            decor.addView(
                container,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            fsView = view
            fsCallback = callback
            fsContainer = container
            fsTabId = tabId
            applyFullscreenWindow(act)
            // Landscape by default; a portrait video keeps the sensor free
            // instead of being forced sideways.
            act.requestedOrientation =
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            webViews[tabId]?.evaluateJavascript(PORTRAIT_VIDEO_JS) { result ->
                try {
                    if (result != null && result.contains("portrait")) {
                        act.requestedOrientation =
                            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                } catch (t: Throwable) {
                    android.util.Log.e("TabWebViewManager", "portrait check failed", t)
                }
            }
            events?.onVideoFullscreenEntered(tabId)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "showCustomView failed", t)
            runCatching { callback.onCustomViewHidden() }
        }
    }

    /** Tear down the fullscreen overlay (Back / tab gone / renderer died). */
    fun exitFullscreen() {
        try {
            val callback = fsCallback ?: return
            try {
                callback.onCustomViewHidden()
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "onCustomViewHidden failed", t)
            }
            // The WebView normally answers with onHideCustomView; clean up
            // here too in case it never does (view already hidden).
            cleanupFullscreen()
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "exitFullscreen failed", t)
        }
    }

    private fun cleanupFullscreen() {
        val view = fsView ?: return
        val container = fsContainer
        val tabId = fsTabId
        fsView = null
        fsCallback = null
        fsContainer = null
        fsTabId = null
        try {
            runCatching { view.keepScreenOn = false }
            (container?.parent as? ViewGroup)?.removeView(container)
            (view.parent as? ViewGroup)?.removeView(view)
            activityRef?.let { restoreFullscreenWindow(it) }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "cleanupFullscreen failed", t)
        }
        if (!tabId.isNullOrEmpty()) events?.onVideoFullscreenExited(tabId)
    }

    private fun applyFullscreenWindow(act: Activity) {
        WindowCompat.setDecorFitsSystemWindows(act.window, false)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val attrs = act.window.attributes
            attrs.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            act.window.attributes = attrs
        }
        val controller = WindowInsetsControllerCompat(act.window, act.window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun restoreFullscreenWindow(act: Activity) {
        // Orientation first: it is the state users actually notice stuck,
        // and no insets/attrs failure below may strand the Activity sideways.
        act.requestedOrientation = fsPrevOrientation
        WindowCompat.setDecorFitsSystemWindows(act.window, true)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val attrs = act.window.attributes
            attrs.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            act.window.attributes = attrs
        }
        WindowInsetsControllerCompat(act.window, act.window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
    }

    // Fully transparent poster so a fullscreen <video> shows no white flash.
    private fun transparentPoster(): Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

    // Small centered spinner over black while the video surface prepares.
    private fun videoLoadingView(): View? = try {
        val ctx = activityRef ?: context
        val wrap = FrameLayout(ctx)
        wrap.setBackgroundColor(android.graphics.Color.BLACK)
        wrap.addView(
            ProgressBar(ctx),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER,
            ),
        )
        wrap
    } catch (t: Throwable) {
        android.util.Log.e("TabWebViewManager", "videoLoadingView failed", t)
        null
    }

    private fun createWebView(tab: TabState): WebView {
        val wv = WebView(context)
        // Fill the host container in both dimensions. Without explicit MATCH_PARENT
        // LayoutParams the WebView can be measured at the wrong size when it is
        // (re)attached to the Compose AndroidView host — pages that rely on the
        // full viewport (e.g. Speedometer) then render shifted / clipped.
        wv.layoutParams =
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        defaultUas[tab.id] = wv.settings.userAgentString ?: ""
        if (desktopTabs[tab.id] == true) {
            try {
                wv.settings.userAgentString =
                    uniffi.aeron_core.userAgentFor(defaultUas[tab.id] ?: "", true)
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "apply desktop UA at create failed", t)
            }
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = !tab.isIncognito
            databaseEnabled = !tab.isIncognito
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            // Privacy: don't let pages autoplay media, don't save form data.
            mediaPlaybackRequiresUserGesture = true
            saveFormData = false
            setSupportMultipleWindows(true)
            // Allow HTTPS pages to load mixed insecure content only in
            // compatibility mode (warns, but does not silently upgrade).
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Keep the system UA for maximum site compatibility.
        }
        wv.webViewClient = makeClient(tab.id)
        incognitoTabs[tab.id] = tab.isIncognito
        applyCacheMode(tab.id, wv)
        wv.addJavascriptInterface(cosmeticInjector.bridge(tab.id), "AERONCosmeticBridge")
        wv.webChromeClient = makeChromeClient(tab.id)
        var lastScrollSent = -1_000_000
        // Platform-side throttle only; the compact/expand decision is Rust's.
        wv.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (Math.abs(scrollY - lastScrollSent) >
                16
            ) {
                lastScrollSent = scrollY
                events?.onPageScrolled(tab.id, scrollY)
            }
        }
        wv.setDownloadListener {
                url,
                ua,
                cd,
                mime,
                _,
            ->
            (context.applicationContext as? AERONApplication)?.onDownloadRequested(url, ua, cd, mime)
        }
        if (tab.url.isNotBlank()) wv.loadUrl(tab.url)
        return wv
    }

    private fun makeClient(tabId: String) = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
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
            val headers = request.requestHeaders
            val type =
                AdblockManager.guessType(
                    url,
                    headers.entries
                        .firstOrNull {
                            it.key.equals("Accept", true)
                        }?.value ?: "",
                    request.isForMainFrame,
                    headers.keys.any { it.equals("X-Requested-With", true) },
                )
            return if (AdblockManager.shouldBlock(url, source, type)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }
        }

        // Cosmetic filtering (v0.6.2): Rust returns the hide-selector CSS for
        // the page; inject it as a managed <style> (idempotent per document).
        private fun injectCosmetic(view: WebView, url: String?) {
            val css =
                if (url.isNullOrBlank() ||
                    !url.startsWith("http") ||
                    !AdblockManager.adblockEnabled
                ) {
                    ""
                } else {
                    AdblockManager.cosmeticCss(url)
                }
            ; if (css.isEmpty()) return
            val esc =
                css
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\n", "\\n")
                    .replace("\r", "")
            view.evaluateJavascript(
                "(function(){var s=document.getElementById('aeron-cosmetic');" +
                    "if(!s){s=document.createElement('style');s.id='aeron-cosmetic';" +
                    "(document.head||document.documentElement).appendChild(s);}" +
                    "s.textContent='$esc';})()",
                null,
            )
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            url?.let {
                pageUrls[tabId] = it
                events?.onPageStarted(tabId, it)
                injectCosmetic(view, it)
                cosmeticInjector.attach(tabId, view)
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            // Fires when the URL changes WITHOUT a full reload (SPA history
            // pushes, fragment changes, etc.). Keep the address bar in sync.
            url?.let {
                pageUrls[tabId] = it
                events?.onUrlChanged(tabId, it)
                injectCosmetic(view, it)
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
            url?.let {
                events?.onPageFinished(tabId, it)
                injectCosmetic(view, it)
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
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

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            // http(s) navigations are handled by the WebView itself.
            if (scheme == "http" || scheme == "https") return false
            // External / app schemes (tel:, mailto:, sms:, intent:, market:, …):
            // hand the URL to another app if one can handle it.
            val intent =
                Intent(Intent.ACTION_VIEW, uri).apply {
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
                    val bmp = icon
                    thumbIo.execute {
                        runCatching {
                            val dir = CacheManager.faviconsDir(context)
                            dir.mkdirs()
                            File(
                                dir,
                                host.replace("/", "_") + ".png",
                            ).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
                            CacheManager.evictFavicons(context)
                        }
                    }
                }
            } catch (
                t: Throwable,
            ) {
                android.util.Log.e("TabWebViewManager", "favicon save failed", t)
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
        ) { url -> events?.onPopupBlocked(tabId, url) }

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

        // Video fullscreen (v0.7.1): hand the page's custom view to the
        // manager, which overlays it on the Activity window.
        override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
            this@TabWebViewManager.showCustomView(tabId, view, callback)
        }

        override fun onHideCustomView() {
            this@TabWebViewManager.cleanupFullscreen()
        }

        override fun getDefaultVideoPoster(): Bitmap = transparentPoster()

        override fun getVideoLoadingProgressView(): View? = videoLoadingView()
    }
}
