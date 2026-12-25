package com.aeron.browser.browser

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.graphics.*
import android.graphics.Bitmap
import android.media.AudioManager
import android.util.Rational
import android.view.MotionEvent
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
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import uniffi.aeron_core.TabState
import java.io.*
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToInt

// Chromium net error codes returned by WebResourceError.errorCode. These are not
// exposed as named constants on android.webkit.WebViewClient.
//   -3 = ERR_ABORTED        (navigation aborted / superseded by another request)
//   -2 = ERR_USER_CANCELLED (navigation cancelled, e.g. by the app)
private const val ERR_ABORTED = -3
private const val ERR_USER_CANCELLED = -2

// Picks the page's main <video>: the largest currently playing one, else
// the largest overall (inline players, PiP fallback and controls all use
// the same choice, v0.7.2). A JS expression, JS-evaluated (no <video> ->
// null).
private const val PICK_VIDEO_JS =
    "(function(){var vs=document.querySelectorAll('video');" +
        "var best=null,barea=-1,pbest=null,parea=-1;" +
        "for(var i=0;i<vs.length;i++){var v=vs[i];" +
        "var a=(v.videoWidth||0)*(v.videoHeight||0);" +
        "if(a>barea){barea=a;best=v;}" +
        "if(!v.paused&&!v.ended&&a>parea){parea=a;pbest=v;}}" +
        "return pbest||best;})()"

// Probes the main <video> while fullscreen or inline-pip-armed: returns
// 'playing|videoWidth|videoHeight' ('' when there is no video).
private const val VIDEO_PROBE_JS =
    "(function(){try{var v=" + PICK_VIDEO_JS + ";if(!v)return '';" +
        "return (!v.paused&&!v.ended)+'|'+v.videoWidth+'|'+v.videoHeight;}catch(e){return '';}})()"

// Pause every <video> on the page (PiP closed).
private const val PAUSE_VIDEO_JS =
    "(function(){try{document.querySelectorAll('video').forEach(function(v){v.pause();});}catch(e){}})()"

// Toggle the main <video>; returns 'playing' | 'paused' | '' (no video).
private const val TOGGLE_VIDEO_JS =
    "(function(){try{var v=" + PICK_VIDEO_JS + ";if(!v)return '';" +
        "if(v.paused){var p=v.play();if(p&&p.catch)p.catch(function(){});}else{v.pause();}" +
        "return v.paused?'paused':'playing';}catch(e){return '';}})()"

// Video-only PiP presentation (v0.7.2 fallback): the main <video> fills the
// viewport over a black page; the element's previous inline style is kept
// in data-aeron-orig so exit can restore it exactly.
private const val VIDEO_ONLY_PIP_JS =
    "(function(){try{var v=" + PICK_VIDEO_JS + ";if(!v)return 'none';" +
        "if(document.getElementById('aeron-pip-style'))return 'ok';" +
        "v.dataset.aeronOrig=v.style.cssText;" +
        "v.setAttribute('data-aeron-pip','1');" +
        "var st=document.createElement('style');st.id='aeron-pip-style';" +
        "st.textContent='html,body{background:#000!important;margin:0!important;" +
        "padding:0!important}body *{visibility:hidden}" +
        "video[data-aeron-pip=\"1\"]{visibility:visible!important;position:fixed!important;" +
        "left:0!important;top:0!important;width:100vw!important;height:100vh!important;" +
        "object-fit:contain!important;background:#000!important;z-index:2147483647!important}';" +
        "(document.head||document.documentElement).appendChild(st);return 'ok';" +
        "}catch(e){return 'err';}})()"

// Undo VIDEO_ONLY_PIP_JS: drop the style sheet, restore inline styles.
private const val VIDEO_ONLY_RESTORE_JS =
    "(function(){try{" +
        "var st=document.getElementById('aeron-pip-style');if(st)st.remove();" +
        "var vs=document.querySelectorAll('video[data-aeron-pip]');" +
        "vs.forEach(function(v){if(v.dataset.aeronOrig!==undefined){v.style.cssText=v.dataset.aeronOrig;}" +
        "v.removeAttribute('data-aeron-pip');});}catch(e){}})()"

