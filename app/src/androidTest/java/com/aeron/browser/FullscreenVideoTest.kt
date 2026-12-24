package com.aeron.browser

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Build
import android.util.Base64
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aeron.browser.browser.TabWebViewManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.TabState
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
    ): AtomicReference<WebView> {
        val wvRef = AtomicReference<WebView>()
        val html = "<!doctype html><html><body><p>fullscreen test</p></body></html>"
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
        assertTrue(uniffi.aeron_core.shouldEnterPip(true, true, true))
        assertFalse(uniffi.aeron_core.shouldEnterPip(true, true, false))
        assertFalse(uniffi.aeron_core.shouldEnterPip(false, true, true))
        assertFalse(uniffi.aeron_core.shouldEnterPip(true, false, true))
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

    @Test
    fun enterPipDeniedWhilePlayerPaused() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val tabId = "fullscreen-test-tab-8"
        try {
            Thread.sleep(1_000)
            manager.events = RecordingEvents()
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            awaitMain(instrumentation, "custom view never shown") { manager.inFullscreen }
            // The test page has no playing <video>: the Rust gate must refuse
            // PiP (playing=false) without entering it or crashing.
            instrumentation.runOnMainSync { manager.enterPip() }
            Thread.sleep(700)
            val inPip = AtomicBoolean(true)
            instrumentation.runOnMainSync { inPip.set(activity.isInPictureInPictureMode) }
            assertFalse("PiP must not enter while nothing is playing", inPip.get())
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

    @Test
    fun secondCustomViewIsRejectedWhileFirstShown() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val tabId = "fullscreen-test-tab-2"
        try {
            Thread.sleep(1_000)
            manager.events = RecordingEvents()
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            val first = showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            awaitMain(instrumentation, "first view never shown") { manager.inFullscreen }

            val secondCallback = FakeCallback()
            showFake(instrumentation, activity, wvRef.get(), secondCallback)
            val rejected = AtomicBoolean(false)
            instrumentation.runOnMainSync { rejected.set(secondCallback.hidden) }
            assertTrue("second custom view must be refused", rejected.get())
            val firstKept = AtomicBoolean(false)
            instrumentation.runOnMainSync {
                firstKept.set(first.get().parent != null)
            }
            assertTrue("first custom view must stay shown", firstKept.get())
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

    @Test
    fun destroyingFullscreenTabExitsCleanly() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val realEvents = manager.events
        val tabId = "fullscreen-test-tab-3"
        try {
            Thread.sleep(1_000)
            manager.events = RecordingEvents()
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            val prevOrientation = captureOrientation(instrumentation, activity)
            showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            awaitMain(instrumentation, "custom view never shown") { manager.inFullscreen }

            instrumentation.runOnMainSync { manager.destroy(tabId) }
            awaitMain(instrumentation, "destroy did not exit fullscreen") {
                !manager.inFullscreen &&
                    activity.requestedOrientation == prevOrientation.get()
            }
        } finally {
            manager.events = realEvents
            resetOrientation(instrumentation, activity)
            wvRefHolder = null
        }
    }

    @Test
    fun systemBackExitsFullscreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        val tabId = "fullscreen-test-tab-4"
        try {
            // Real VM wiring stays in place: the entered event must flip the
            // Rust marker so the Compose BackHandler exits fullscreen first.
            Thread.sleep(2_000)
            val wvRef = loadFakeWebView(instrumentation, activity, manager, tabId)
            wvRefHolder = wvRef
            val prevOrientation = captureOrientation(instrumentation, activity)
            showFake(instrumentation, activity, wvRef.get(), FakeCallback())
            awaitMain(instrumentation, "custom view never shown") {
                manager.inFullscreen &&
                    activity.requestedOrientation ==
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            // Deliver BACK straight to the Activity: input injection depends
            // on window focus, which the fake overlay views make flaky; the
            // dispatcher -> BackHandler -> VM path under test is identical.
            instrumentation.runOnMainSync {
                activity.dispatchKeyEvent(
                    KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK),
                )
                activity.dispatchKeyEvent(
                    KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK),
                )
            }
            awaitMain(instrumentation, "Back did not exit fullscreen") {
                !manager.inFullscreen &&
                    activity.requestedOrientation == prevOrientation.get()
            }
        } finally {
            instrumentation.runOnMainSync {
                runCatching { wvRefHide(wvRefHolder) }
                manager.destroy(tabId)
            }
            resetOrientation(instrumentation, activity)
            wvRefHolder = null
        }
    }
}
