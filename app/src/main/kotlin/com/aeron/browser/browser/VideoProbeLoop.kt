package com.aeron.browser.browser

import android.os.Handler
import android.webkit.WebView

// The 2s player probe (v0.7.1 PR2, extracted in v0.7.2 PR2): while
// fullscreen (or armed for a PiP entry), JS reports the main video's
// playing flag + dimensions; Rust decisions (orientation, PiP aspect,
// auto-enter) consume the cached state. The probe itself only reads
// and reports through [Host]; it never decides.
class VideoProbeLoop(
    private val handler: Handler,
    private val webViewFor: (String) -> WebView?,
    private val host: Host,
) {
    interface Host {
        fun activity(): android.app.Activity?

        fun isFullscreen(): Boolean

        fun isInPip(): Boolean

        fun orientationSetting(): String

        fun orientationConstantFor(setting: String, width: Int, height: Int): Int

        fun onAutoEnterMaybe(activity: android.app.Activity)

        fun refreshPipParams()
    }

    data class State(var playing: Boolean = false, var width: Int = 0, var height: Int = 0)

    val state = State()
    var targetTabId: String? = null
    private var answered = false

    fun begin(tabId: String) {
        state.playing = false
        state.width = 0
        state.height = 0
        answered = false
        targetTabId = tabId
        handler.removeCallbacks(runnable)
        handler.post(runnable)
    }

    fun stop() {
        handler.removeCallbacks(runnable)
        targetTabId = null
    }

    fun resetAnswered() {
        answered = false
    }

    // (Re)arm the loop with the first tick after [delayMs] (inline-PiP
    // entry path; the regular loop ticks immediately via begin()).
    fun scheduleDelayed(delayMs: Long) {
        handler.removeCallbacks(runnable)
        handler.postDelayed(runnable, delayMs)
    }

    data class VideoProbe(val playing: Boolean, val width: Int, val height: Int)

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

    fun onProbeResult(result: String?) {
        val parsed = parseProbe(result) ?: return
        val changed =
            parsed.playing != state.playing ||
                parsed.width != state.width ||
                parsed.height != state.height
        state.playing = parsed.playing
        state.width = parsed.width
        state.height = parsed.height
        val act = host.activity() ?: return
        val isSPlus =
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        if (!answered) {
            answered = true
            // Correct the entry-default orientation with the real dims
            // (fullscreen only; inline probes must not rotate the app).
            if (host.isFullscreen()) {
                act.requestedOrientation =
                    host.orientationConstantFor(
                        host.orientationSetting(),
                        parsed.width,
                        parsed.height,
                    )
            }
            if (isSPlus) host.onAutoEnterMaybe(act)
        } else if (changed && isSPlus) {
            host.onAutoEnterMaybe(act)
        }
        if (changed && host.isInPip()) {
            // Aspect + play/pause RemoteAction icon follow the real
            // player state while the PiP window is up.
            host.refreshPipParams()
        }
    }

    // Tab the probe loop currently watches: the fullscreen tab, else the
    // inline tab armed for a PiP entry attempt (v0.7.2).
    private fun targetTab(): String? = fsTabId ?: inlineProbeTabId

    private val runnable: Runnable = object : Runnable {
        override fun run() {
            try {
                val tabId = targetTabId
                val wv = tabId?.let { webViewFor(it) }
                if (tabId == null || wv == null) return
                wv.evaluateJavascript(VideoScripts.VIDEO_PROBE_JS) { result ->
                    try {
                        if (targetTabId != null) onProbeResult(result)
                    } catch (t: Throwable) {
                        android.util.Log.e("VideoProbeLoop", "probe callback failed", t)
                    }
                }
                handler.postDelayed(this, PROBE_INTERVAL_MS)
            } catch (t: Throwable) {
                android.util.Log.e("VideoProbeLoop", "probe failed", t)
            }
        }
    }

    companion object {
        const val PROBE_INTERVAL_MS = 2_000L
    }
}
