package com.aeron.browser.browser

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.view.View
import android.webkit.WebView
import androidx.core.content.ContextCompat

// PiP state machine + platform entry (v0.7.2 PR1, extracted in PR2):
// Rust owns the truth; this mirrors the phase locally only to gate
// calls that cannot round-trip and executes the platform enter. The
// settle never uses timers (expand = onActivityStart, close = stop).
class PipController(
    private val context: android.content.Context,
    private val mainHandler: Handler,
    private val host: Host,
) {
    interface Host {
        fun activity(): Activity?
        fun webViewFor(tabId: String): WebView?
        fun probeState(): VideoProbeLoop.State
        fun pipEnabled(): Boolean
        fun fsTabId(): String?
        fun fsView(): View?
        fun isFullscreen(): Boolean
        fun pipSourceTabId(): String?
        // Arm the probe loop on [tabId] (inline entry; delayedRestart
        // resets the answered flag, first tick delayed).
        fun armInlineProbe(tabId: String, delayedRestart: Boolean)
        fun clearInlineProbe()
        fun onProbeResult(result: String?)
        // Rust dispatch bridges; Boolean forms return false with no
        // listener wired (bare tests) so callers unwind locally.
        fun dispatchEntering(tabId: String, videoOnly: Boolean): Boolean
        fun dispatchEntered()
        fun dispatchExited(reason: String): Boolean
    }
    // Local phase mirror: 0 = inactive, 1 = entering, 2 = active.
    private var pipPhase: Int = 0
    private var pipTabId: String? = null
    private var pipVideoOnlyTab: String? = null
    private var pendingPipExpand: Boolean = false
    private var pipReceiver: PipActionReceiver? = null

    private val paramsFactory =
        PipParamsFactory(
            context,
            object : PipParamsFactory.Host {
                override fun probeState() = host.probeState()
                override fun pipModeNow(fullscreen: Boolean) = this@PipController.pipModeNow(fullscreen)
                override fun isFullscreen() = host.isFullscreen()
                override fun fsView() = host.fsView()
                override fun pipVideoOnlyTab() = pipVideoOnlyTab
                override fun webViewFor(tabId: String) = host.webViewFor(tabId)
            },
        )

    val inPip: Boolean get() = pipPhase == 2

    val pipEntering: Boolean get() = pipPhase == 1

    val pipVideoOnlyActive: Boolean get() = pipVideoOnlyTab != null

    val phase: Int get() = pipPhase

    fun sourceTabId(): String? = pipTabId ?: pipVideoOnlyTab

    fun clearPipTabIf(tabId: String?) {
        if (pipTabId == tabId) pipTabId = null
    }

    // Tab destroyed mid-PiP (facade destroy path): undo the video-only
    // presentation, drop mirrors; Rust forgets PiP on tab close itself.
    fun destroyTab(tabId: String) {
        if (pipVideoOnlyTab == tabId) {
            endVideoOnlyPip(tabId)
            if (pipTabId == tabId) pipTabId = null
            if (pipPhase == 1) pipPhase = 0
        }
    }

    fun updateAutoEnter(act: Activity) {
        paramsFactory.updateAutoEnter(act)
    }

    fun refreshPipParams() {
        paramsFactory.refresh(host.activity())
    }

    private fun seekVideoBy(deltaSeconds: Int, tabId: String) {
        try {
            host.webViewFor(tabId)?.evaluateJavascript(
                VideoScripts.seekJs(deltaSeconds),
                null,
            )
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "seekVideoBy failed", t)
        }
    }

    /** Rust PiP flavour for the cached probe state (v0.7.2). */
    private fun pipModeNow(fullscreen: Boolean): String = try {
        uniffi.aeron_core.pipMode(fullscreen, host.probeState().playing, host.pipEnabled())
    } catch (t: Throwable) {
        android.util.Log.e("PipController", "pipMode failed", t)
        "none"
    }

    /**
     * Enter PiP from fullscreen if the Rust gate allows it (v0.7.1 path,
     * kept): synchronous, uses the probe-cached playing state.
     */
    fun enterPip() {
        val tabId = host.fsTabId() ?: return
        if (pipModeNow(true) == "none") return
        beginPip(tabId, videoOnly = false)
        tryEnterPip(tabId)
    }

    // Enter PiP for [tabId]: fullscreen keeps the custom view; inline
    // playing video uses the JS video-only fallback after a fresh probe.
    fun enterPipFor(tabId: String) {
        try {
            if (tabId.isEmpty() || pipPhase != 0) return
            if (host.fsView() != null) {
                enterPip()
            } else {
                enterPipInline(tabId)
            }
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "enterPipFor failed", t)
        }
    }

    private fun enterPipInline(tabId: String) {
        // Fresh probe first (the cached state may be stale), then apply
        // the video-only presentation, then enter. All JS callbacks land
        // on the main thread, so the platform enter call stays legal.
        host.armInlineProbe(tabId, delayedRestart = true)
        val wv = host.webViewFor(tabId) ?: return
        wv.evaluateJavascript(VideoScripts.VIDEO_PROBE_JS) { result ->
            try {
                host.onProbeResult(result)
                if (pipModeNow(false) != "none") {
                    applyVideoOnly(tabId) {
                        beginPip(tabId, videoOnly = true)
                        tryEnterPip(tabId)
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.e("PipController", "inline PiP probe failed", t)
            }
        }
    }

    // Apply the JS video-only presentation; public so tests can drive
    // the fallback without a real PiP window (v0.7.2).
    fun beginVideoOnlyPip(tabId: String) {
        try {
            if (tabId.isEmpty() || pipPhase != 0) return
            host.armInlineProbe(tabId, delayedRestart = false)
            applyVideoOnly(tabId) { beginPip(tabId, videoOnly = true) }
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "beginVideoOnlyPip failed", t)
        }
    }

    private fun applyVideoOnly(tabId: String, onApplied: () -> Unit) {
        val wv = host.webViewFor(tabId) ?: return
        wv.evaluateJavascript(VideoScripts.VIDEO_ONLY_PIP_JS) { result ->
            try {
                val clean = result?.trim()?.trim('"') ?: ""
                if (clean == "ok") {
                    pipVideoOnlyTab = tabId
                    onApplied()
                }
            } catch (t: Throwable) {
                android.util.Log.e("PipController", "video-only JS failed", t)
            }
        }
    }

    /** Rust-side PipEntering + local mirrors + RemoteAction receiver. */
    private fun beginPip(tabId: String, videoOnly: Boolean) {
        if (pipPhase != 0) return
        pipPhase = 1
        pipTabId = tabId
        if (videoOnly) pipVideoOnlyTab = tabId
        host.dispatchEntering(tabId, videoOnly)
        registerPipReceiver()
    }

    private fun tryEnterPip(tabId: String) {
        try {
            val act = host.activity() ?: run {
                unwindPipEnter(tabId)
                return
            }
            val entered = act.enterPictureInPictureMode(paramsFactory.build(autoEnter = false))
            if (!entered) unwindPipEnter(tabId)
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "enterPictureInPictureMode failed", t)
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
            host.clearInlineProbe()
            unregisterPipReceiver()
            if (!host.dispatchExited("failed") && wasVideoOnly) {
                endVideoOnlyPip(tabId)
            }
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "unwindPipEnter failed", t)
        }
    }

    /** Home / recents while watching: enter PiP when Rust allows. */
    fun onUserLeaveHint() {
        try {
            if (pipPhase != 0) return
            val tabId = host.fsTabId() ?: host.pipSourceTabId() ?: return
            enterPipFor(tabId)
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "onUserLeaveHint failed", t)
        }
    }

    // PiP visibility report: true settles Entering -> Active (dispatching
    // PipEntered defensively); false only RECORDS the exit — expand vs
    // close is proven by onActivityStart vs onActivityStop.
    fun onPipModeChanged(inPipNow: Boolean) {
        try {
            if (inPipNow) {
                pendingPipExpand = false
                if (pipPhase == 0) {
                    val tab =
                        host.fsTabId() ?: pipTabId ?: pipVideoOnlyTab ?: host.pipSourceTabId()
                    if (tab != null) beginPip(tab, videoOnly = host.fsView() == null)
                }
                pipPhase = 2
                registerPipReceiver()
                host.dispatchEntered()
            } else if (pipPhase != 0) {
                pendingPipExpand = true
            }
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "onPipModeChanged failed", t)
        }
    }

    /** Activity (re)started: a PiP exit that led here was an expand. */
    fun onActivityStart() {
        try {
            if (pendingPipExpand) settlePipExited("expanded")
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "onActivityStart failed", t)
        }
    }

    // Settle a finished PiP phase in Rust and locally. Effects from the
    // dispatch (EndVideoOnly / ExitFullscreen / StopVideo) run through
    // the VM; without events (bare tests) the unwind happens locally.
    private fun settlePipExited(reason: String) {
        val tab = pipTabId ?: pipVideoOnlyTab ?: host.fsTabId()
        val wasVideoOnly = pipVideoOnlyTab != null
        pendingPipExpand = false
        pipPhase = 0
        pipTabId = null
        pipVideoOnlyTab = null
        host.clearInlineProbe()
        unregisterPipReceiver()
        if (!host.dispatchExited(reason)) {
            if (wasVideoOnly && tab != null) endVideoOnlyPip(tab)
            if (reason == "closed" && tab != null) stopVideo(tab)
        }
    }

    // Activity stopped: a PiP close stops without a restart — the
    // "closed" settle. A plain background stop does nothing here.
    fun onActivityStop() {
        try {
            if (pipPhase != 0) settlePipExited("closed")
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "onActivityStop failed", t)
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
            host.webViewFor(tabId)?.evaluateJavascript(VideoScripts.VIDEO_ONLY_RESTORE_JS, null)
            if (pipVideoOnlyTab == tabId) pipVideoOnlyTab = null
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "endVideoOnlyPip failed", t)
        }
    }

    private fun stopVideo(tabId: String) {
        try {
            host.webViewFor(tabId)?.evaluateJavascript(VideoScripts.PAUSE_VIDEO_JS, null)
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "stopVideo JS failed", t)
        }
        runCatching { host.webViewFor(tabId)?.onPause() }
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
            android.util.Log.e("PipController", "registerPipReceiver failed", t)
        }
    }

    private fun unregisterPipReceiver() {
        try {
            val receiver = pipReceiver ?: return
            pipReceiver = null
            context.unregisterReceiver(receiver)
        } catch (t: Throwable) {
            android.util.Log.e("PipController", "unregisterPipReceiver failed", t)
        }
    }

    /** RemoteAction taps land here (main thread): JS player control. */
    fun handlePipAction(action: String) {
        mainHandler.post {
            try {
                val tabId = pipTabId ?: pipVideoOnlyTab ?: host.fsTabId() ?: return@post
                val wv = host.webViewFor(tabId) ?: return@post
                when (action) {
                    PipActionReceiver.ACTION_TOGGLE ->
                        wv.evaluateJavascript(VideoScripts.TOGGLE_VIDEO_JS) { result ->
                            try {
                                val clean = result?.trim()?.trim('"')
                                if (clean == "playing" || clean == "paused") {
                                    host.probeState().playing = clean == "playing"
                                    refreshPipParams()
                                }
                            } catch (t: Throwable) {
                                android.util.Log.e(
                                    "PipController",
                                    "pip toggle result failed",
                                    t,
                                )
                            }
                        }
                    PipActionReceiver.ACTION_SEEK_BACK -> seekVideoBy(-10, tabId)
                    PipActionReceiver.ACTION_SEEK_FORWARD -> seekVideoBy(10, tabId)
                }
            } catch (t: Throwable) {
                android.util.Log.e("PipController", "handlePipAction failed", t)
            }
        }
    }
}
