package com.aeron.browser.browser

import android.app.Activity
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.Handler
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.roundToInt

// HTML5 fullscreen custom-view overlay (v0.7.1, extracted in v0.7.2 PR2):
// a black VideoGestureOverlay container over the whole Activity window
// holds the page's custom view MATCH_PARENT while the app UI stays
// composed underneath. Window chrome (immersive bars, cutout, brightness
// override, orientation restore) is applied/restored here; Rust decides
// everything stateful (orientation code, PiP keep, Back priority) and
// this class only executes + reports through [Host].
//
// Main-thread only: WebChromeClient callbacks and every mutator run there.
class FullscreenController(
    private val context: android.content.Context,
    private val mainHandler: Handler,
    private val host: Host,
) : VideoGestureOverlay.Host {
    interface Host {
        fun activity(): Activity?

        fun webViewFor(tabId: String): WebView?

        fun probeState(): VideoProbeLoop.State

        fun startProbe(tabId: String)

        fun stopProbe()

        fun orientationSetting(): String

        // PiP source tab (fullscreen seek fallback when the overlay is
        // already gone but PiP is entering/active).
        fun pipSourceTabId(): String?

        fun onFullscreenEntered(tabId: String)

        fun onFullscreenExited(tabId: String)

        // The overlay for [tabId] was torn down; the PiP mirror clears
        // its stale tab id here (same point as the old inline code).
        fun onFullscreenCleaned(tabId: String?)

        // The fullscreen container is on the decorView; the facade hangs
        // the video UX chips (speed/lock) on it (v0.7.2 PR3).
        fun onFullscreenShown(container: FrameLayout) {}
    }

    private var fsView: View? = null
    private var fsCallback: WebChromeClient.CustomViewCallback? = null
    private var fsContainer: FrameLayout? = null
    private var fsTabId: String? = null
    private var fsPrevOrientation: Int =
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var indicatorView: TextView? = null
    private var indicatorHide: Runnable? = null

    @Volatile var gesturesEnabled: Boolean = true

    /** Whether a video is currently shown in the fullscreen overlay. */
    val inFullscreen: Boolean get() = fsView != null

    // The tab shown fullscreen (null when none).
    val tabId: String? get() = fsTabId

    // The page's custom view (PiP source-rect hint reads it).
    val view: View? get() = fsView

    fun applyGesturesEnabled(enabled: Boolean) {
        gesturesEnabled = enabled
        if (!enabled) scheduleIndicatorHide()
    }

    fun applyOrientationSetting(setting: String) {
        try {
            if (inFullscreen) {
                host.activity()?.requestedOrientation =
                    orientationConstantFor(
                        setting,
                        host.probeState().width,
                        host.probeState().height,
                    )
            }
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "applyOrientationSetting failed", t)
        }
    }

    // Probed video dimensions for the orientation-lock decision (Rust
    // captures the axis from setting + dims on ToggleOrientationLock).
    fun currentDims(): Pair<Int, Int> {
        val s = host.probeState()
        return s.width to s.height
    }

    // Apply a Rust-chosen orientation setting value (the lock axis, or the
    // user's setting again on unlock) using the latest probed dims.
    fun applyOrientationValue(value: String) {
        try {
            if (inFullscreen) {
                host.activity()?.requestedOrientation =
                    orientationConstantFor(
                        value,
                        host.probeState().width,
                        host.probeState().height,
                    )
            }
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "applyOrientationValue failed", t)
        }
    }

    override fun gesturesEnabled(): Boolean = gesturesEnabled

    fun showCustomView(tabId: String, view: View, callback: WebChromeClient.CustomViewCallback) {
        try {
            if (fsView != null) {
                runCatching { callback.onCustomViewHidden() }
                return
            }
            val act =
                host.activity() ?: run {
                    runCatching { callback.onCustomViewHidden() }
                    return
                }
            val decor = act.window.decorView as? ViewGroup
            if (decor == null) {
                runCatching { callback.onCustomViewHidden() }
                return
            }
            fsPrevOrientation = act.requestedOrientation
            val container = VideoGestureOverlay(act, this)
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
            host.onFullscreenShown(container)
            fsTabId = tabId
            applyFullscreenWindow(act)
            // Orientation is a Rust decision over the user setting + video
            // dims; dims are unknown synchronously, so apply the setting's
            // default now and correct it when the first probe answers.
            act.requestedOrientation =
                orientationConstantFor(host.orientationSetting(), 0, 0)
            host.startProbe(tabId)
            host.onFullscreenEntered(tabId)
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "showCustomView failed", t)
            runCatching { callback.onCustomViewHidden() }
        }
    }

    fun exitFullscreen() {
        try {
            val callback = fsCallback ?: return
            try {
                callback.onCustomViewHidden()
            } catch (t: Throwable) {
                android.util.Log.e("FullscreenController", "onCustomViewHidden failed", t)
            }
            // The WebView normally answers with onHideCustomView; clean up
            // here too in case it never does (view already hidden).
            cleanupFullscreen()
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "exitFullscreen failed", t)
        }
    }

    fun cleanupFullscreen() {
        val view = fsView ?: return
        val container = fsContainer
        val tabId = fsTabId
        fsView = null
        fsCallback = null
        fsContainer = null
        fsTabId = null
        try {
            host.stopProbe()
            indicatorHide?.let { mainHandler.removeCallbacks(it) }
            indicatorHide = null
            indicatorView = null
            runCatching { view.keepScreenOn = false }
            (container?.parent as? ViewGroup)?.removeView(container)
            (view.parent as? ViewGroup)?.removeView(view)
            host.onFullscreenCleaned(tabId)
            host.activity()?.let { restoreFullscreenWindow(it) }
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "cleanupFullscreen failed", t)
        }
        if (!tabId.isNullOrEmpty()) host.onFullscreenExited(tabId)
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
    fun videoPoster(): Bitmap = transparentPoster()

    // Fully transparent poster so a fullscreen <video> shows no white flash.
    private fun transparentPoster(): Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

    // Small centered spinner over black while the video surface prepares.
    fun videoLoadingView(): View? = try {
        val ctx = host.activity() ?: context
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
        android.util.Log.e("FullscreenController", "videoLoadingView failed", t)
        null
    }

    // Rust decides the orientation code (v0.7.1 PR2); Kotlin only maps it.
    fun orientationConstantFor(setting: String, width: Int, height: Int): Int {
        val code =
            try {
                uniffi.aeron_core.orientationFor(setting, width, height)
            } catch (t: Throwable) {
                android.util.Log.e("FullscreenController", "orientationFor failed", t)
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

    override fun currentBrightnessLevel(): Float {
        val attr = host.activity()?.window?.attributes?.screenBrightness ?: -1f
        return if (attr >= 0f) attr else 0.5f
    }

    override fun applyBrightnessLevel(level: Float) {
        try {
            val act = host.activity() ?: return
            val attrs = act.window.attributes
            attrs.screenBrightness = level.coerceIn(0.05f, 1f)
            act.window.attributes = attrs
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "applyBrightnessLevel failed", t)
        }
    }

    override fun currentVolumeLevel(): Float {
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
            android.util.Log.e("FullscreenController", "currentVolumeLevel failed", t)
            0.5f
        }
    }

    override fun applyVolumeLevel(level: Float) {
        try {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val value = (level * max).roundToInt().coerceIn(0, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "applyVolumeLevel failed", t)
        }
    }

    override fun seekVideoBy(deltaSeconds: Int) {
        seekVideoBy(deltaSeconds, fsTabId ?: host.pipSourceTabId())
    }

    private fun seekVideoBy(deltaSeconds: Int, tabId: String?) {
        try {
            if (tabId == null) return
            val js = VideoScripts.seekJs(deltaSeconds)
            host.webViewFor(tabId)?.evaluateJavascript(js, null)
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "seekVideoBy failed", t)
        }
    }

    override fun showIndicator(text: String) {
        try {
            val tv = indicatorView ?: return
            tv.text = text
            tv.visibility = View.VISIBLE
            scheduleIndicatorHide()
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "showIndicator failed", t)
        }
    }

    override fun scheduleIndicatorHide() {
        try {
            val tv = indicatorView ?: return
            indicatorHide?.let { mainHandler.removeCallbacks(it) }
            val hide = Runnable { runCatching { tv.visibility = View.GONE } }
            indicatorHide = hide
            mainHandler.postDelayed(hide, 900)
        } catch (t: Throwable) {
            android.util.Log.e("FullscreenController", "scheduleIndicatorHide failed", t)
        }
    }
}
