package com.aeron.browser

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aeron.browser.browser.TabWebViewManager
import com.aeron.browser.browser.VideoUxOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.Action
import uniffi.aeron_core.BrowserSession
import uniffi.aeron_core.Effect
import uniffi.aeron_core.TabState
import uniffi.aeron_core.UiState
import uniffi.aeron_core.Update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * HTML5 video fullscreen on a real Activity (v0.7.1): the platform custom
 * view is overlaid on the decorView with immersive system bars, cutout
 * SHORT_EDGES, keepScreenOn and sensor-landscape; hiding (or destroying the
 * tab, or pressing system Back) restores every piece of window state. The
 * Back-priority decision itself is pinned by Rust tests in session.rs;
 * here the real Compose BackHandler wiring is exercised end to end.
 * Runs in CI via smoke-test.yml (am instrument over the whole test APK).
 */
@RunWith(AndroidJUnit4::class)
class FullscreenVideoTest {
    private class RecordingEvents : TabWebViewManager.BrowserEvents {
        @Volatile var entered = 0

        @Volatile var exited = 0

        override fun onPageStarted(tabId: String, url: String) {}

        override fun onUrlChanged(tabId: String, url: String) {}

        override fun onTitleChanged(tabId: String, title: String) {}

        override fun onProgress(tabId: String, progress: Int) {}

        override fun onPageFinished(tabId: String, url: String) {}

        override fun onError(tabId: String) {}

        override fun onPageScrolled(tabId: String, y: Int) {}

        override fun onThumbnailReady(tabId: String) {}

        override fun onRenderProcessGone(tabId: String) {}

        override fun onPopupBlocked(tabId: String, url: String) {}

        override fun onVideoFullscreenEntered(tabId: String) {
            entered++
        }

        override fun onVideoFullscreenExited(tabId: String) {
            exited++
        }
    }

    private class FakeCallback : WebChromeClient.CustomViewCallback {
        @Volatile var hidden = false

        override fun onCustomViewHidden() {
            hidden = true
        }
    }

