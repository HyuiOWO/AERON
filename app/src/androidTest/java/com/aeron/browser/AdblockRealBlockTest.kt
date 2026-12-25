package com.aeron.browser

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.TabWebViewManager
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.TabState
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * End-to-end proof (v0.6.3 PR2) that network blocking AND generic cosmetic
 * hiding really work through a real WebView: a loopback HTTP server serves
 * a page with an /ads/ image + script and .ad-banner elements (one at load,
 * one appended later by page JS); the engine holds `||127.0.0.1/ads/` and
 * `##.ad-banner` / `##.ad-banner-dyn` rules. Asserts the blocked counters
 * move and both elements end up display:none (the second via the
 * MutationObserver collector path).
 *
 * Runs in CI via smoke-test.yml (am instrument over the whole test APK).
 */
@RunWith(AndroidJUnit4::class)
class AdblockRealBlockTest {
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

    /** Minimal loopback HTTP server: canned page + /ads/ assets. */
    private class LocalServer {
        private val socket = ServerSocket(0)
        val port: Int get() = socket.localPort

        @Volatile var running = true
        private val gif = Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", Base64.DEFAULT)

        fun start() {
            thread(isDaemon = true) {
                while (running) {
                    try {
                        val client = socket.accept()
                        thread(isDaemon = true) { serve(client) }
                    } catch (e: Exception) {
                        if (running) throw e
                    }
                }
            }
        }

        private fun serve(client: Socket) {
            try {
                client.use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    val requestLine = reader.readLine() ?: return
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val path = requestLine.split(' ').getOrNull(1) ?: "/"
                    val (type, body, code) =
                        when {
                            path.startsWith("/ads/banner.gif") -> Triple("image/gif", gif, 200)
                            path.startsWith(
                                "/ads/ad.js",
                            ) -> Triple("application/javascript", "window.__aeronAd=1;".toByteArray(), 200)
                            path == "/" ||
                                path.startsWith(
                                    "/index",
                                ) -> Triple("text/html", pageHtml(port).toByteArray(), 200)
                            else -> Triple("text/plain", "nf".toByteArray(), 404)
                        }
                    val head =
                        (
                            "HTTP/1.1 $code OK\r\nContent-Type: $type\r\n" +
                                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            ).toByteArray()
                    s.getOutputStream().write(head + body)
                    s.getOutputStream().flush()
                }
            } catch (t: Throwable) {
                // Socket closed at teardown or client went away.
            }
        }

        fun close() {
            running = false
            runCatching { socket.close() }
        }

