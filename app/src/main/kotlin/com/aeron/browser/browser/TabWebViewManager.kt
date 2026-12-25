package com.aeron.browser.browser

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import com.aeron.browser.AERONApplication
import uniffi.aeron_core.TabState
import uniffi.aeron_core.speedOptions
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// Owns one WebView per tab (Rust TabState metadata), created lazily and
// kept alive so each tab preserves history/scroll. Facade since v0.7.2
// PR2: subsystems live in cohesive controllers in this package; this
// class owns the maps + WebView creation and delegates. API unchanged.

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

        // Thumbnail ready / renderer gone / popup blocked (v0.6.2-v0.6.3).
        fun onThumbnailReady(tabId: String)
        fun onRenderProcessGone(tabId: String)
        fun onPopupBlocked(tabId: String, url: String)

        // Find (v0.7.0) / fullscreen (v0.7.1): Rust keeps the counts +
        // state machines; defaults keep simple fakes valid.
        fun onFindResult(tabId: String, current: Int, total: Int) {}
        fun onVideoFullscreenEntered(tabId: String) {}
        fun onVideoFullscreenExited(tabId: String) {}

        // Video UX chips (v0.7.2 PR3): Rust snaps the rate / captures the
        // lock axis; the outcomes return via applyPlaybackRate and
        // applyOrientationSetting. Defaults keep simple fakes valid.
        fun setVideoSpeed(speed: Float) {}

        fun toggleOrientationLock(setting: String, width: Int, height: Int) {}

        // Fullscreen controls (v0.7.3 PR2): confirmed taps + the hide
        // timer report into Rust, which owns show/hide + the deadline
        // (effects come back via applyControlsVisible and the
        // schedule/cancel facade calls). Defaults keep fakes valid.
        fun controlsTapped(nowMs: Long) {}

        fun controlsInteracted(nowMs: Long) {}

        fun controlsTimeout(nowMs: Long) {}

        fun speedMenuToggled(open: Boolean, nowMs: Long) {}

        // Per-site permissions (v0.7.2 PR4): the VM owns the Rust-parsed
        // decision store; the default prompt answer denies outright.
        fun permissionDecision(origin: String, resource: String): String = "ask"

        fun onPermissionPrompt(
            origin: String,
            resources: List<String>,
            answer: (granted: Boolean, remember: Boolean) -> Unit,
        ) {
            answer(false, false)
        }
    }

    // Hosting Activity (fullscreen window ops), wired by MainActivity.
    @Volatile var activityRef: Activity? = null

    // Video settings (v0.7.1 PR2) from Rust-backed storage (VM-pushed).
    @Volatile var allowAutoplay: Boolean = false

    @Volatile var fullscreenGestures: Boolean = true

    @Volatile var videoOrientationSetting: String = "auto"

    // VM-set: foreground (tabId, thumbKey) captured on background (pauseAll).
    var foregroundThumb: (() -> Pair<String, String>?)? = null

    @Volatile var events: BrowserEvents? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val webViews = ConcurrentHashMap<String, WebView>()

    // Current page URL per tab: written on main, READ from the background
    // shouldInterceptRequest thread (WebView.getUrl() there crashes).
    private val pageUrls = ConcurrentHashMap<String, String>()

    private val capturer =
        ThumbnailCapturer(context, mainHandler, { webViews[it] }, { pageUrls[it] }) { id ->
            events?.onThumbnailReady(id)
        }
    private val settingsApplier = WebViewSettingsApplier(context, mainHandler, webViews)
    private val findController =
        FindInPageController(mainHandler, webViews) { tabId, current, total ->
            events?.onFindResult(tabId, current, total)
        }
    private val faviconStore = FaviconStore(context, capturer.ioExecutor)
    private val cosmeticInjector = CosmeticInjector({ id -> pageUrls[id] }, mainHandler)

    private val fsHost: FullscreenController.Host =
        object : FullscreenController.Host {
            override fun activity() = activityRef
            override fun webViewFor(tabId: String) = webViews[tabId]
            override fun probeState() = probe.state
            override fun startProbe(tabId: String) = probe.begin(tabId)
            override fun stopProbe() = probe.stop()
            override fun orientationSetting() = videoOrientationSetting
            override fun onFullscreenEntered(tabId: String) {
                events?.onVideoFullscreenEntered(tabId)
            }
            override fun onFullscreenExited(tabId: String) {
                events?.onVideoFullscreenExited(tabId)
            }
            override fun onFullscreenShown(container: android.widget.FrameLayout) {
                fsVideoOverlay.attachTo(container)
                if (cachedSpeed != 1.0f) applyPlaybackRate(cachedSpeed)
            }
            override fun onControlsTapConfirmed(x: Float, y: Float) {
                // A tap on the visible control group re-arms the hide
                // countdown; anywhere else toggles visibility (Rust).
                val now = android.os.SystemClock.uptimeMillis()
                try {
                    if (fsVideoOverlay.containsPoint(x, y)) {
                        events?.controlsInteracted(now)
                    } else {
                        events?.controlsTapped(now)
                    }
                } catch (t: Throwable) {
                    android.util.Log.e("TabWebViewManager", "controls tap failed", t)
                }
            }
            override fun onFullscreenCleaned(tabId: String?) {
                fsVideoOverlay.detach()
                cancelControlsHide()
            }
        }

    private val probeHost: VideoProbeLoop.Host =
        object : VideoProbeLoop.Host {
            override fun activity() = activityRef
            override fun orientationSetting() = videoOrientationSetting
            override fun orientationConstantFor(setting: String, width: Int, height: Int) =
                fsController.orientationConstantFor(setting, width, height)
        }
    private val fsController: FullscreenController =
        FullscreenController(context, mainHandler, fsHost)
    private val probe: VideoProbeLoop =
        VideoProbeLoop(mainHandler, { webViews[it] }, probeHost)

    // Video UX mirrors (v0.7.2 PR3): the last rate/lock Rust decided; the
    // overlay chips render from these without a VM round-trip.
    private var cachedSpeed: Float = 1.0f
    private var cachedLocked: Boolean = false

    // Web-feature execution (v0.7.2 PR4): picker, JS dialogs, print.
    private val webFeatures = WebFeatureActions { activityRef }
    private val fsVideoOverlay =
        VideoUxOverlay(
            speeds = speedOptions(),
            onSpeedClick = { events?.setVideoSpeed(it) },
            onLockClick = {
                val dims = fsController.currentDims()
                events?.toggleOrientationLock(videoOrientationSetting, dims.first, dims.second)
            },
            onSpeedMenuToggle = { open ->
                events?.speedMenuToggled(open, android.os.SystemClock.uptimeMillis())
            },
        )

    private val webClientHost =
        object : AeronWebViewClient.Host {
            override fun attachCosmetic(tabId: String, view: WebView) = cosmeticInjector.attach(tabId, view)
            override fun removeWebView(tabId: String) {
                webViews.remove(tabId)
            }
        }
    private val chromeClientHost =
        object : AeronChromeClient.Host {
            override fun showCustomView(tabId: String, view: View, callback: WebChromeClient.CustomViewCallback) =
                fsController.showCustomView(tabId, view, callback)
            override fun fullscreenTabId() = fsController.tabId
            override fun cleanupFullscreen() = fsController.cleanupFullscreen()
            override fun videoPoster(): Bitmap = fsController.videoPoster()
            override fun videoLoadingView(): View? = fsController.videoLoadingView()
            override fun onShowFileChooser(
                callback: ValueCallback<Array<Uri>>,
                acceptTypes: Array<String>,
                allowMultiple: Boolean,
            ) = webFeatures.handleFileChooser(callback, acceptTypes, allowMultiple)
            override fun showJsDialog(
                webView: WebView,
                kind: String,
                message: String,
                defaultValue: String?,
                result: JsResult,
            ) = webFeatures.showJsDialog(webView, kind, message, defaultValue, result)
            override fun permissionDecision(origin: String, resource: String): String =
                events?.permissionDecision(origin, resource) ?: "ask"
            override fun onPermissionPrompt(
                origin: String,
                resources: List<String>,
                answer: (granted: Boolean, remember: Boolean) -> Unit,
            ) {
                val ev = events
                if (ev != null) {
                    ev.onPermissionPrompt(origin, resources, answer)
                } else {
                    answer(false, false)
                }
            }
        }

    // Aim the probe at the fullscreen tab (the only probed state now
    // that PiP is gone).
    private fun syncProbeTarget() {
        val target = fsController.tabId
        if (target == null) {
            probe.stop()
        } else if (probe.targetTabId != target) {
            probe.begin(target)
        }
    }

    fun getOrCreate(tab: TabState): WebView = webViews.getOrPut(tab.id) { createWebView(tab) }

    /** Navigate a tab to [url], creating its WebView if needed. */
    fun load(tab: TabState, url: String) {
        val existing = webViews[tab.id]
        pageUrls[tab.id] = url
        if (existing == null) {
            webViews[tab.id] = createWebView(tab.copy(url = url))
        } else {
            settingsApplier.applyCacheMode(tab.id, existing)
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
        webFeatures.cancelPending()
        if (fsController.tabId == tabId) {
            // Exit on main so no black overlay outlives its tab.
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                exitFullscreen()
            } else {
                mainHandler.post { exitFullscreen() }
            }
        }
        capturer.cancelPending(tabId)
        val dead = webViews.remove(tabId)
        cosmeticInjector.detach(tabId)
        val wasIncognito = settingsApplier.removeTab(tabId)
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
        findController.removeTab(tabId)
        capturer.destroyTab(tabId)
    }
    fun thumbnailFile(thumbKey: String): File = capturer.thumbnailFile(thumbKey)

    /** Debounced idle-time capture (600ms after the request, per tab). */
    fun scheduleCapture(id: String, thumbKey: String) = capturer.scheduleCapture(id, thumbKey)

    /** Capture now (see ThumbnailCapturer); failures skip, never crash. */
    fun captureThumbnail(id: String, thumbKey: String) = capturer.captureThumbnail(id, thumbKey)
    fun isSavedCopy(tabId: String): Boolean = settingsApplier.isSavedCopy(tabId)
    fun refreshCacheModes() = settingsApplier.refreshCacheModes()
    fun allWebViews(): List<WebView> = webViews.values.toList()
    fun allowPopupOnce(tabId: String) = PopupGuard.allowOnce(tabId)
    fun setDesktopMode(tabId: String, enabled: Boolean) = settingsApplier.setDesktopMode(tabId, enabled)
    fun findInPage(tabId: String, queries: List<String>) = findController.findInPage(tabId, queries)
    fun findNextInPage(tabId: String, forward: Boolean) = findController.findNextInPage(tabId, forward)
    fun clearFind(tabId: String) = findController.clearFind(tabId)

    /** Pause a single tab's WebView (stops JS timers / media). */
    fun pause(id: String) {
        webViews[id]?.onPause()
    }

    /** Resume a single tab's WebView. */
    fun resume(id: String) {
        webViews[id]?.onResume()
    }

    /** Pause every WebView (Activity moved to the background). PiP is
     * gone (v0.7.3): nothing keeps playing while the app is hidden. */
    fun pauseAll() {
        foregroundThumb?.invoke()?.let { (id, key) ->
            capturer.cancelPending(id)
            capturer.captureThumbnail(id, key)
        }
        webViews.values.forEach { runCatching { it.onPause() } }
    }

    /** Resume every WebView (Activity returned to the foreground). */
    fun resumeAll() {
        webViews.values.forEach { runCatching { it.onResume() } }
    }

    /** Whether a video is currently shown in the fullscreen overlay. */
    val inFullscreen: Boolean get() = fsController.inFullscreen

    fun showCustomView(tabId: String, view: View, callback: WebChromeClient.CustomViewCallback) =
        fsController.showCustomView(tabId, view, callback)
    fun exitFullscreen() = fsController.exitFullscreen()
    fun cleanupFullscreen() = fsController.cleanupFullscreen()

    /** Autoplay gate flip (v0.7.1 PR2): applies to every live WebView. */
    fun applyAllowAutoplay(enabled: Boolean) {
        allowAutoplay = enabled
        settingsApplier.applyAutoplayToAll(enabled)
    }
    fun applyFullscreenGestures(enabled: Boolean) {
        fullscreenGestures = enabled
        fsController.applyGesturesEnabled(enabled)
    }
    fun applyVideoOrientationSetting(setting: String) {
        videoOrientationSetting = setting
        fsController.applyOrientationSetting(setting)
    }

    // Rust playback-rate effect (v0.7.2 PR3): mirror it for the chips and
    // push it into the fullscreen tab's <video> elements via JS.
    fun applyPlaybackRate(rate: Float) {
        cachedSpeed = rate
        fsController.tabId?.let { webViews[it] }?.let { applyRateToWebView(it, rate) }
        fsVideoOverlay.refresh(rate, cachedLocked)
    }

    // Rust orientation effect (v0.7.2 PR3): the value is either the locked
    // axis or the user's setting again (unlock); the mirror only needs to
    // know whether it differs from the setting.
    fun applyOrientationSetting(value: String) {
        cachedLocked = value != videoOrientationSetting
        fsController.applyOrientationValue(value)
        fsVideoOverlay.refresh(cachedSpeed, cachedLocked)
    }

    // Fullscreen controls mirror (v0.7.3 PR2): Rust decided visibility +
    // menu state; the overlay just draws it (hidden passes taps through).
    fun applyControlsVisible(visible: Boolean, menuOpen: Boolean) {
        fsVideoOverlay.setControlsVisible(visible)
        fsVideoOverlay.setSpeedMenuOpen(menuOpen)
    }

    // The one hide timer for the control group (main thread): Schedule
    // replaces any pending hide; firing reports back into Rust, which
    // hides only if its deadline really passed.
    private val controlsHideRun =
        Runnable {
            try {
                events?.controlsTimeout(android.os.SystemClock.uptimeMillis())
            } catch (t: Throwable) {
                android.util.Log.e("TabWebViewManager", "controls timeout failed", t)
            }
        }

    fun scheduleControlsHide(deadlineMs: Long) {
        try {
            mainHandler.removeCallbacks(controlsHideRun)
            val delay =
                (deadlineMs - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0)
            mainHandler.postDelayed(controlsHideRun, delay)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "scheduleControlsHide failed", t)
        }
    }

    fun cancelControlsHide() {
        try {
            mainHandler.removeCallbacks(controlsHideRun)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "cancelControlsHide failed", t)
        }
    }

    private fun applyRateToWebView(wv: WebView, rate: Float) {
        try {
            val js =
                "(function(){try{var vs=document.querySelectorAll('video');" +
                    "for(var i=0;i<vs.length;i++){vs[i].playbackRate=" +
                    rate +
                    ";}}catch(e){}})()"
            wv.evaluateJavascript(js, null)
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "applyPlaybackRate failed", t)
        }
    }

    // File-chooser result sink (v0.7.2 PR4), wired from
    // MainActivity.onActivityResult; execution lives in WebFeatureActions.
    fun onFileChooserResult(requestCode: Int, resultCode: Int, data: Intent?) =
        webFeatures.onFileChooserResult(requestCode, resultCode, data)

    // Print / save-as-PDF (v0.7.2 PR4) for the given tab's WebView.
    fun printPage(tabId: String) {
        webViews[tabId]?.let { webFeatures.printPage(it) }
    }

    private fun createWebView(tab: TabState): WebView {
        val wv = WebView(context)
        // Explicit MATCH_PARENT (else it can measure wrong under Compose).
        wv.layoutParams =
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        settingsApplier.prepareNewWebView(tab.id, wv)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = !tab.isIncognito
            databaseEnabled = !tab.isIncognito
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            // Autoplay gate (v0.7.1 PR2): user setting decides (default off).
            mediaPlaybackRequiresUserGesture = !allowAutoplay
            saveFormData = false
            setSupportMultipleWindows(true)
            // Mixed content: compatibility mode only (never silent upgrade).
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Keep the system UA for maximum site compatibility.
        }
        wv.webViewClient =
            AeronWebViewClient(tab.id, context, pageUrls, { events }, webClientHost)
        settingsApplier.setIncognito(tab.id, tab.isIncognito)
        settingsApplier.applyCacheMode(tab.id, wv)
        wv.addJavascriptInterface(cosmeticInjector.bridge(tab.id), "AERONCosmeticBridge")
        wv.webChromeClient =
            AeronChromeClient(tab.id, context, { events }, faviconStore, chromeClientHost)
        var lastScrollSent = -1_000_000
        // Platform-side throttle only; the compact/expand decision is Rust's.
        wv.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (Math.abs(scrollY - lastScrollSent) > 16) {
                lastScrollSent = scrollY
                events?.onPageScrolled(tab.id, scrollY)
            }
        }
        wv.setDownloadListener { url, ua, cd, mime, _ ->
            (context.applicationContext as? AERONApplication)?.onDownloadRequested(url, ua, cd, mime)
        }
        if (tab.url.isNotBlank()) wv.loadUrl(tab.url)
        return wv
    }
}