    private fun awaitMain(instrumentation: Instrumentation, description: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val ok = AtomicBoolean(false)
            instrumentation.runOnMainSync { ok.set(cond()) }
            if (ok.get()) return
            Thread.sleep(200)
        }
        fail(description)
    }

    private fun fakeTab(id: String) = TabState(
        id = id,
        url = "",
        title = "",
        isIncognito = false,
        onHome = false,
        pinned = false,
        groupId = "",
        thumbKey = "",
        lastActiveMs = 0,
    )

    private fun loadFakeWebView(
        instrumentation: Instrumentation,
        activity: Activity,
        manager: TabWebViewManager,
        tabId: String,
        html: String = "<!doctype html><html><body><p>fullscreen test</p></body></html>",
    ): AtomicReference<WebView> {
        val wvRef = AtomicReference<WebView>()
        val dataUrl =
            "data:text/html;base64," +
                Base64.encodeToString(html.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        instrumentation.runOnMainSync {
            val wv = manager.getOrCreate(fakeTab(tabId))
            wvRef.set(wv)
            (activity.window.decorView as? ViewGroup)?.addView(
                wv,
                ViewGroup.LayoutParams(1, 1),
            )
            manager.load(fakeTab(tabId), dataUrl)
        }
        awaitMain(instrumentation, "test page never attached") {
            wvRef.get().isAttachedToWindow
        }
        return wvRef
    }

    // Orientation the shared singleTask Activity had before the test
    // showed a custom view; restore must return to exactly this value
    // (asserting a hard-coded UNSPECIFIED leaks between tests).
    private fun captureOrientation(instrumentation: Instrumentation, activity: Activity): AtomicInteger {
        val ref = AtomicInteger(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        instrumentation.runOnMainSync { ref.set(activity.requestedOrientation) }
        return ref
    }

    private fun resetOrientation(instrumentation: Instrumentation, activity: Activity) {
        instrumentation.runOnMainSync {
            activity.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun showFake(
        instrumentation: Instrumentation,
        activity: Activity,
        wv: WebView,
        callback: FakeCallback,
    ): AtomicReference<View> {
        val viewRef = AtomicReference<View>()
        instrumentation.runOnMainSync {
            val v = View(activity)
            viewRef.set(v)
            wv.webChromeClient?.onShowCustomView(v, callback)
        }
        return viewRef
    }

    @Test
    fun showOverlaysLandscapeImmersiveAndHideRestores() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val recording = RecordingEvents()
        val tabId = "fullscreen-test-tab"
        try {
            Thread.sleep(1_000) // let first composition wire the real VM events
            manager.events = recording
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            val prevOrientation = captureOrientation(instrumentation, activity)
            val viewRef = showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            val fakeView = viewRef.get()

            awaitMain(instrumentation, "custom view never entered") {
                recording.entered == 1 && manager.inFullscreen
            }
            awaitMain(instrumentation, "landscape orientation not applied") {
                activity.requestedOrientation ==
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            val onMain = AtomicBoolean(false)
            instrumentation.runOnMainSync {
                onMain.set(
                    fakeView.keepScreenOn &&
                        fakeView.parent is ViewGroup &&
                        (fakeView.parent as View).parent === activity.window.decorView,
                )
            }
            assertTrue("overlay/keepScreenOn wrong on main", onMain.get())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val cutout = AtomicReference<Int>()
                instrumentation.runOnMainSync {
                    cutout.set(
                        activity.window.attributes.layoutInDisplayCutoutMode,
                    )
                }
                assertEquals(
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
                    cutout.get(),
                )
            }

            instrumentation.runOnMainSync {
                wvRef.get().webChromeClient?.onHideCustomView()
            }
            awaitMain(instrumentation, "exit never reported") {
                recording.exited == 1 && !manager.inFullscreen
            }
            // Value-carrying assert: on failure the message names both the
            // captured previous orientation and the actual restored one.
            val restoreDeadline = System.currentTimeMillis() + 10_000
            var actualOrientation = Int.MIN_VALUE
            while (System.currentTimeMillis() < restoreDeadline) {
                val cur = AtomicInteger(Int.MIN_VALUE)
                instrumentation.runOnMainSync { cur.set(activity.requestedOrientation) }
                actualOrientation = cur.get()
                val grandparent = (fakeView.parent as? View)?.parent
                if (actualOrientation == prevOrientation.get() && grandparent == null) {
                    break
                }
                Thread.sleep(200)
            }
            assertEquals(
                "orientation not restored",
                prevOrientation.get(),
                actualOrientation,
            )
            assertNull(
                "fullscreen container still attached after hide",
                (fakeView.parent as? View)?.parent,
            )
        } finally {
            manager.events = realEvents
            instrumentation.runOnMainSync {
                runCatching { wvRefHide(wvRefHolder) }
                manager.destroy(tabId)
            }
            resetOrientation(instrumentation, activity)
            wvRefHolder = null
        }
    }

    // Holder so the finally block can reach the WebView even when the test
    // body failed before assigning; set by showFake callers via loadFakeWebView.
    @Volatile private var wvRefHolder: AtomicReference<WebView>? = null

    private fun wvRefHide(ref: AtomicReference<WebView>?) {
        ref?.get()?.webChromeClient?.onHideCustomView()
    }

    private fun dispatchTouch(container: View, downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        container.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun indicatorState(instrumentation: Instrumentation, container: ViewGroup): Pair<Boolean, String> {
        val visible = AtomicBoolean(false)
        val text = AtomicReference("")
        instrumentation.runOnMainSync {
            var tv: android.widget.TextView? = null
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                if (child is android.widget.TextView) tv = child
            }
            visible.set(tv?.visibility == View.VISIBLE)
            text.set(tv?.text?.toString() ?: "")
        }
        return visible.get() to text.get()
    }

    @Test
    fun ffiVideoDecisionsPinned() {
        assertEquals(
            "landscape",
            uniffi.aeron_core.orientationFor("auto", 1920, 1080),
        )
        assertEquals(
            "unspecified",
            uniffi.aeron_core.orientationFor("auto", 720, 1280),
        )
        assertEquals(
            "portrait",
            uniffi.aeron_core.orientationFor("portrait", 1920, 1080),
        )
        assertEquals(0.75f, uniffi.aeron_core.adjustLevel(0.5f, 0.25f), 0.0001f)
        assertEquals(1f, uniffi.aeron_core.adjustLevel(0.9f, 0.5f), 0.0001f)
        assertEquals(0f, uniffi.aeron_core.adjustLevel(0.1f, -0.5f), 0.0001f)
    }

    @Test
    fun autoplayToggleAppliesToLiveWebView() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val tabId = "fullscreen-test-tab-6"
        try {
            Thread.sleep(1_000)
            manager.events = RecordingEvents()
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            val before = AtomicBoolean(false)
            instrumentation.runOnMainSync {
                before.set(wvRef.get().settings.mediaPlaybackRequiresUserGesture)
            }
            assertTrue("default must require a user gesture", before.get())

            instrumentation.runOnMainSync { manager.applyAllowAutoplay(true) }
            awaitMain(instrumentation, "autoplay=true never applied to WebView") {
                !wvRef.get().settings.mediaPlaybackRequiresUserGesture
            }
            instrumentation.runOnMainSync { manager.applyAllowAutoplay(false) }
            awaitMain(instrumentation, "autoplay=false never re-applied") {
                wvRef.get().settings.mediaPlaybackRequiresUserGesture
            }
        } finally {
            manager.events = realEvents
            instrumentation.runOnMainSync {
                manager.applyAllowAutoplay(false)
                manager.destroy(tabId)
            }
            wvRefHolder = null
        }
    }

    @Test
    fun fullscreenGesturesSwipeAndDoubleTap() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val tabId = "fullscreen-test-tab-7"
        try {
            Thread.sleep(1_000)
            manager.events = RecordingEvents()
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            val viewRef = showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            val fakeView = viewRef.get()
            awaitMain(instrumentation, "custom view never shown") { manager.inFullscreen }
            Thread.sleep(700) // let the landscape rotation settle
            val containerRef = AtomicReference<ViewGroup>()
            awaitMain(instrumentation, "container never laid out") {
                val parent = fakeView.parent as? ViewGroup
                if (parent != null && parent.width > 0 && parent.height > 0) {
                    containerRef.set(parent)
                    true
                } else {
                    false
                }
            }
            val container = containerRef.get()

            // Single tap passes through: the indicator stays hidden. Sizes
            // are read fresh inside each dispatch block: the fullscreen
            // entry rotates the emulator, so stale width/height would put
            // the touch points on the wrong half of the container.
            instrumentation.runOnMainSync {
                val w = container.width.toFloat()
                val h = container.height.toFloat()
                dispatchTouch(container, 1000, 1000, MotionEvent.ACTION_DOWN, w * 0.5f, h * 0.5f)
                dispatchTouch(container, 1000, 1050, MotionEvent.ACTION_UP, w * 0.5f, h * 0.5f)
            }
            val (visAfterTap, _) = indicatorState(instrumentation, container)
            assertFalse("single tap must pass through to the player", visAfterTap)

            // Right-half vertical swipe raises the volume.
            val am = context.getSystemService(AudioManager::class.java)!!
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            instrumentation.runOnMainSync {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol / 4, 0)
            }
            val volBefore = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            instrumentation.runOnMainSync {
                val w = container.width.toFloat()
                val h = container.height.toFloat()
                dispatchTouch(container, 3000, 3000, MotionEvent.ACTION_DOWN, w * 0.75f, h * 0.85f)
                dispatchTouch(container, 3000, 3050, MotionEvent.ACTION_MOVE, w * 0.75f, h * 0.35f)
                dispatchTouch(container, 3000, 3080, MotionEvent.ACTION_MOVE, w * 0.75f, h * 0.25f)
                dispatchTouch(container, 3000, 3100, MotionEvent.ACTION_UP, w * 0.75f, h * 0.25f)
            }
            val volAfter = AtomicInteger(-1)
            instrumentation.runOnMainSync {
                volAfter.set(am.getStreamVolume(AudioManager.STREAM_MUSIC))
            }
            assertTrue(
                "volume swipe must raise volume (before=$volBefore max=$maxVol)",
                volAfter.get() > volBefore,
            )
            val (volVis, volText) = indicatorState(instrumentation, container)
            assertTrue("volume indicator must show", volVis)
            assertTrue("volume indicator text: $volText", volText.contains("%"))

            // Left-half vertical swipe raises the window brightness.
            instrumentation.runOnMainSync {
                val w = container.width.toFloat()
                val h = container.height.toFloat()
                dispatchTouch(container, 5000, 5000, MotionEvent.ACTION_DOWN, w * 0.2f, h * 0.85f)
                dispatchTouch(container, 5000, 5050, MotionEvent.ACTION_MOVE, w * 0.2f, h * 0.5f)
                dispatchTouch(container, 5000, 5080, MotionEvent.ACTION_MOVE, w * 0.2f, h * 0.4f)
                dispatchTouch(container, 5000, 5100, MotionEvent.ACTION_UP, w * 0.2f, h * 0.4f)
            }
            val bright = AtomicReference(-1f)
            instrumentation.runOnMainSync {
                bright.set(activity.window.attributes.screenBrightness)
            }
            assertTrue("brightness override must be applied", bright.get() > 0.8f)

            // Double-tap on the right half seeks +10s (indicator proves it;
            // the page has no <video>, so the JS seek itself is a no-op).
            instrumentation.runOnMainSync {
                val w = container.width.toFloat()
                val h = container.height.toFloat()
                dispatchTouch(container, 7000, 7000, MotionEvent.ACTION_DOWN, w * 0.8f, h * 0.5f)
                dispatchTouch(container, 7000, 7050, MotionEvent.ACTION_UP, w * 0.8f, h * 0.5f)
                dispatchTouch(container, 7000, 7150, MotionEvent.ACTION_DOWN, w * 0.8f, h * 0.5f)
                dispatchTouch(container, 7000, 7200, MotionEvent.ACTION_UP, w * 0.8f, h * 0.5f)
            }
            val (seekVis, seekText) = indicatorState(instrumentation, container)
            assertTrue("seek indicator must show", seekVis)
            assertEquals("+10s", seekText)
        } finally {
            manager.events = realEvents
            instrumentation.runOnMainSync {
                runCatching { wvRefHide(wvRefHolder) }
                manager.destroy(tabId)
            }
            resetOrientation(instrumentation, activity)
            wvRefHolder = null
        }
    }

    // Session-backed events: dispatches fullscreen enter/exit into a
    // real Rust session exactly like BrowserViewModel, and executes the
    // effects back on the manager. Lets tests assert Rust state
    // (chromeVisible, videoFullscreen) end to end on the emulator.
    // (The PiP lifecycle dispatches were removed with PiP in v0.7.3.)
    private class SessionRecordingEvents : TabWebViewManager.BrowserEvents {
        val session = BrowserSession()

        @Volatile var lastState: UiState? = null

        @Volatile var managerRef: TabWebViewManager? = null

        override fun onPageStarted(tabId: String, url: String) {}

        override fun onUrlChanged(tabId: String, url: String) {}

        override fun onTitleChanged(tabId: String, title: String) {}

        override fun onProgress(tabId: String, progress: Int) {}

        override fun onPageFinished(tabId: String, url: String) {}

        override fun onError(tabId: String) {}

        override fun onPageScrolled(tabId: String, y: Int) {}

        override fun onThumbnailReady(tabId: String) {}

        override fun onRenderProcessGone(tabId: String) {}

        override fun onPopupBlocked(tabId: String, url: String) {}

        override fun onVideoFullscreenEntered(tabId: String) {
            handle(session.dispatch(Action.VideoFullscreenEntered(tabId)))
        }

        override fun onVideoFullscreenExited(tabId: String) {
            handle(session.dispatch(Action.VideoFullscreenExited))
        }

        // Fullscreen controls (v0.7.3 PR2): dispatch like the VM and run
        // the visibility/timer effects back on the manager.
        override fun controlsTapped(nowMs: Long) {
            handle(session.dispatch(Action.ControlsTapped(nowMs)))
        }

        override fun controlsInteracted(nowMs: Long) {
            handle(session.dispatch(Action.ControlsInteracted(nowMs)))
        }

        override fun controlsTimeout(nowMs: Long) {
            handle(session.dispatch(Action.ControlsTimeout(nowMs)))
        }

        override fun speedMenuToggled(open: Boolean, nowMs: Long) {
            handle(session.dispatch(Action.SpeedMenuToggled(open, nowMs)))
        }

        // The VM's applyUpdate core for video effects: mirror the state,
        // paint controls visibility, execute rate/orientation/timer effects.
        private fun handle(u: Update) {
            lastState = u.state
            val manager = managerRef ?: return
            manager.applyControlsVisible(u.state.controlsVisible, u.state.speedMenuOpen)
            for (e in u.effects) {
                when (e) {
                    is Effect.ApplyPlaybackRate -> manager.applyPlaybackRate(e.rate)
                    is Effect.ApplyOrientation -> manager.applyOrientationSetting(e.value)
                    is Effect.ScheduleControlsHide -> manager.scheduleControlsHide(e.deadlineMs)
                    is Effect.CancelControlsHide -> manager.cancelControlsHide()
                    else -> {}
                }
            }
        }

        // Video UX chips (v0.7.2 PR3): dispatch like the VM and execute
        // the rate/orientation effects back on the manager.
        override fun setVideoSpeed(speed: Float) {
            handle(
                session.dispatch(
                    Action.SetSpeed(speed, SystemClock.uptimeMillis()),
                ),
            )
        }

        override fun toggleOrientationLock(setting: String, width: Int, height: Int) {
            handle(
                session.dispatch(
                    Action.ToggleOrientationLock(
                        setting,
                        width,
                        height,
                        SystemClock.uptimeMillis(),
                    ),
                ),
            )
        }
    }

    private fun collectTextViews(root: View, out: MutableList<android.widget.TextView>) {
        if (root is android.widget.TextView) out.add(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) collectTextViews(root.getChildAt(i), out)
        }
    }

    // First shown TextView with exactly [text] anywhere on the decorView.
    private fun chipByText(
        instrumentation: Instrumentation,
        activity: Activity,
        text: String,
    ): AtomicReference<View?> {
        val ref = AtomicReference<View?>(null)
        instrumentation.runOnMainSync {
            val all = mutableListOf<android.widget.TextView>()
            collectTextViews(activity.window.decorView, all)
            ref.set(all.firstOrNull { it.isShown && it.text.toString() == text })
        }
        return ref
    }

    // The speed button's value text: the shown rate TextView whose
    // parent (the speed button) also holds the speedometer icon, so
    // option-row chips never match. Main-thread only.
    private fun speedValueTextNow(activity: Activity): String {
        val all = mutableListOf<android.widget.TextView>()
        collectTextViews(activity.window.decorView, all)
        val tv =
            all.firstOrNull { it.isShown && it.text.toString().endsWith("\u00D7") && hasIconSibling(it) }
        return tv?.text?.toString() ?: ""
    }

    private fun hasIconSibling(tv: android.widget.TextView): Boolean {
        val parent = tv.parent as? ViewGroup ?: return false
        for (i in 0 until parent.childCount) {
            if (parent.getChildAt(i) is ImageView) return true
        }
        return false
    }

    private fun speedChipText(
        instrumentation: Instrumentation,
        activity: Activity,
    ): AtomicReference<String> {
        val ref = AtomicReference("")
        instrumentation.runOnMainSync { ref.set(speedValueTextNow(activity)) }
        return ref
    }

    // First view (depth-first) carrying [tag], or null. Main-thread only.
    private fun findByTag(root: View, tag: Any): View? {
        if (root.tag == tag) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findByTag(root.getChildAt(i), tag)?.let { return it }
            }
        }
        return null
    }

    // The lock button (vector icon's parent), or null when not shown.
    private fun lockButtonRef(activity: Activity): View? {
        val icon = findByTag(activity.window.decorView, VideoUxOverlay.LOCK_TAG)
        val btn = icon?.parent as? View ?: return null
        return if (btn.isShown) btn else null
    }

    private fun lockIconRef(activity: Activity): ImageView? =
        findByTag(activity.window.decorView, VideoUxOverlay.LOCK_TAG) as? ImageView

    // The lock button's contentDescription = its action string
    // (lock/unlock); the vector-icon state signal since v0.7.3 PR2.
    private fun lockDescNow(activity: Activity): String =
        lockButtonRef(activity)?.contentDescription?.toString() ?: ""

    private fun lockDesc(
        instrumentation: Instrumentation,
        activity: Activity,
    ): AtomicReference<String> {
        val ref = AtomicReference("")
        instrumentation.runOnMainSync { ref.set(lockDescNow(activity)) }
        return ref
    }

    private fun lockChip(
        instrumentation: Instrumentation,
        activity: Activity,
    ): AtomicReference<View?> {
        val ref = AtomicReference<View?>(null)
        instrumentation.runOnMainSync { ref.set(lockButtonRef(activity)) }
        return ref
    }

    // Single tap at the center of the fullscreen surface (v0.7.3 PR2):
    // a confirmed lone tap reveals the controls. Real event times so the
    // GestureDetector's double-tap window behaves like a finger tap.
    private fun tapCenter(instrumentation: Instrumentation, activity: Activity) {
        instrumentation.runOnMainSync {
            val decor = activity.window.decorView
            val cx = decor.width / 2f
            val cy = decor.height / 2f
            val downAt = SystemClock.uptimeMillis()
            val down =
                MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, cx, cy, 0)
            decor.dispatchTouchEvent(down)
            down.recycle()
            val up =
                MotionEvent.obtain(downAt, downAt + 90, MotionEvent.ACTION_UP, cx, cy, 0)
            decor.dispatchTouchEvent(up)
            up.recycle()
        }
    }

    // Reveal the controls if they auto-hid (each interaction re-arms
    // the 3s Rust deadline, so long tests may need a fresh tap).
    private fun ensureControlsShown(
        instrumentation: Instrumentation,
        activity: Activity,
        recording: SessionRecordingEvents,
    ) {
        if (recording.lastState?.controlsVisible == true) return
        tapCenter(instrumentation, activity)
        awaitMain(instrumentation, "controls never shown after tap") {
            recording.lastState?.controlsVisible == true
        }
    }

    private fun clickChip(instrumentation: Instrumentation, chip: View?) {
        assertTrue("chip must exist to click", chip != null)
        instrumentation.runOnMainSync { chip?.performClick() }
    }

    // Speed + orientation-lock chips (v0.7.2 PR3; tap-to-show since
    // v0.7.3 PR2): tapping them routes through the events into a real
    // Rust session exactly like the VM, and the chips repaint from the
    // effects (button label, vector lock icon).
    @Test
    fun videoUxChipsDriveRustSpeedAndLock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val recording = SessionRecordingEvents()
        val tabId = "video-ux-test-tab"
        try {
            Thread.sleep(1_000) // let first composition wire the real VM events
            manager.events = recording
            recording.managerRef = manager
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            awaitMain(instrumentation, "custom view never entered") {
                recording.lastState?.videoFullscreen == true && manager.inFullscreen
            }
            // Controls start hidden (v0.7.3 PR2): tap to reveal them.
            assertFalse(recording.lastState?.controlsVisible ?: true)
            ensureControlsShown(instrumentation, activity, recording)
            // Normalize speed to 1.0x (manager mirrors survive across tests).
            if (speedChipText(instrumentation, activity).get() != "1.0\u00D7") {
                clickChip(instrumentation, speedButtonHolder(instrumentation, activity))
                awaitMain(instrumentation, "1.0x option never shown") {
                    chipByTextNow(activity, "1.0\u00D7") != null
                }
                clickChip(instrumentation, chipByText(instrumentation, activity, "1.0\u00D7").get())
                awaitMain(instrumentation, "speed never reset to 1.0x") {
                    recording.lastState?.videoSpeed == 1.0f
                }
            }
            // Open the option row and pick 1.5x: Rust snaps + echoes, the
            // button label repaints, the row closes.
            assertEquals("1.0\u00D7", speedChipText(instrumentation, activity).get())
            clickChip(instrumentation, speedButtonHolder(instrumentation, activity))
            awaitMain(instrumentation, "1.5x option never shown") {
                chipByTextNow(activity, "1.5\u00D7") != null
            }
            clickChip(instrumentation, chipByText(instrumentation, activity, "1.5\u00D7").get())
            awaitMain(instrumentation, "speed never became 1.5x in Rust") {
                recording.lastState?.videoSpeed == 1.5f
            }
            awaitMain(instrumentation, "speed button never repainted") {
                speedChipTextNow(activity) == "1.5\u00D7"
            }
            // Lock: normalize to unlocked, then lock/unlock via the
            // vector-icon chip (its contentDescription names the action).
            ensureControlsShown(instrumentation, activity, recording)
            if (lockDesc(instrumentation, activity).get() ==
                activity.getString(R.string.video_unlock_orientation)
            ) {
                clickChip(instrumentation, lockChip(instrumentation, activity).get())
                awaitMain(instrumentation, "orientation never unlocked") {
                    recording.lastState?.orientationLocked == false
                }
            }
            clickChip(instrumentation, lockChip(instrumentation, activity).get())
            awaitMain(instrumentation, "orientation never locked in Rust") {
                recording.lastState?.orientationLocked == true
            }
            awaitMain(instrumentation, "lock icon never repainted") {
                lockDescNow(activity) == activity.getString(R.string.video_unlock_orientation)
            }
            clickChip(instrumentation, lockChip(instrumentation, activity).get())
            awaitMain(instrumentation, "orientation never unlocked again") {
                recording.lastState?.orientationLocked == false
            }
            // Leave the shared manager at 1.0x for the tests that follow.
            ensureControlsShown(instrumentation, activity, recording)
            clickChip(instrumentation, speedButtonHolder(instrumentation, activity))
            awaitMain(instrumentation, "1.0x option never shown at cleanup") {
                chipByTextNow(activity, "1.0\u00D7") != null
            }
            clickChip(instrumentation, chipByText(instrumentation, activity, "1.0\u00D7").get())
            awaitMain(instrumentation, "speed never reset at cleanup") {
                recording.lastState?.videoSpeed == 1.0f
            }
        } finally {
            manager.events = realEvents
            instrumentation.runOnMainSync {
                runCatching { wvRefHide(wvRefHolder) }
                manager.destroy(tabId)
            }
            resetOrientation(instrumentation, activity)
            wvRefHolder = null
        }
    }

    // Fullscreen controls (v0.7.3 PR2): hidden on entry; a confirmed
    // tap reveals them; idling past the Rust deadline hides them; an
    // open speed menu never auto-hides; choosing a rate applies
    // playbackRate to the page and re-arms the countdown; the lock
    // toggle swaps the vector drawable and drives requestedOrientation.
    @Test
    fun fullscreenControlsTapAutoHideMenuAndLock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val recording = SessionRecordingEvents()
        val tabId = "controls-test-tab"
        try {
            Thread.sleep(1_000) // let first composition wire the real VM events
            manager.events = recording
            recording.managerRef = manager
            val html = "<!doctype html><html><body><video id=\"v\"></video></body></html>"
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId, html)
            wvRefHolder = wvRef
            showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            awaitMain(instrumentation, "custom view never entered") {
                recording.lastState?.videoFullscreen == true && manager.inFullscreen
            }
            // Hidden by default; the lock is a vector icon, never emoji text.
            assertFalse(recording.lastState?.controlsVisible ?: true)
            assertNoLockEmojiText(instrumentation, activity)
            // Normalize speed to 1.0x first (shared manager mirrors).
            ensureControlsShown(instrumentation, activity, recording)
            if (recording.lastState?.videoSpeed != 1.0f) {
                clickChip(instrumentation, speedButtonHolder(instrumentation, activity))
                awaitMain(instrumentation, "1.0x option never shown") {
                    chipByTextNow(activity, "1.0\u00D7") != null
                }
                clickChip(
                    instrumentation,
                    chipByText(instrumentation, activity, "1.0\u00D7").get(),
                )
                awaitMain(instrumentation, "speed never reset to 1.0x") {
                    recording.lastState?.videoSpeed == 1.0f
                }
            }
            // Tap shows; idling past the deadline hides (facade timer
            // fires back into Rust ControlsTimeout).
            tapCenter(instrumentation, activity)
            awaitMain(instrumentation, "controls never shown after tap") {
                recording.lastState?.controlsVisible == true
            }
            awaitMain(instrumentation, "controls never auto-hid") {
                recording.lastState?.controlsVisible == false
            }
            // Show again and open the speed menu: no auto-hide while open.
            tapCenter(instrumentation, activity)
            awaitMain(instrumentation, "controls never reshown") {
                recording.lastState?.controlsVisible == true
            }
            clickChip(instrumentation, speedButtonHolder(instrumentation, activity))
            awaitMain(instrumentation, "speed menu never opened") {
                recording.lastState?.speedMenuOpen == true
            }
            Thread.sleep(4_000) // comfortably past the 3s deadline
            assertTrue(
                "open speed menu must block auto-hide",
                recording.lastState?.controlsVisible ?: false,
            )
            // Choose 1.5x: the rate lands on the page <video>, the menu
            // closes, and the re-armed countdown hides the group.
            clickChip(instrumentation, chipByText(instrumentation, activity, "1.5\u00D7").get())
            awaitMain(instrumentation, "speed never became 1.5x in Rust") {
                recording.lastState?.videoSpeed == 1.5f
            }
            awaitMain(instrumentation, "menu never closed after choose") {
                recording.lastState?.speedMenuOpen == false
            }
            assertEquals(
                "1.5",
                evalJsString(
                    instrumentation,
                    wvRef.get(),
                    "String(document.getElementById('v').playbackRate)",
                ),
            )
            awaitMain(instrumentation, "controls never hid after choose") {
                recording.lastState?.controlsVisible == false
            }
            // Lock toggle: description + drawable swap, orientation locks.
            ensureControlsShown(instrumentation, activity, recording)
            val descBefore = AtomicReference("")
            val stateBefore =
                AtomicReference<android.graphics.drawable.Drawable.ConstantState?>(null)
            instrumentation.runOnMainSync {
                descBefore.set(lockDescNow(activity))
                stateBefore.set(lockIconRef(activity)?.drawable?.constantState)
            }
            assertEquals(
                activity.getString(R.string.video_lock_orientation),
                descBefore.get(),
            )
            clickChip(instrumentation, lockChip(instrumentation, activity).get())
            awaitMain(instrumentation, "orientation lock never engaged") {
                recording.lastState?.orientationLocked == true &&
                    lockDescNow(activity) ==
                    activity.getString(R.string.video_unlock_orientation)
            }
            val stateAfter =
                AtomicReference<android.graphics.drawable.Drawable.ConstantState?>(null)
            instrumentation.runOnMainSync {
                stateAfter.set(lockIconRef(activity)?.drawable?.constantState)
            }
            assertNotSame(
                "lock icon drawable must swap locked vs open",
                stateBefore.get(),
                stateAfter.get(),
            )
            val orient = AtomicInteger(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            instrumentation.runOnMainSync { orient.set(activity.requestedOrientation) }
            assertTrue(
                "locked orientation must drive requestedOrientation",
                orient.get() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            )
            clickChip(instrumentation, lockChip(instrumentation, activity).get())
            awaitMain(instrumentation, "orientation never unlocked again") {
                recording.lastState?.orientationLocked == false
            }
            // Leave the shared manager at 1.0x for the tests that follow.
            ensureControlsShown(instrumentation, activity, recording)
            clickChip(instrumentation, speedButtonHolder(instrumentation, activity))
            awaitMain(instrumentation, "1.0x option never shown at cleanup") {
                chipByTextNow(activity, "1.0\u00D7") != null
            }
            clickChip(instrumentation, chipByText(instrumentation, activity, "1.0\u00D7").get())
            awaitMain(instrumentation, "speed never reset at cleanup") {
                recording.lastState?.videoSpeed == 1.0f
            }
        } finally {
            manager.events = realEvents
            instrumentation.runOnMainSync {
                runCatching { wvRefHide(wvRefHolder) }
                manager.destroy(tabId)
            }
            resetOrientation(instrumentation, activity)
            wvRefHolder = null
        }
    }

    // No lock-emoji TextView anywhere in the window (v0.7.3 PR2: the lock
    // is a vector icon; glyphs as escapes so this file stays glyph-free).
    private fun assertNoLockEmojiText(instrumentation: Instrumentation, activity: Activity) {
        val lockedGlyph = "\uD83D\uDD12"
        val unlockedGlyph = "\uD83D\uDD13"
        instrumentation.runOnMainSync {
            val all = mutableListOf<android.widget.TextView>()
            collectTextViews(activity.window.decorView, all)
            val bad =
                all.firstOrNull {
                    val text = it.text.toString()
                    text.contains(lockedGlyph) || text.contains(unlockedGlyph)
                }
            assertTrue("lock emoji TextView found: ${bad?.text}", bad == null)
        }
    }

    // The speed button itself = the shown rate TextView's parent (the
    // icon+value chip), so performClick lands on the real button.
    private fun speedButtonHolder(instrumentation: Instrumentation, activity: Activity): View? {
        val ref = AtomicReference<View?>(null)
        instrumentation.runOnMainSync {
            val all = mutableListOf<android.widget.TextView>()
            collectTextViews(activity.window.decorView, all)
            val tv =
                all.firstOrNull {
                    it.isShown && it.text.toString().endsWith("\u00D7") && hasIconSibling(it)
                }
            ref.set(tv?.parent as? View)
        }
        return ref.get()
    }


    // Direct readers for use inside awaitMain conds: those already run on
    // the main thread, and nesting runOnMainSync there is illegal
    // ("can not be called from the main application thread").
    private fun chipByTextNow(activity: Activity, text: String): View? {
        val all = mutableListOf<android.widget.TextView>()
        collectTextViews(activity.window.decorView, all)
        return all.firstOrNull { it.isShown && it.text.toString() == text }
    }

    private fun speedChipTextNow(activity: Activity): String = speedValueTextNow(activity)

    private fun evalJs(instrumentation: Instrumentation, wv: WebView, js: String): AtomicReference<String> {
        val ref = AtomicReference("")
        instrumentation.runOnMainSync {
            wv.evaluateJavascript(js) { result -> ref.set(result ?: "") }
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (ref.get().isNotEmpty()) break
            Thread.sleep(100)
        }
        return ref
    }

    private fun evalJsString(instrumentation: Instrumentation, wv: WebView, js: String): String =
        evalJs(instrumentation, wv, js).get().trim().trim('"')
}
