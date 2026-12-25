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

        // Find (v0.7.0) / fullscreen (v0.7.1) / PiP (v0.7.2): Rust keeps
        // the counts + state machines; defaults keep simple fakes valid.
        fun onFindResult(tabId: String, current: Int, total: Int) {}
        fun onVideoFullscreenEntered(tabId: String) {}
        fun onVideoFullscreenExited(tabId: String) {}
        fun onPipEntering(tabId: String, videoOnly: Boolean) {}
        fun onPipEntered() {}
        fun onPipExited(reason: String) {}

        // Page left fullscreen; true = Rust keeps the overlay (PiP).
        fun onPageExitedFullscreen(tabId: String): Boolean = false

        // Video UX chips (v0.7.2 PR3): Rust snaps the rate / captures the
        // lock axis; the outcomes return via applyPlaybackRate and
        // applyOrientationSetting. Defaults keep simple fakes valid.
        fun setVideoSpeed(speed: Float) {}

        fun toggleOrientationLock(setting: String, width: Int, height: Int) {}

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

    // Hosting Activity (fullscreen/PiP window ops), wired by MainActivity.
    @Volatile var activityRef: Activity? = null

    // Video settings (v0.7.1 PR2) from Rust-backed storage (VM-pushed).
    @Volatile var allowAutoplay: Boolean = false

    @Volatile var pipEnabled: Boolean = true

    @Volatile var fullscreenGestures: Boolean = true

    @Volatile var videoOrientationSetting: String = "auto"

    // Tab Home considers for inline-video PiP (VM-fed on each UiState).
    @Volatile var pipSourceTabId: String = ""

    // VM-set: foreground (tabId, thumbKey) captured on background (pauseAll).
    var foregroundThumb: (() -> Pair<String, String>?)? = null

    @Volatile var events: BrowserEvents? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val webViews = ConcurrentHashMap<String, WebView>()

    // Current page URL per tab: written on main, READ from the background
    // shouldInterceptRequest thread (WebView.getUrl() there crashes).
    private val pageUrls = ConcurrentHashMap<String, String>()

    // Inline probe target while no fullscreen view is up (pipHost-armed).
    private var inlineProbeTabId: String? = null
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
            override fun pipSourceTabId() = pipController.sourceTabId()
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
            override fun onFullscreenCleaned(tabId: String?) {
                fsVideoOverlay.detach()
                pipController.clearPipTabIf(tabId)
            }
        }
    private val pipHost: PipController.Host =
        object : PipController.Host {
            override fun activity() = activityRef
            override fun webViewFor(tabId: String) = webViews[tabId]
            override fun probeState() = probe.state
            override fun pipEnabled() = pipEnabled
            override fun fsTabId() = fsController.tabId
            override fun fsView() = fsController.view
            override fun isFullscreen() = fsController.inFullscreen
            override fun pipSourceTabId() = pipSourceTabId.ifEmpty { null }
            override fun armInlineProbe(tabId: String, delayedRestart: Boolean) {
                inlineProbeTabId = tabId
                if (delayedRestart) {
                    probe.resetAnswered()
                    probe.targetTabId = tabId
                    probe.scheduleDelayed(VideoProbeLoop.PROBE_INTERVAL_MS)
                } else {
                    syncProbeTarget()
                }
            }
            override fun clearInlineProbe() {
                inlineProbeTabId = null
                syncProbeTarget()
            }
            override fun onProbeResult(result: String?) = probe.onProbeResult(result)
            override fun dispatchEntering(tabId: String, videoOnly: Boolean): Boolean {
                val ev = events ?: return false
                ev.onPipEntering(tabId, videoOnly)
                return true
            }
            override fun dispatchEntered() {
                events?.onPipEntered()
            }
            override fun dispatchExited(reason: String): Boolean {
                val ev = events ?: return false
                ev.onPipExited(reason)
                return true
            }
        }
    private val probeHost: VideoProbeLoop.Host =
        object : VideoProbeLoop.Host {
            override fun activity() = activityRef
            override fun isFullscreen() = fsController.inFullscreen
            override fun isInPip() = pipController.inPip
            override fun orientationSetting() = videoOrientationSetting
            override fun orientationConstantFor(setting: String, width: Int, height: Int) =
                fsController.orientationConstantFor(setting, width, height)
            override fun onAutoEnterMaybe(activity: Activity) = pipController.updateAutoEnter(activity)
            override fun refreshPipParams() = pipController.refreshPipParams()
        }
    private val fsController: FullscreenController =
        FullscreenController(context, mainHandler, fsHost)
    private val pipController: PipController = PipController(context, mainHandler, pipHost)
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

    // Aim the probe at the fullscreen tab, else the armed inline tab.
    private fun syncProbeTarget() {
        val target = fsController.tabId ?: inlineProbeTabId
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
        pipController.destroyTab(tabId)
        if (inlineProbeTabId == tabId) {
            inlineProbeTabId = null
            syncProbeTarget()
        }
        if (pipSourceTabId == tabId) pipSourceTabId = ""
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

    /** Pause every WebView (Activity moved to the background). */
    fun pauseAll() {
        // PiP source keeps playing (onPause would freeze it in the
        // floating window); marked at PipEntering, before onPause.
        val pipSource =
            if (pipController.phase != 0) {
                pipController.sourceTabId() ?: fsController.tabId
            } else {
                null
            }
        if (pipSource == null) {
            foregroundThumb?.invoke()?.let { (id, key) ->
                capturer.cancelPending(id)
                capturer.captureThumbnail(id, key)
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
    val inFullscreen: Boolean get() = fsController.inFullscreen

    /** Whether the PiP window is currently showing (Android reports). */
    val inPip: Boolean get() = pipController.inPip

    /** Whether a PiP entry is in flight (Entering dispatched). */
    val pipEntering: Boolean get() = pipController.pipEntering

    /** Whether the JS video-only PiP presentation is armed/applied. */
    val pipVideoOnlyActive: Boolean get() = pipController.pipVideoOnlyActive
    fun showCustomView(tabId: String, view: View, callback: WebChromeClient.CustomViewCallback) =
        fsController.showCustomView(tabId, view, callback)
    fun exitFullscreen() = fsController.exitFullscreen()
    fun cleanupFullscreen() = fsController.cleanupFullscreen()

    /** Autoplay gate flip (v0.7.1 PR2): applies to every live WebView. */
    fun applyAllowAutoplay(enabled: Boolean) {
        allowAutoplay = enabled
        settingsApplier.applyAutoplayToAll(enabled)
    }
    fun applyPipEnabled(enabled: Boolean) {
        pipEnabled = enabled
        try {
            if (fsController.inFullscreen &&
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
            ) {
                activityRef?.let { pipController.updateAutoEnter(it) }
            }
        } catch (t: Throwable) {
            android.util.Log.e("TabWebViewManager", "applyPipEnabled failed", t)
        }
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

    fun enterPip() = pipController.enterPip()
    fun enterPipFor(tabId: String) = pipController.enterPipFor(tabId)
    fun beginVideoOnlyPip(tabId: String) = pipController.beginVideoOnlyPip(tabId)
    fun onUserLeaveHint() = pipController.onUserLeaveHint()
    fun onPipModeChanged(inPipNow: Boolean) = pipController.onPipModeChanged(inPipNow)
    fun onActivityStart() = pipController.onActivityStart()
    fun onActivityStop() = pipController.onActivityStop()
    fun stopPipVideo(tabId: String) = pipController.stopPipVideo(tabId)
    fun endVideoOnlyPip(tabId: String) = pipController.endVideoOnlyPip(tabId)
    fun handlePipAction(action: String) = pipController.handlePipAction(action)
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
