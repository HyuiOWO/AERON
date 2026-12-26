package com.aeron.browser

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * Cold-start measurement for the v0.7.3 PR3 UI pass (item E): launch ->
 * browser UI composed (the selected tab's WebView attached under the
 * Compose hierarchy; a laid-out ComposeView is the fallback anchor).
 * Reports through instrumentation status as `PERF cold_start_ms=...`
 * (surfaced by the TEMP diagnostic dump into CI annotations); asserts
 * nothing about magnitude — a measuring instrument, not a gate.
 *
 * Uses the suite's proven launch pattern (startActivitySync + main-thread
 * hierarchy polls) because neither UiAutomator nor the Compose test rule
 * sees this app in the emulator instrumentation process (UiAutomator found
 * no nodes; the rule threw "no compose hierarchies" since this suite
 * launches the activity manually).
 */
@RunWith(AndroidJUnit4::class)
class PerfMeasureTest {
    @Test
    fun coldStartTiming() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        var line = "PERF cold_start_ms=-1 anchor=none"
        var activity: android.app.Activity? = null
        try {
            val startAt = SystemClock.elapsedRealtime()
            val intent =
                Intent(context, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
                    )
            activity = instrumentation.startActivitySync(intent)
            val act = activity
            val deadline = startAt + 60_000
            var webViewAt = -1L
            var composeAt = -1L
            while (SystemClock.elapsedRealtime() < deadline) {
                val now = SystemClock.elapsedRealtime()
                val found = AtomicReference<Probe>()
                instrumentation.runOnMainSync {
                    found.set(
                        Probe(
                            webView = findWebView(act!!.window.decorView) != null,
                            compose =
                            findComposeView(act!!.window.decorView)?.let {
                                it.isLaidOut && it.width > 0 && it.height > 0
                            } ?: false,
                        ),
                    )
                }
                val p = found.get() ?: Probe(false, false)
                if (p.webView && webViewAt < 0L) webViewAt = now
                if (p.compose && composeAt < 0L) composeAt = now
                if (webViewAt >= 0L) break
                Thread.sleep(100)
            }
            line =
                when {
                    webViewAt >= 0L ->
                        "PERF cold_start_ms=${webViewAt - startAt} anchor=webview"
                    composeAt >= 0L ->
                        "PERF cold_start_ms=${composeAt - startAt} anchor=compose"
                    else -> "PERF cold_start_ms=-1 anchor=none"
                }
        } catch (t: Throwable) {
            line = "PERF cold_start_ms=-1 anchor=error:${t.javaClass.simpleName}"
        } finally {
            try {
                activity?.finish()
            } catch (t: Throwable) {
                // The instrument must never fail the suite.
            }
        }
        perf(line)
    }

    private data class Probe(val webView: Boolean, val compose: Boolean)

    private fun findComposeView(root: View): ComposeView? {
        if (root is ComposeView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findComposeView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findWebView(root: View): WebView? {
        if (root is WebView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findWebView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    // Report one measurement through instrumentation status (shows up in
    // the am-instrument output the TEMP dump scans; plain println from the
    // app process is swallowed).
    private fun perf(line: String) {
        val bundle = android.os.Bundle()
        bundle.putString("PERF", line)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, bundle)
        println(line)
    }
}
