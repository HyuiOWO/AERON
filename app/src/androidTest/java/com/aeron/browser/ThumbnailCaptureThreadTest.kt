package com.aeron.browser

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aeron.browser.browser.TabWebViewManager
import org.junit.Assert.assertFalse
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
 * requires the thumbnail file to land. On the buggy code the process dies
 * inside the debounce and this test fails with it (instrumented run errors,
 * smoke goes red). Runs in CI via smoke-test.yml (am instrument over the
 * whole test APK), same as StartupSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class ThumbnailCaptureThreadTest {

    private object NoopEvents : TabWebViewManager.BrowserEvents {
        override fun onPageStarted(tabId: String, url: String) {}
        override fun onUrlChanged(tabId: String, url: String) {}
        override fun onTitleChanged(tabId: String, title: String) {}
        override fun onProgress(tabId: String, progress: Int) {}
        override fun onPageFinished(tabId: String, url: String) {}
        override fun onError(tabId: String) {}
        override fun onPageScrolled(tabId: String, y: Int) {}
        override fun onThumbnailReady(tabId: String) {}
        override fun onRenderProcessGone(tabId: String) {}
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
        // Keep the fake tab out of the ViewModel/Rust session entirely.
        manager.events = NoopEvents
        try {
            val html = "<!doctype html><html><body style=\"margin:0;background:#145da0\">" +
                "<h1 style=\"color:#ffffff\">hotfix</h1><p>thumbnail thread regression</p></body></html>"
            val dataUrl = "data:text/html;base64," + Base64.encodeToString(html.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val fakeTab = TabState(
                id = tabId, url = "", title = "", isIncognito = false, onHome = false,
                pinned = false, groupId = "", thumbKey = thumbKey, lastActiveMs = 0,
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
                instrumentation.runOnMainSync { val wv = wvRef.get(); ok.set(wv.isAttachedToWindow && wv.width > 0 && wv.progress >= 100) }
                ready = ok.get()
                if (!ready) Thread.sleep(200)
            }
            assertTrue("test page never finished loading", ready)
            Thread.sleep(300)
            // Debounce (600ms on the main looper) + PixelCopy + write must
            // land the file. On the buggy build the process dies inside the
            // debounce, long before this poll expires. PixelCopy can fail
            // transiently on emulators (window not drawn yet), so re-issue
            // the debounced capture until the file lands or the deadline passes.
            val deadline2 = System.currentTimeMillis() + 25_000
            var nextTry = 0L
            while (!thumb.exists() && System.currentTimeMillis() < deadline2) {
                if (System.currentTimeMillis() >= nextTry) {
                    instrumentation.runOnMainSync { manager.scheduleCapture(tabId, thumbKey) }
                    nextTry = System.currentTimeMillis() + 3_000
                }
                Thread.sleep(250)
            }
            assertTrue("thumbnail file never landed (capture crashed or never ran)", thumb.exists())
            assertFalse("activity died during capture", activity.isFinishing || activity.isDestroyed)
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
