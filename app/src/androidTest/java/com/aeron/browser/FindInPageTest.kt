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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.TabState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Find-in-page end-to-end on a real WebView (v0.7.0): loads a local data:
 * page through TabWebViewManager, then proves the platform find plumbing
 * reports match counts back through BrowserEvents — including the Rust
 * diacritic-variant fallback (accented query finds plain page text via the
 * second variant) and findNext stepping. Runs in CI via smoke-test.yml
 * (am instrument over the whole test APK).
 */
@RunWith(AndroidJUnit4::class)
class FindInPageTest {
    private class CaptureEvents : TabWebViewManager.BrowserEvents {
        @Volatile var latch = CountDownLatch(1)

        @Volatile var current = -1

        @Volatile var total = -1

        override fun onFindResult(tabId: String, current: Int, total: Int) {
            this.current = current
            this.total = total
            latch.countDown()
        }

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
    }

    @Test
    fun findReportsCountsNextStepsAndDiacriticVariantMatches() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val app = activity.application as AERONApplication
        val manager = app.tabManager
        val realEvents = manager.events
        val tabId = "find-test-tab"
        val wvRef = AtomicReference<WebView>()
        val capture = CaptureEvents()
        try {
            Thread.sleep(1_000) // let first composition wire the real VM events
            manager.events = capture
            val html =
                "<!doctype html><html><body>" +
                    "<p>aeronfind</p><p>aeronfind</p><div>aeronfind</div>" +
                    "<p>tim kiem</p><p>tim kiem</p>" +
                    "</body></html>"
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
                    thumbKey = "",
                    lastActiveMs = 0,
                )
            instrumentation.runOnMainSync {
                val wv = manager.getOrCreate(fakeTab)
                wvRef.set(wv)
                (activity.window.decorView as? ViewGroup)?.addView(wv, ViewGroup.LayoutParams(1, 1))
                manager.load(fakeTab, dataUrl)
            }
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

            // Plain search: three matches, first one active.
            capture.latch = CountDownLatch(1)
            instrumentation.runOnMainSync { manager.findInPage(tabId, listOf("aeronfind")) }
            assertTrue("find did not report", capture.latch.await(15, TimeUnit.SECONDS))
            assertEquals("expected 3 matches", 3, capture.total)
            val first = capture.current
            assertTrue("current ordinal out of range: $first", first in 1..3)

            // Stepping forward moves the active match (wrapping at the end).
            capture.latch = CountDownLatch(1)
            instrumentation.runOnMainSync { manager.findNextInPage(tabId, true) }
            assertTrue("findNext did not report", capture.latch.await(15, TimeUnit.SECONDS))
            assertEquals(3, capture.total)
            assertEquals("findNext should advance the active match", first % 3 + 1, capture.current)

            // Diacritic variant: accented query misses, stripped variant hits.
            capture.latch = CountDownLatch(1)
            instrumentation.runOnMainSync { manager.findInPage(tabId, listOf("tìm kiếm", "tim kiem")) }
            assertTrue("variant find did not report", capture.latch.await(15, TimeUnit.SECONDS))
            assertEquals("stripped variant should match 2", 2, capture.total)

            // Clearing must be safe and leave the WebView usable.
            instrumentation.runOnMainSync { manager.clearFind(tabId) }
            Thread.sleep(300)
            val alive = AtomicBoolean(false)
            instrumentation.runOnMainSync {
                alive.set(!activity.isFinishing && !activity.isDestroyed && wvRef.get().progress >= 0)
            }
            assertTrue("activity died around clearFind", alive.get())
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
