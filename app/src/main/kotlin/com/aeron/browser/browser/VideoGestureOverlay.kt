package com.aeron.browser.browser

import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.roundToInt

// Fullscreen touch surface (v0.7.1 PR2 gesture set, extracted in
// v0.7.2 PR2): steals only vertical swipes (brightness on the left
// half, volume on the right) and double-taps (seek -10s/+10s by side).
// Single taps and horizontal drags pass through untouched so the page
// player's own controls keep working. Fully inert when the gestures
// setting is off.
//
// Detection runs from BOTH onInterceptTouchEvent (when the child
// custom view consumes the DOWN, the normal WebView case) and
// onTouchEvent (when it does not: ViewGroup then stops consulting
// the intercept hook, so MOVE/UP bookkeeping must live here too).
// The shared state machine is idempotent per event — do NOT collapse
// it to a single path (that was the v0.7.1 smoke-test failure).
//
// v0.7.3 PR2: a GestureDetector also watches the same stream (deduped
// per event) and reports onSingleTapConfirmed — a lone tap toggles the
// Rust-owned control group without ever consuming the event, so the
// page's own controls still receive every tap. Works with the
// gestures setting off (only swipe/double-tap are gated by it).
class VideoGestureOverlay internal constructor(ctx: android.content.Context, private val host: Host) :
    FrameLayout(ctx) {
    interface Host {
        fun gesturesEnabled(): Boolean

        fun currentBrightnessLevel(): Float

        fun currentVolumeLevel(): Float

        fun applyBrightnessLevel(level: Float)

        fun applyVolumeLevel(level: Float)

        fun showIndicator(text: String)

        fun scheduleIndicatorHide()

        fun seekVideoBy(deltaSeconds: Int)

        // Confirmed single tap at container coords: the facade asks
        // Rust to toggle/re-arm the controls (never consumes the tap).
        fun onControlsTapConfirmed(x: Float, y: Float)
    }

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
    private var lastFedTime = -1L
    private var lastFedAction = -1

    // Reports lone taps (onSingleTapConfirmed waits out the double-tap
    // window, so a seek double-tap never toggles the controls).
    private val gestureDetector =
        GestureDetector(
            ctx,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    try {
                        host.onControlsTapConfirmed(e.x, e.y)
                    } catch (t: Throwable) {
                        android.util.Log.e(
                            "VideoGestureOverlay",
                            "controls tap report failed",
                            t,
                        )
                    }
                    return false
                }
            },
        )

    // Feed the detector exactly once per physical event: the same
    // event can arrive via intercept AND onTouchEvent (see header).
    private fun feedDetector(ev: MotionEvent) {
        val t = ev.eventTime
        val a = ev.actionMasked
        if (t == lastFedTime && a == lastFedAction) return
        lastFedTime = t
        lastFedAction = a
        gestureDetector.onTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        feedDetector(ev)
        if (!host.gesturesEnabled()) return false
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
                "VideoGestureOverlay",
                "fullscreen intercept failed",
                t,
            )
            false
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean = try {
        feedDetector(ev)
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
        android.util.Log.e("VideoGestureOverlay", "fullscreen touch failed", t)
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
                host.currentBrightnessLevel()
            } else {
                host.currentVolumeLevel()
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
        host.scheduleIndicatorHide()
    }

    private fun applySwipe(y: Float) {
        val fraction = (downY - y) / height.coerceAtLeast(1)
        val level = uniffi.aeron_core.adjustLevel(startLevel, fraction)
        val pct = (level * 100).roundToInt()
        // Plain percent text: no emoji/symbol glyphs as icons (v0.7.3).
        if (brightnessSide) {
            host.applyBrightnessLevel(level)
            host.showIndicator("$pct%")
        } else {
            host.applyVolumeLevel(level)
            host.showIndicator("$pct%")
        }
    }

    private fun seekBySide(x: Float) {
        val delta = if (x < width / 2f) -10 else 10
        host.seekVideoBy(delta)
        host.showIndicator(if (delta > 0) "+10s" else "-10s")
    }
}
