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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.TabState
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Desktop mode on a real WebView (v0.7.0): enabling it rewrites the UA via
 * the Rust `user_agent_for` decision (X11 desktop shape, no Android/Mobile
 * tokens) and keeps wide-viewport on; disabling restores the untouched
 * platform UA. Also pins the FFI decision itself. Runs in CI via
 * smoke-test.yml (am instrument over the whole test APK).
 */
@RunWith(AndroidJUnit4::class)
class DesktopModeTest {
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

        override fun onPopupBlocked(tabId: String, url: String) {}
    }

    @Test
    fun rustUserAgentDecision() {
        val mobile =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7; wv) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36"
        assertEquals(mobile, uniffi.aeron_core.userAgentFor(mobile, false))
        val desktop = uniffi.aeron_core.userAgentFor(mobile, true)
        assertTrue(desktop.contains("X11; Linux x86_64"))
        assertFalse(desktop.contains("Android"))
        assertFalse(desktop.contains("Mobile"))
        assertTrue(desktop.contains("Chrome/120.0.0.0"))
    }

    @Test
    fun desktopModeRewritesUaAndRestores() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val app = activity.application as AERONApplication
        val manager = app.tabManager
        val realEvents = manager.events
        val tabId = "desktop-test-tab"
        val wvRef = AtomicReference<WebView>()
        try {
            Thread.sleep(1_000) // let first composition wire the real VM events
            manager.events = NoopEvents
            val html = "<!doctype html><html><body><p>desktop mode</p></body></html>"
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
                    ok.set(wv.isAttachedToWindow && wv.width > 0 && wv.progress >= 100)
                }
                ready = ok.get()
                if (!ready) Thread.sleep(200)
            }
            assertTrue("test page never finished loading", ready)

            val platformUa = AtomicReference<String>()
            instrumentation.runOnMainSync { platformUa.set(wvRef.get().settings.userAgentString) }
            assertTrue("platform UA missing", !platformUa.get().isNullOrEmpty())

            // Enable desktop: UA becomes the Rust desktop shape.
            instrumentation.runOnMainSync { manager.setDesktopMode(tabId, true) }
            val deadline2 = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(10)
            var desktopUa: String? = null
            while (System.currentTimeMillis() < deadline2) {
                val seen = AtomicReference<String>()
                val wide = AtomicBoolean(false)
                instrumentation.runOnMainSync {
                    seen.set(wvRef.get().settings.userAgentString)
                    wide.set(wvRef.get().settings.useWideViewPort)
                }
                val ua = seen.get()
                if (ua != null && ua.contains("X11; Linux x86_64")) {
                    desktopUa = ua
                    assertTrue("wide viewport must stay on in desktop mode", wide.get())
                    break
                }
                Thread.sleep(200)
            }
            assertTrue("desktop UA never applied: $desktopUa", desktopUa != null)
            assertFalse(desktopUa!!.contains("Mobile"))

            // Disable again: the untouched platform UA comes back.
            instrumentation.runOnMainSync { manager.setDesktopMode(tabId, false) }
            val deadline3 = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(10)
            var restored = false
            while (!restored && System.currentTimeMillis() < deadline3) {
                val seen = AtomicReference<String>()
                instrumentation.runOnMainSync { seen.set(wvRef.get().settings.userAgentString) }
                restored = seen.get() == platformUa.get()
                if (!restored) Thread.sleep(200)
            }
            assertTrue("platform UA not restored after disabling desktop", restored)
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
