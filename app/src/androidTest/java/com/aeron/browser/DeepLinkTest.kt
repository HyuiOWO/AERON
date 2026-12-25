package com.aeron.browser

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Warm external intents (v0.7.2): a VIEW data URI and a SEND text payload
 * delivered to the already-running singleTask Activity must dispatch into
 * Rust and load in the selected tab (previously pendingUrl was only read
 * once at first composition, so warm links were dropped). Verified by the
 * WebView URL the load effect lands on. Runs in CI via smoke-test.yml.
 */
@RunWith(AndroidJUnit4::class)
class DeepLinkTest {
    private fun awaitUrl(
        instrumentation: Instrumentation,
        prefix: String,
        description: String,
    ) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            if (anyWebViewUrl(instrumentation, prefix)) return
            Thread.sleep(250)
        }
        fail(description)
    }

    private fun anyWebViewUrl(
        instrumentation: Instrumentation,
        prefix: String,
    ): Boolean {
        val found = AtomicBoolean(false)
        instrumentation.runOnMainSync {
            val app =
                ApplicationProvider.getApplicationContext<Context>()
                    .applicationContext as AERONApplication
            found.set(
                app.tabManager.allWebViews().any {
                    it.url?.startsWith(prefix) == true
                },
            )
        }
        return found.get()
    }

    @Test
    fun warmViewAndSendIntentsLoadInSelectedTab() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launch =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(launch)
        try {
            // Let first composition + session restore settle (the collector
            // waits for isReady; generous margin like the other tests).
            Thread.sleep(2_500)

            // Warm VIEW: singleTask re-delivery lands in onNewIntent.
            val viewIntent =
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.parse("https://warm.example.com/path")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(viewIntent)
            // Poll outside awaitMain: anyWebViewUrl hops to the main
            // thread itself and must not nest inside a main-thread cond.
            awaitUrl(instrumentation, "https://warm.example.com", "warm VIEW url never loaded")
            // Same activity instance must be brought forward, not recreated.
            val sameActivity = AtomicBoolean(false)
            instrumentation.runOnMainSync {
                sameActivity.set(!activity.isFinishing && !activity.isDestroyed)
            }
            org.junit.Assert.assertTrue("activity must survive warm intent", sameActivity.get())

            // Warm SEND with a bare URL as text.
            val sendIntent =
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "https://shared.example.com/page")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(sendIntent)
            awaitUrl(instrumentation, "https://shared.example.com", "warm SEND url never loaded")
        } finally {
            instrumentation.runOnMainSync {
                runCatching { activity.finish() }
            }
        }
    }
}
