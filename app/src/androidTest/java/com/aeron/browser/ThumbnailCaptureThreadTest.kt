package com.aeron.browser

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aeron.browser.browser.TabWebViewManager
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.TabState
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Regression test for the thumbnail-capture wrong-thread crash (hotfix):
 * scheduleCapture ran its 600ms debounce on the background "aeron-thumb"
 * thread, so captureThumbnail read WebView state (progress, size, attached,
 * location) off the main thread and the app died with "A WebView method was
 * called on thread 'aeron-thumb'" shortly after every PageFinished.
 *
 * Drives the real TabWebViewManager against MainActivity's window: loads a
 * local data: page, waits for progress=100, runs the debounced capture, and
 * then proves the process survived the debounce window (on the buggy code
 * it dies there). The thumbnail file landing is asserted when PixelCopy
 * succeeds; a clean skip (PixelCopy transient failure, common on emulators)
 * is accepted — the requirement is "file written or skipped without error".
 * Runs in CI via smoke-test.yml (am instrument over the whole test APK).
 */
@RunWith(AndroidJUnit4::class)
class ThumbnailCaptureThreadTest {
    private object NoopEvents : TabWebViewManager.BrowserEvents {
        override fun onPageStarted(
            tabId: String,
            url: String,
        ) {}

        override fun onUrlChanged(
            tabId: String,
            url: String,
        ) {}

        override fun onTitleChanged(
            tabId: String,
            title: String,
        ) {}

        override fun onProgress(
            tabId: String,
            progress: Int,
        ) {}

        override fun onPageFinished(
            tabId: String,
            url: String,
        ) {}

        override fun onError(tabId: String) {}

        override fun onPageScrolled(
            tabId: String,
            y: Int,
        ) {}

        override fun onThumbnailReady(tabId: String) {}

        override fun onRenderProcessGone(tabId: String) {}

        override fun onPopupBlocked(
            tabId: String,
            url: String,
        ) {}
    }

    @Test
    fun debouncedCaptureAfterPageLoadDoesNotCrash() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val app = activity.application as AERONApplication
        val manager = app.tabManager
        val realEvents = manager.events
        val tabId = "hotfix-thumb-test"
        val thumbKey = "hotfix-thumb-test-1"
        val thumb = File(File(context.cacheDir, "thumbs"), "$thumbKey.webp")
        thumb.delete()
        val wvRef = AtomicReference<WebView>()
        try {
            Thread.sleep(1_000) // let first composition wire the real VM events
            // Keep the fake tab out of the ViewModel/Rust session entirely.
            manager.events = NoopEvents
            val html =
                "<!doctype html><html><body style=\"margin:0;background:#145da0\">" +
                    "<h1 style=\"color:#ffffff\">hotfix</h1><p>thumbnail thread regression</p></body></html>"
            val dataUrl =
                "data:text/html;base64," + Base64.encodeToString(html.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val fakeTab =
                TabState(
                    id = tabId,
                    url = "",
                    title = "",
                    isIncognito = false,
                    onHome = false,
                    pinned = false,
                    groupId = "",
                    thumbKey = thumbKey,
                    lastActiveMs = 0,
                )
            instrumentation.runOnMainSync {
                val wv = manager.getOrCreate(fakeTab)
                wvRef.set(wv)
                (activity.window.decorView as? ViewGroup)?.addView(wv, ViewGroup.LayoutParams(1, 1))
                manager.load(fakeTab, dataUrl)
            }
            // Attached + fully loaded (progress 100), mirroring PageFinished.
            val deadline = System.currentTimeMillis() + 20_000
            var ready = false
            while (!ready && System.currentTimeMillis() < deadline) {
                val ok = AtomicBoolean(false)
                instrumentation.runOnMainSync {
                    val wv = wvRef.get()
                    ok.set(
                        wv.isAttachedToWindow && wv.width > 0 && wv.progress >= 100,
                    )
                }
                ready = ok.get()
                if (!ready) Thread.sleep(200)
            }
            assertTrue("test page never finished loading", ready)
            Thread.sleep(300)
            instrumentation.runOnMainSync { manager.scheduleCapture(tabId, thumbKey) }
            // Survival window: the 600ms debounce fires in here; on the buggy
            // build the process dies inside it. Prove liveness afterwards by
            // touching the activity + WebView on the main thread.
            Thread.sleep(3_500)
            val alive = AtomicBoolean(false)
            instrumentation.runOnMainSync {
                alive.set(
                    !activity.isFinishing && !activity.isDestroyed && wvRef.get().progress >= 0,
                )
            }
            assertTrue("process/activity died during debounced capture", alive.get())
            // Best-effort file landing: PixelCopy can fail transiently on
            // emulators (window not drawn yet), so re-issue the capture a
            // few times; a clean skip without a crash is acceptable.
            val deadline2 = System.currentTimeMillis() + 12_000
            var nextTry = 0L
            while (!thumb.exists() && System.currentTimeMillis() < deadline2) {
                if (System.currentTimeMillis() >= nextTry) {
                    instrumentation.runOnMainSync { manager.scheduleCapture(tabId, thumbKey) }
                    nextTry = System.currentTimeMillis() + 3_000
                }
                Thread.sleep(250)
            }
            if (thumb.exists()) {
                assertTrue("thumbnail file is empty", thumb.length() > 0)
            } else {
                Log.w(
                    "ThumbnailCaptureThreadTest",
                    "PixelCopy did not land a thumbnail on this device; capture skipped without crashing (acceptable)",
                )
            }
        } finally {
            manager.events = realEvents
            instrumentation.runOnMainSync {
                runCatching { (activity.window.decorView as? ViewGroup)?.removeView(wvRef.get()) }
                runCatching { manager.destroy(tabId) }
            }
            activity.finish()
        }
    }
}