// While fullscreen, re-probe the player every 2s for PiP/orientation state.
private const val PROBE_INTERVAL_MS = 2_000L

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

        // Picture-in-picture (v0.7.2): platform lifecycle reports. Rust
        // owns the state machine; the manager only mirrors it locally for
        // enter/pause gating.
        fun onPipEntering(tabId: String, videoOnly: Boolean) {}

        fun onPipEntered() {}

        fun onPipExited(reason: String) {}

        // The page asked to leave HTML5 fullscreen (onHideCustomView).
        // Returns true when Rust says the overlay must survive (PiP is
        // entering/active); the manager then skips its teardown.
        fun onPageExitedFullscreen(tabId: String): Boolean = false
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

    // Video settings (v0.7.1 PR2), pushed from Rust-backed storage by the
    // ViewModels; field defaults mirror the storage defaults. Volatile: the
    // setters run on UI/IO threads, createWebView reads on the main thread.
    @Volatile var allowAutoplay: Boolean = false

    @Volatile var pipEnabled: Boolean = true

    @Volatile var fullscreenGestures: Boolean = true

    @Volatile var videoOrientationSetting: String = "auto"

    // Last probed <video> state while fullscreen (main-thread writes).
    @Volatile private var videoPlaying: Boolean = false

    @Volatile private var videoWidth: Int = 0

    @Volatile private var videoHeight: Int = 0
    private var probeAnswered: Boolean = false
    private var pipTabId: String? = null
    private var indicatorView: TextView? = null

    // Picture-in-picture mirrors (v0.7.2): Rust owns the truth; these
    // main-thread copies gate calls that cannot round-trip (pauseAll
    // skip, double-enter guard). 0 = inactive, 1 = entering, 2 = active.
    private var pipPhase: Int = 0
    private var pipVideoOnlyTab: String? = null
    private var pendingPipExpand: Boolean = false
    private var pipReceiver: PipActionReceiver? = null

    // The tab Home should consider for inline-video PiP (set by the VM on
    // every UiState apply) and the inline probe loop's target.
    @Volatile var pipSourceTabId: String = ""
    private var inlineProbeTabId: String? = null

    /** Whether the PiP window is currently showing (Android reports). */
    val inPip: Boolean get() = pipPhase == 2

    /** Whether a PiP entry is in flight (Entering dispatched). */
    val pipEntering: Boolean get() = pipPhase == 1

    /** Whether the JS video-only PiP presentation is armed/applied. */
    val pipVideoOnlyActive: Boolean get() = pipVideoOnlyTab != null
    private var indicatorHide: Runnable? = null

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
        if (pipVideoOnlyTab == tabId) {
            endVideoOnlyPip(tabId)
            if (pipTabId == tabId) pipTabId = null
            if (pipPhase == 1) pipPhase = 0
        }
        if (inlineProbeTabId == tabId) inlineProbeTabId = null
        if (pipSourceTabId == tabId) pipSourceTabId = ""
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
        // A tab streaming into PiP keeps playing: WebView.onPause would
        // freeze it inside the floating window (v0.7.1 PR2, kept in
        // v0.7.2). The source is marked at PipEntering, which precedes
        // both the platform enter call and Activity.onPause.
        val pipSource =
            if (pipPhase != 0) {
                pipTabId ?: pipVideoOnlyTab ?: fsTabId
            } else {
                null
            }
        if (pipSource == null) {
            foregroundThumb?.invoke()?.let { (id, key) ->
                pendingCaptures.remove(id)?.let { mainHandler.removeCallbacks(it) }
                captureThumbnail(id, key)
            }
        }
        webViews.entries.forEach { (id, wv) ->
            if (id != pipSource) runCatching { wv.onPause() }
        }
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
            val container = FullscreenContainer(act)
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
            val indicator = TextView(act)
            indicator.setTextColor(android.graphics.Color.WHITE)
            indicator.setBackgroundColor(0x80000000.toInt())
            indicator.textSize = 18f
            indicator.gravity = android.view.Gravity.CENTER
            val pad = (16 * act.resources.displayMetrics.density).toInt()
            indicator.setPadding(pad, pad / 2, pad, pad / 2)
            indicator.visibility = View.GONE
            container.addView(
                indicator,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.CENTER,
                ),
            )
            indicatorView = indicator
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
            // Orientation is a Rust decision over the user setting + video
            // dims; dims are unknown synchronously, so apply the setting's
            // default now and correct it when the first probe answers.
            act.requestedOrientation =
                orientationConstantFor(videoOrientationSetting, 0, 0)
            startVideoProbe(tabId)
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
            stopVideoProbe()
            indicatorHide?.let { mainHandler.removeCallbacks(it) }
            indicatorHide = null
            indicatorView = null
            runCatching { view.keepScreenOn = false }
            (container?.parent as? ViewGroup)?.removeView(container)
            (view.parent as? ViewGroup)?.removeView(view)
            if (pipTabId == tabId) pipTabId = null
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
        // Drop any brightness override the fullscreen gestures applied.
        val brightAttrs = act.window.attributes
        brightAttrs.screenBrightness =
            android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        act.window.attributes = brightAttrs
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

    /** Autoplay gate flip (v0.7.1 PR2): applies to every live WebView. */
    fun applyAllowAutoplay(enabled: Boolean) {
        allowAutoplay = enabled
        try {
            mainHandler.post {
                webViews.values.forEach { wv ->
                    runCatching {
                        wv.settings.mediaPlaybackRequiresUserGesture = !enabled
                    }
                }
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "applyAllowAutoplay failed", t)
        }
    }

    fun applyPipEnabled(enabled: Boolean) {
        pipEnabled = enabled
        try {
            if (inFullscreen &&
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
            ) {
                activityRef?.let { updatePipAutoEnter(it) }
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "applyPipEnabled failed", t)
        }
    }

    fun applyFullscreenGestures(enabled: Boolean) {
        fullscreenGestures = enabled
        if (!enabled) scheduleIndicatorHide()
    }

    fun applyVideoOrientationSetting(setting: String) {
        videoOrientationSetting = setting
        try {
            if (inFullscreen) {
                activityRef?.requestedOrientation =
                    orientationConstantFor(setting, videoWidth, videoHeight)
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "applyVideoOrientationSetting failed", t)
        }
    }

    // Rust decides the orientation code (v0.7.1 PR2); Kotlin only maps it.
    private fun orientationConstantFor(setting: String, width: Int, height: Int): Int {
        val code =
            try {
                uniffi.aeron_core.orientationFor(setting, width, height)
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "orientationFor failed", t)
                "unspecified"
            }
        return when (code) {
            "landscape" ->
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "portrait" ->
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private data class VideoProbe(val playing: Boolean, val width: Int, val height: Int)

    private fun parseProbe(result: String?): VideoProbe? {
        // evaluateJavascript JSON-encodes the string result (quoted).
        val clean = result?.trim()?.trim('"') ?: return null
        if (clean.isEmpty()) return null
        val parts = clean.split('|')
        if (parts.size != 3) return null
        return VideoProbe(
            playing = parts[0] == "true",
            width = parts[1].toIntOrNull() ?: 0,
            height = parts[2].toIntOrNull() ?: 0,
        )
    }

    private fun onProbeResult(result: String?) {
        val parsed = parseProbe(result) ?: return
        val changed =
            parsed.playing != videoPlaying ||
                parsed.width != videoWidth ||
                parsed.height != videoHeight
        videoPlaying = parsed.playing
        videoWidth = parsed.width
        videoHeight = parsed.height
        val act = activityRef ?: return
        val isSPlus =
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        if (!probeAnswered) {
            probeAnswered = true
            // Correct the entry-default orientation with the real dims
            // (fullscreen only; inline probes must not rotate the app).
            if (fsView != null) {
                act.requestedOrientation =
                    orientationConstantFor(
                        videoOrientationSetting,
                        parsed.width,
                        parsed.height,
                    )
            }
            if (isSPlus) updatePipAutoEnter(act)
        } else if (changed && isSPlus) {
            updatePipAutoEnter(act)
        }
        if (changed && inPip) {
            // Aspect + play/pause RemoteAction icon follow the real
            // player state while the PiP window is up.
            refreshPipParams()
        }
    }

    // Tab the probe loop currently watches: the fullscreen tab, else the
    // inline tab armed for a PiP entry attempt (v0.7.2).
    private fun probeTargetTab(): String? = fsTabId ?: inlineProbeTabId

    private fun startVideoProbe(tabId: String) {
        videoPlaying = false
        videoWidth = 0
        videoHeight = 0
        probeAnswered = false
        mainHandler.removeCallbacks(videoProbeRunnable)
        mainHandler.post(videoProbeRunnable)
    }

    private fun stopVideoProbe() {
        mainHandler.removeCallbacks(videoProbeRunnable)
    }

    // Re-probes the player every PROBE_INTERVAL_MS while fullscreen so the
    // cached playing/dims state (PiP gating + aspect) stays fresh. The
    // evaluateJavascript callback lands back on the main thread.
    private val videoProbeRunnable: Runnable =
        object : Runnable {
            override fun run() {
                try {
                    val tabId = probeTargetTab()
                    val wv = tabId?.let { webViews[it] }
                    if (tabId == null || wv == null) return
                    wv.evaluateJavascript(VIDEO_PROBE_JS) { result ->
                        try {
                            if (probeTargetTab() != null) onProbeResult(result)
                        } catch (t: Throwable) {
                            android.util.Log.e(
                                "TabWebViewManager",
                                "video probe callback failed",
                                t,
                            )
                        }
                    }
                    mainHandler.postDelayed(this, PROBE_INTERVAL_MS)
                } catch (t: Throwable) {
                    android.util.Log.e("TabWebViewManager", "video probe failed", t)
                }
            }
        }

    /** Rust PiP flavour for the cached probe state (v0.7.2). */
    private fun pipModeNow(fullscreen: Boolean): String =
        try {
            uniffi.aeron_core.pipMode(fullscreen, videoPlaying, pipEnabled)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "pipMode failed", t)
            "none"
        }

    /**
     * Enter PiP from fullscreen if the Rust gate allows it (v0.7.1 path,
     * kept): synchronous, uses the probe-cached playing state.
     */
    fun enterPip() {
        val tabId = fsTabId ?: return
        if (pipModeNow(true) == "none") return
        beginPip(tabId, videoOnly = false)
        tryEnterPip(tabId)
    }

    /**
     * Enter PiP for [tabId] (v0.7.2): fullscreen keeps the custom view;
     * an inline playing video goes through the JS video-only fallback
     * after a fresh probe.
     */
    fun enterPipFor(tabId: String) {
        try {
            if (tabId.isEmpty() || pipPhase != 0) return
            if (fsView != null) {
                enterPip()
            } else {
                enterPipInline(tabId)
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "enterPipFor failed", t)
        }
    }

    private fun enterPipInline(tabId: String) {
        // Fresh probe first (the cached state may be stale), then apply
        // the video-only presentation, then enter. All JS callbacks land
        // on the main thread, so the platform enter call stays legal.
        inlineProbeTabId = tabId
        probeAnswered = false
        val wv = webViews[tabId] ?: return
        wv.evaluateJavascript(VIDEO_PROBE_JS) { result ->
            try {
                onProbeResult(result)
                if (pipModeNow(false) != "none") {
                    applyVideoOnly(tabId) {
                        beginPip(tabId, videoOnly = true)
                        tryEnterPip(tabId)
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "inline PiP probe failed", t)
            }
        }
        // Keep probing so RemoteAction state/aspect stay fresh in PiP.
        mainHandler.removeCallbacks(videoProbeRunnable)
        mainHandler.postDelayed(videoProbeRunnable, PROBE_INTERVAL_MS)
    }

    /**
     * Apply the JS video-only presentation to [tabId]'s page and, once it
     * landed, run [onApplied]. Public so integration tests can drive the
     * fallback without a real PiP window (v0.7.2).
     */
    fun beginVideoOnlyPip(tabId: String) {
        try {
            if (tabId.isEmpty() || pipPhase != 0) return
            inlineProbeTabId = tabId
            applyVideoOnly(tabId) { beginPip(tabId, videoOnly = true) }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "beginVideoOnlyPip failed", t)
        }
    }

    private fun applyVideoOnly(tabId: String, onApplied: () -> Unit) {
        val wv = webViews[tabId] ?: return
        wv.evaluateJavascript(VIDEO_ONLY_PIP_JS) { result ->
            try {
                val clean = result?.trim()?.trim('"') ?: ""
                if (clean == "ok") {
                    pipVideoOnlyTab = tabId
                    onApplied()
                }
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "video-only JS failed", t)
            }
        }
    }

    /** Rust-side PipEntering + local mirrors + RemoteAction receiver. */
    private fun beginPip(tabId: String, videoOnly: Boolean) {
        if (pipPhase != 0) return
        pipPhase = 1
        pipTabId = tabId
        if (videoOnly) pipVideoOnlyTab = tabId
        events?.onPipEntering(tabId, videoOnly)
        registerPipReceiver()
    }

    private fun tryEnterPip(tabId: String) {
        try {
            val act = activityRef ?: run {
                unwindPipEnter(tabId)
                return
            }
            val entered = act.enterPictureInPictureMode(buildPipParams(autoEnter = false))
            if (!entered) unwindPipEnter(tabId)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "enterPictureInPictureMode failed", t)
            unwindPipEnter(tabId)
            return
        }
    }

    // The platform refused/refused-to-start PiP: unwind Entering quietly
    // (Rust forgets the phase and restores any video-only presentation).
    private fun unwindPipEnter(tabId: String) {
        try {
            val wasVideoOnly = pipVideoOnlyTab == tabId
            pipPhase = 0
            pipTabId = null
            pipVideoOnlyTab = null
            inlineProbeTabId = null
            unregisterPipReceiver()
            val ev = events
            if (ev != null) {
                ev.onPipExited("failed")
            } else if (wasVideoOnly) {
                endVideoOnlyPip(tabId)
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "unwindPipEnter failed", t)
        }
    }

    /** Home / recents while watching: enter PiP when Rust allows. */
    fun onUserLeaveHint() {
        try {
            if (pipPhase != 0) return
            val tabId = fsTabId ?: pipSourceTabId.ifEmpty { null } ?: return
            enterPipFor(tabId)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "onUserLeaveHint failed", t)
        }
    }

    /**
     * PiP visibility report from the Activity. true settles Entering ->
     * Active (dispatching PipEntered defensively for auto-enter races).
     * false only RECORDS the exit: expand and close look identical here,
     * so the settle waits for the Activity to prove which one it is
     * (onStart = expanded, onStop = closed).
     */
    fun onPipModeChanged(inPipNow: Boolean) {
        try {
            if (inPipNow) {
                pendingPipExpand = false
                if (pipPhase == 0) {
                    val tab =
                        fsTabId ?: pipTabId ?: pipVideoOnlyTab ?: pipSourceTabId.ifEmpty { null }
                    if (tab != null) beginPip(tab, videoOnly = fsView == null)
                }
                pipPhase = 2
                registerPipReceiver()
                events?.onPipEntered()
            } else if (pipPhase != 0) {
                pendingPipExpand = true
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "onPipModeChanged failed", t)
        }
    }

    /** Activity (re)started: a PiP exit that led here was an expand. */
    fun onActivityStart() {
        try {
            if (pendingPipExpand) settlePipExited("expanded")
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "onActivityStart failed", t)
        }
    }

    // Settle a finished PiP phase in Rust and locally. Effects from the
    // dispatch (EndVideoOnly / ExitFullscreen / StopVideo) run through
    // the VM; without events (bare tests) the unwind happens locally.
    private fun settlePipExited(reason: String) {
        val tab = pipTabId ?: pipVideoOnlyTab ?: fsTabId
        val wasVideoOnly = pipVideoOnlyTab != null
        pendingPipExpand = false
        pipPhase = 0
        pipTabId = null
        pipVideoOnlyTab = null
        inlineProbeTabId = null
        unregisterPipReceiver()
        val ev = events
        if (ev != null) {
            ev.onPipExited(reason)
        } else {
            if (wasVideoOnly && tab != null) endVideoOnlyPip(tab)
            if (reason == "closed" && tab != null) stopVideo(tab)
        }
    }

    /**
     * Activity stopped. PiP dismissed via its close affordance stops the
     * Activity without a restart: that is the "closed" settle (the Rust
     * StopVideo effect pauses the video). A plain background stop with
     * no PiP phase does nothing here (pauseAll already ran).
     */
    fun onActivityStop() {
        try {
            if (pipPhase != 0) settlePipExited("closed")
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "onActivityStop failed", t)
        }
    }

    /** PiP closed (Rust effect): pause that tab's video for good. */
    fun stopPipVideo(tabId: String) {
        if (tabId.isNotEmpty()) stopVideo(tabId)
    }

    /** Undo the JS video-only presentation for [tabId] (Rust effect). */
    fun endVideoOnlyPip(tabId: String) {
        try {
            if (tabId.isEmpty()) return
            webViews[tabId]?.evaluateJavascript(VIDEO_ONLY_RESTORE_JS, null)
            if (pipVideoOnlyTab == tabId) pipVideoOnlyTab = null
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "endVideoOnlyPip failed", t)
        }
    }

    private fun stopVideo(tabId: String) {
        try {
            webViews[tabId]?.evaluateJavascript(PAUSE_VIDEO_JS, null)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "stopVideo JS failed", t)
        }
        runCatching { webViews[tabId]?.onPause() }
    }

    // --- PiP RemoteActions (v0.7.2): broadcast to our own receiver. ---

    private fun registerPipReceiver() {
        try {
            if (pipReceiver != null) return
            val receiver = PipActionReceiver()
            val filter =
                IntentFilter().apply {
                    addAction(PipActionReceiver.ACTION_TOGGLE)
                    addAction(PipActionReceiver.ACTION_SEEK_BACK)
                    addAction(PipActionReceiver.ACTION_SEEK_FORWARD)
                }
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            pipReceiver = receiver
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "registerPipReceiver failed", t)
        }
    }

    private fun unregisterPipReceiver() {
        try {
            val receiver = pipReceiver ?: return
            pipReceiver = null
            context.unregisterReceiver(receiver)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "unregisterPipReceiver failed", t)
        }
    }

    /** RemoteAction taps land here (main thread): JS player control. */
    fun handlePipAction(action: String) {
        mainHandler.post {
            try {
                val tabId = pipTabId ?: pipVideoOnlyTab ?: fsTabId ?: return@post
                val wv = webViews[tabId] ?: return@post
                when (action) {
                    PipActionReceiver.ACTION_TOGGLE ->
                        wv.evaluateJavascript(TOGGLE_VIDEO_JS) { result ->
                            try {
                                val clean = result?.trim()?.trim('"')
                                if (clean == "playing" || clean == "paused") {
                                    videoPlaying = clean == "playing"
                                    refreshPipParams()
                                }
                            } catch (t: Throwable) {
                                android.util.Log.e(
                                    "TabWebViewManager",
                                    "pip toggle result failed",
                                    t,
                                )
                            }
                        }
                    PipActionReceiver.ACTION_SEEK_BACK -> seekVideoBy(-10, tabId)
                    PipActionReceiver.ACTION_SEEK_FORWARD -> seekVideoBy(10, tabId)
                }
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "handlePipAction failed", t)
            }
        }
    }

    private fun refreshPipParams() {
        try {
            activityRef?.setPictureInPictureParams(buildPipParams(autoEnter = false))
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "refreshPipParams failed", t)
        }
    }

    private fun pipActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, PipActionReceiver::class.java).apply { this.action = action }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun pipRemoteActions(): MutableList<RemoteAction> {
        val actions = mutableListOf<RemoteAction>()
        val playTitle =
            context.getString(if (videoPlaying) R.string.pip_pause else R.string.pip_play)
        actions.add(
            RemoteAction(
                Icon.createWithResource(
                    context,
                    if (videoPlaying) {
                        android.R.drawable.ic_media_pause
                    } else {
                        android.R.drawable.ic_media_play
                    },
                ),
                playTitle,
                playTitle,
                pipActionIntent(PipActionReceiver.ACTION_TOGGLE, 1),
            ),
        )
        val backTitle = context.getString(R.string.pip_seek_back_10)
        actions.add(
            RemoteAction(
                Icon.createWithResource(context, android.R.drawable.ic_media_rew),
                backTitle,
                backTitle,
                pipActionIntent(PipActionReceiver.ACTION_SEEK_BACK, 2),
            ),
        )
        val fwdTitle = context.getString(R.string.pip_seek_forward_10)
        actions.add(
            RemoteAction(
                Icon.createWithResource(context, android.R.drawable.ic_media_ff),
                fwdTitle,
                fwdTitle,
                pipActionIntent(PipActionReceiver.ACTION_SEEK_FORWARD, 3),
            ),
        )
        return actions
    }

    private fun buildPipParams(autoEnter: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        builder.setAspectRatio(pipAspectRatio())
        // Animation starts from the actual video surface (v0.7.2).
        pipSourceRect()?.let { builder.setSourceRectHint(it) }
        builder.setActions(pipRemoteActions())
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun pipSourceRect(): Rect? {
        return try {
            val view = fsView ?: pipVideoOnlyTab?.let { webViews[it] } ?: return null
            val rect = Rect()
            view.getGlobalVisibleRect(rect)
            if (rect.isEmpty) null else rect
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "pipSourceRect failed", t)
            null
        }
    }

    // PiP aspect must stay inside the platform bounds [0.418410, 2.390000].
    private fun pipAspectRatio(): Rational {
        val w = videoWidth
        val h = videoHeight
        if (w <= 0 || h <= 0) return Rational(16, 9)
        val ratio = w.toFloat() / h.toFloat()
        return when {
            ratio > 2.39f -> Rational(239, 100)
            ratio < 0.41841f -> Rational(41841, 100000)
            else -> Rational(w, h)
        }
    }

    private fun updatePipAutoEnter(act: Activity) {
        try {
            // Auto-enter stays a fullscreen-custom-view feature: the
            // inline fallback needs JS applied before the window shrinks,
            // which the leave-time probe path handles instead (v0.7.2).
            val enable = inFullscreen && pipModeNow(true) != "none"
            act.setPictureInPictureParams(buildPipParams(autoEnter = enable))
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "updatePipAutoEnter failed", t)
        }
    }

    // --- Fullscreen gestures (v0.7.1 PR2): levels are mapped in Rust ---

    private fun currentBrightnessLevel(): Float {
        val attr = activityRef?.window?.attributes?.screenBrightness ?: -1f
        return if (attr >= 0f) attr else 0.5f
    }

    private fun applyBrightnessLevel(level: Float) {
        try {
            val act = activityRef ?: return
            val attrs = act.window.attributes
            attrs.screenBrightness = level.coerceIn(0.05f, 1f)
            act.window.attributes = attrs
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "applyBrightnessLevel failed", t)
        }
    }

    private fun currentVolumeLevel(): Float {
        return try {
            val am =
                context.getSystemService(AudioManager::class.java) ?: return 0.5f
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max <= 0) {
                0f
            } else {
                am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "currentVolumeLevel failed", t)
            0.5f
        }
    }

    private fun applyVolumeLevel(level: Float) {
        try {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val value = (level * max).roundToInt().coerceIn(0, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "applyVolumeLevel failed", t)
        }
    }

    private fun seekVideoBy(deltaSeconds: Int) {
        seekVideoBy(deltaSeconds, fsTabId ?: pipTabId ?: pipVideoOnlyTab)
    }

    private fun seekVideoBy(deltaSeconds: Int, tabId: String?) {
        try {
            if (tabId == null) return
            val delta = if (deltaSeconds >= 0) "+$deltaSeconds" else "$deltaSeconds"
            val js =
                "(function(){try{var v=" + PICK_VIDEO_JS + ";" +
                    "if(v){v.currentTime=Math.max(0,v.currentTime" + delta +
                    ");}}catch(e){}})()"
            webViews[tabId]?.evaluateJavascript(js, null)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "seekVideoBy failed", t)
        }
    }

    private fun showIndicator(text: String) {
        try {
            val tv = indicatorView ?: return
            tv.text = text
            tv.visibility = View.VISIBLE
            scheduleIndicatorHide()
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "showIndicator failed", t)
        }
    }

    private fun scheduleIndicatorHide() {
        try {
            val tv = indicatorView ?: return
            indicatorHide?.let { mainHandler.removeCallbacks(it) }
            val hide = Runnable { runCatching { tv.visibility = View.GONE } }
            indicatorHide = hide
            mainHandler.postDelayed(hide, 900)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "scheduleIndicatorHide failed", t)
        }
    }

    /**
     * Fullscreen touch surface (v0.7.1 PR2): steals only vertical swipes
     * (brightness on the left half, volume on the right) and double-taps
     * (seek -10s/+10s by side). Single taps and horizontal drags pass
     * through untouched so the page player's own controls keep working.
     * Fully inert when the gestures setting is off.
     *
     * Detection runs from BOTH onInterceptTouchEvent (when the child
     * custom view consumes the DOWN, the normal WebView case) and
     * onTouchEvent (when it does not: ViewGroup then stops consulting
     * the intercept hook, so MOVE/UP bookkeeping must live here too).
     * The shared state machine is idempotent per event: a tap is
     * recorded with the same values whichever hook sees it first.
     */
    private inner class FullscreenContainer(ctx: android.content.Context) : FrameLayout(ctx) {
        private val touchSlop: Float =
            android.view.ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var tracking = false
        private var consumedTap = false
        private var brightnessSide = true
        private var startLevel = 0f
        private var lastTapUpTime = 0L
        private var lastDownTime = -1L
        private var lastTapX = 0f
        private var lastTapY = 0f

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (!fullscreenGestures) return false
            return try {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        recordDown(ev)
                        if (isDoubleTap(ev)) {
                            consumedTap = true
                            lastTapUpTime = 0L
                            seekBySide(ev.x)
                            true
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        when {
                            consumedTap -> true
                            tracking -> true
                            isVerticalDrag(ev) -> {
                                startTracking()
                                true
                            }
                            else -> false
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        recordTap(ev)
                        consumedTap || tracking
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        lastTapUpTime = 0L
                        consumedTap || tracking
                    }
                    else -> false
                }
            } catch (t: Throwable) {
                android.util.Log.e(
                    "TabWebViewManager",
                    "fullscreen intercept failed",
                    t,
                )
                false
            }
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean = try {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    recordDown(ev)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!consumedTap && !tracking && isVerticalDrag(ev)) {
                        startTracking()
                    }
                    if (tracking) applySwipe(ev.y)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    recordTap(ev)
                    resetGesture()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    lastTapUpTime = 0L
                    resetGesture()
                    true
                }
                else -> true
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "fullscreen touch failed", t)
            false
        }

        private fun recordDown(ev: MotionEvent) {
            // The same DOWN can arrive via intercept AND onTouchEvent;
            // process it once (screen taps never share an event time).
            if (ev.eventTime == lastDownTime) return
            lastDownTime = ev.eventTime
            downX = ev.x
            downY = ev.y
            tracking = false
            consumedTap = false
        }

        private fun isDoubleTap(ev: MotionEvent): Boolean {
            val gap = ev.eventTime - lastTapUpTime
            return lastTapUpTime > 0L &&
                gap in 1L..350L &&
                kotlin.math.abs(ev.x - lastTapX) < touchSlop * 2 &&
                kotlin.math.abs(ev.y - lastTapY) < touchSlop * 2
        }

        private fun isVerticalDrag(ev: MotionEvent): Boolean {
            val dy = ev.y - downY
            val dx = ev.x - downX
            return kotlin.math.abs(dy) > touchSlop &&
                kotlin.math.abs(dy) > kotlin.math.abs(dx)
        }

        private fun startTracking() {
            tracking = true
            brightnessSide = downX < width / 2f
            startLevel =
                if (brightnessSide) {
                    currentBrightnessLevel()
                } else {
                    currentVolumeLevel()
                }
        }

        private fun recordTap(ev: MotionEvent) {
            if (!consumedTap && !tracking) {
                lastTapUpTime = ev.eventTime
                lastTapX = downX
                lastTapY = downY
            }
        }

        private fun resetGesture() {
            tracking = false
            consumedTap = false
            scheduleIndicatorHide()
        }

        private fun applySwipe(y: Float) {
            val fraction = (downY - y) / height.coerceAtLeast(1)
            val level = uniffi.aeron_core.adjustLevel(startLevel, fraction)
            val pct = (level * 100).roundToInt()
            if (brightnessSide) {
                applyBrightnessLevel(level)
                showIndicator("☀ $pct%")
            } else {
                applyVolumeLevel(level)
                showIndicator("🔊 $pct%")
            }
        }

        private fun seekBySide(x: Float) {
            val delta = if (x < width / 2f) -10 else 10
            seekVideoBy(delta)
            showIndicator(if (delta > 0) "+10s" else "-10s")
        }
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
            // Autoplay gate (v0.7.1 PR2): user setting decides; default off
            // keeps the privacy posture (tap-to-play) for every tab kind.
            mediaPlaybackRequiresUserGesture = !allowAutoplay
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
            // v0.7.2 PiP fix: the page leaves fullscreen when the window
            // shrinks into PiP. Rust decides whether the overlay must
            // survive (PiP entering/active); only then is cleanup skipped.
            val tab = this@TabWebViewManager.fsTabId
            val keep =
                tab != null &&
                    this@TabWebViewManager.events?.onPageExitedFullscreen(tab) == true
            if (!keep) this@TabWebViewManager.cleanupFullscreen()
        }

        override fun getDefaultVideoPoster(): Bitmap = transparentPoster()

        override fun getVideoLoadingProgressView(): View? = videoLoadingView()
    }
}

/**
 * Receives PiP RemoteAction taps (play/pause, seek ±10s, v0.7.2).
 * Registered dynamically (RECEIVER_NOT_EXPORTED) by TabWebViewManager for
 * the PiP phase only; forwards to the manager on the main thread.
 */
class PipActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            val action = intent.action ?: return
            val app = context.applicationContext as? AERONApplication ?: return
            app.tabManager.handlePipAction(action)
        } catch (t: Throwable) {
            android.util.Log.e("PipActionReceiver", "onReceive failed", t)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.aeron.browser.pip.TOGGLE"
        const val ACTION_SEEK_BACK = "com.aeron.browser.pip.SEEK_BACK"
        const val ACTION_SEEK_FORWARD = "com.aeron.browser.pip.SEEK_FORWARD"
    }
}
