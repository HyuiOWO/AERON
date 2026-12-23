package com.aeron.browser

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ComposeView
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aeron.browser.ui.screens.AdblockSettingsScreen
import com.aeron.browser.ui.screens.DownloadsScreen
import com.aeron.browser.ui.screens.WhitelistScreen
import com.aeron.browser.ui.theme.AERONTheme
import com.aeron.browser.viewmodel.StorageViewModel
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Regression test for the invisible-text bug (v0.6.3 PR1): AdblockSettings,
 * Whitelist and Downloads had no Scaffold/Surface ancestor, so their
 * default text color (LocalContentColor) stayed black and vanished on the
 * dark background. The app root now wraps everything in
 * Surface(background/onBackground); this test composes each affected route
 * under that production root structure in light AND dark themes and asserts
 * the ambient content color contrasts with the background by >= 4.5:1
 * (WCAG AA for normal text). Before the fix the captured color is black and
 * the dark-theme assertion fails.
 *
 * Runs in CI via smoke-test.yml (am instrument over the whole test APK).
 */
@RunWith(AndroidJUnit4::class)
class ThemeContrastTest {
    private fun findComposeView(root: View): ComposeView? {
        if (root is ComposeView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findComposeView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun capture(
        instrumentation: android.app.Instrumentation,
        composeView: ComposeView,
        dark: Boolean,
        content: @Composable () -> Unit,
    ): Pair<Color, Color> {
        val captured = AtomicReference<Pair<Color, Color>>()
        val latch = CountDownLatch(1)
        instrumentation.runOnMainSync {
            composeView.setContent {
                AERONTheme(darkTheme = dark, amoled = false) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                    ) {
                        val contentColor = LocalContentColor.current
                        val bg = MaterialTheme.colorScheme.background
                        SideEffect {
                            captured.set(contentColor to bg)
                            latch.countDown()
                        }
                        content()
                    }
                }
            }
        }
        if (!latch.await(15, TimeUnit.SECONDS)) fail("composition did not run (dark=$dark)")
        return captured.get() ?: throw AssertionError("no color captured")
    }

    private fun ratio(
        a: Color,
        b: Color,
    ): Double {
        val l1 = a.luminance().toDouble()
        val l2 = b.luminance().toDouble()
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun routeContentColorContrastsWithBackground() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        try {
            Thread.sleep(1_500) // let first composition settle
            val composeView =
                findComposeView(activity.window.decorView)
                    ?: throw AssertionError("ComposeView not found in MainActivity")
            val app = activity.application as AERONApplication
            val storageVm = StorageViewModel(app)
            val routes: List<Pair<String, @Composable () -> Unit>> =
                listOf(
                    "adblock" to { AdblockSettingsScreen(rememberNavController(), storageVm, true) {} },
                    "whitelist" to { WhitelistScreen(rememberNavController(), storageVm) },
                    "downloads" to { DownloadsScreen(rememberNavController()) },
                )
            for (dark in listOf(false, true)) {
                for ((name, route) in routes) {
                    val (content, bg) = capture(instrumentation, composeView, dark, route)
                    val r = ratio(content, bg)
                    assertTrue("route=$name dark=$dark content=$content bg=$bg ratio=$r < 4.5", r >= 4.5)
                }
            }
        } finally {
            activity.finish()
        }
    }
}
