package com.aeron.browser

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented cold-start regression test (v0.5.7 hotfix for the v0.5.6
 * launch crash in AERONApplication.onCreate).
 *
 * Launches [MainActivity] on a real (emulator) device via instrumentation,
 * which runs the full Application.onCreate chain — CrashReporter install,
 * Rust Storage open, adblock init — then touches the
 * `lateinit` singletons (touching an unset one throws) and waits for first
 * composition / BrowserViewModel init. Any startup exception fails the test.
 *
 * Runs in CI on the API 34 emulator in .github/workflows/smoke-test.yml
 * (the debug APK ships the x86_64 ABI precisely so the native core loads
 * there). It does NOT run on the host JVM.
 */
@RunWith(AndroidJUnit4::class)
class StartupSmokeTest {
    @Test
    fun mainActivityColdStartsWithoutCrashing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = InstrumentationRegistry.getInstrumentation().startActivitySync(intent)
        val app = activity.application as AERONApplication
        assertNotNull("storage must be initialized", app.storage)
        assertNotNull("tabManager must be initialized", app.tabManager)
        // v0.5.8: AERONApplication.session (SessionDataStore) was removed;
        // session persistence is owned by BrowserViewModel (plain file). Its
        // init is exercised by first composition below.
        // Allow first composition + BrowserViewModel init (session restore on
        // IO) to settle; a crash on that path kills the test process = failure.
        Thread.sleep(2_000)
        activity.finish()
    }
}