        companion object {
            fun pageHtml(port: Int) = "<!doctype html><html><head><title>t</title></head><body>" +
                "<img src=\"http://127.0.0.1:$port/ads/banner.gif\" alt=\"ad\">" +
                "<script src=\"http://127.0.0.1:$port/ads/ad.js\"></script>" +
                "<div class=\"ad-banner\">ADBOX</div>" +
                "<script>setTimeout(function(){var d=document.createElement('div');" +
                "d.className='ad-banner-dyn';d.textContent='DYN';document.body.appendChild(d);},600);</script>" +
                "</body></html>"
        }
    }

    @Test
    fun localAdPageIsBlockedAndHidden() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val app = activity.application as AERONApplication
        val manager = app.tabManager
        val realEvents = manager.events
        val server = LocalServer()
        val tabId = "adblock-real-test"
        val wvRef = AtomicReference<WebView>()
        try {
            server.start()
            val url = "http://localhost:${server.port}/"
            // Engine: only the custom list carrying the test rules. The
            // app-init coroutine can apply the balanced preset over our
            // flags once (first run), so repair in a loop until the engine
            // provably blocks the /ads/ rule.
            val listsDir = File(app.filesDir, "filterlists").apply { mkdirs() }
            File(listsDir, "custom.txt").writeText(
                "||127.0.0.1/ads/\n||localhost/ads/\n||ads.example.com/banner.gif\n/ads/\n" +
                    "##.ad-banner\n##.ad-banner-dyn\n",
            )
            AdblockManager.bind(app, app.storage)
            // Let the app-init coroutine finish its one-time preset
            // application first; it rebuilds the engine afterwards with
            // whatever flags are current, so from then on our flags stick.
            val presetDeadline = System.currentTimeMillis() + 15_000
            while (app.storage.getSetting("filter_preset") == null && System.currentTimeMillis() < presetDeadline) {
                Thread.sleep(200)
            }
            Thread.sleep(1_500)
            val probes =
                listOf(
                    "http://127.0.0.1:${server.port}/ads/banner.gif" to "image",
                    "http://localhost:${server.port}/ads/banner.gif" to "image",
                    "http://ads.example.com/banner.gif" to "image",
                )
            val setupDeadline = System.currentTimeMillis() + 20_000
            var engineReady = false
            var diag = ""
            while (!engineReady && System.currentTimeMillis() < setupDeadline) {
                app.storage.setSetting("filter_preset", "custom")
                app.storage.setSetting("filter_custom_enabled", "1")
                for (l in AdblockManager.registry()) {
                    if (l.id != "custom") app.storage.setSetting("filter_${l.id}_enabled", "0")
                }
                AdblockManager.setCosmeticEnabled(true)
                AdblockManager.rebuildFromDisk(app)
                val results = probes.map { (u, ty) -> AdblockManager.shouldBlock(u, url, ty) }
                diag = "customEnabled=${AdblockManager.listEnabled("custom")} " +
                    "probes=$results stats=${AdblockManager.engineStats().inspected}/" +
                    "${AdblockManager.engineStats().blocked} src=${AdblockManager.engineSource}"
                engineReady = results.any { it }
                if (!engineReady) Thread.sleep(500)
            }
            assertTrue("engine never picked up the custom rules: $diag", engineReady)
            AdblockManager.resetStats()
            manager.events = NoopEvents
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
                manager.load(fakeTab, url)
            }
            // Loaded: wait until the WebView URL is our page (a fresh
            // WebView reports progress 100 even before loading).
            val deadline = System.currentTimeMillis() + 20_000
            var ready = false
            while (!ready && System.currentTimeMillis() < deadline) {
                val ok = AtomicBoolean(false)
                instrumentation.runOnMainSync {
                    val wv = wvRef.get()
                    ok.set(wv.isAttachedToWindow && wv.progress >= 100 && (wv.url ?: "").startsWith("http://localhost"))
                }
                ready = ok.get()
                if (!ready) Thread.sleep(200)
            }
            assertTrue("test page never finished loading", ready)

            fun displayOf(selector: String): String {
                val out = AtomicReference<String?>()
                val latch = CountDownLatch(1)
                instrumentation.runOnMainSync {
                    wvRef.get().evaluateJavascript(
                        "var e=document.querySelector('$selector'); e ? getComputedStyle(e).display : 'missing'",
                    ) { v ->
                        out.set(v)
                        latch.countDown()
                    }
                }
                if (!latch.await(5, TimeUnit.SECONDS)) fail("evaluateJavascript timed out for $selector")
                return out.get() ?: "null"
            }

            // Poll: network blocks land fast; generic cosmetic needs a
            // bridge round-trip, the dynamic box needs the observer cycle.
            var blocked = 0L
            var d1 = ""
            var d2 = ""
            val deadline2 = System.currentTimeMillis() + 12_000
            while (System.currentTimeMillis() < deadline2) {
                blocked = AdblockManager.blockedCount()
                d1 = displayOf(".ad-banner")
                d2 = displayOf(".ad-banner-dyn")
                if (blocked > 0 && d1.contains("none") && d2.contains("none")) break
                Thread.sleep(400)
            }
            val wvUrl = AtomicReference<String?>()
            instrumentation.runOnMainSync { wvUrl.set(wvRef.get().url) }
            val styleTxt = AtomicReference<String?>()
            val latch2 = CountDownLatch(1)
            instrumentation.runOnMainSync {
                wvRef.get().evaluateJavascript(
                    "(function(){var s=document.getElementById('aeron-cosmetic-generic');" +
                        "return (window.__aeronCos||'noflag')+'|'+(s?s.textContent:'no-style');})()",
                ) { v ->
                    styleTxt.set(v)
                    latch2.countDown()
                }
            }
            latch2.await(5, TimeUnit.SECONDS)
            // TEMP-DIAGNOSTIC (v0.7.2 PR2): distinguish engine-state loss
            // from a live-path divergence. Strip before merge.
            val reprobe =
                AdblockManager.shouldBlock(
                    "http://127.0.0.1:${server.port}/ads/banner.gif",
                    url,
                    "image",
                )
            assertTrue(
                "no request was blocked (total=${AdblockManager.blockedCount()} " +
                    "inspected=${AdblockManager.engineStats().inspected} " +
                    "wvUrl=${wvUrl.get()} d1=$d1 d2=$d2 style=${styleTxt.get()} " +
                    // TEMP-DIAGNOSTIC
                    "reprobe=$reprobe customEnabled=${AdblockManager.listEnabled("custom")} " +
                    "preset=${app.storage.getSetting("filter_preset")} " +
                    "src=${AdblockManager.engineSource} en=${AdblockManager.adblockEnabled})",
                blocked > 0,
            )
            assertTrue(".ad-banner not hidden, display=$d1", d1.contains("none"))
            assertTrue(
                ".ad-banner-dyn (added later) not hidden, display=$d2 style=${styleTxt.get()}",
                d2.contains("none"),
            )
        } finally {
            manager.events = realEvents
            instrumentation.runOnMainSync {
                runCatching { (activity.window.decorView as? ViewGroup)?.removeView(wvRef.get()) }
                runCatching { manager.destroy(tabId) }
            }
            runCatching { AdblockManager.applyPreset(app, "balanced") }
            server.close()
            activity.finish()
        }
    }
}
