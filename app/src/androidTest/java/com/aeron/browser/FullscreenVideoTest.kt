package com.aeron.browser

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.util.Base64
import android.view.KeyEvent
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
