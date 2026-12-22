package com.aeron.browser

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented cold-start regression test (v0.5.7 hotfix for the v0.5.6
 * launch crash in AERONApplication.onCreate).
 *
 * Launches [MainActivity] on a real (emulator) device, which runs the full
 * Application.onCreate chain — CrashReporter install, Rust Storage open,
 * session migration, adblock init — then touches the `lateinit` singletons
 * (touching an unset one throws) and waits for first composition /
 * BrowserViewModel init. Any startup exception fails the test process.
 *
 * Runs in CI on the API 34 emulator in .github/workflows/smoke-test.yml
 * (the debug APK ships the x86_64 ABI precisely so the native core loads
 * there). It does NOT run on the host JVM.
 */
@RunWith(AndroidJUnit4::class)
class StartupSmokeTest {

    @Test
    fun mainActivityColdStartsWithoutCrashing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val app = activity.application as AERONApplication
                assertNotNull("storage must be initialized", app.storage)
                assertNotNull("tabManager must be initialized", app.tabManager)
                assertNotNull("session store must be initialized", app.session)
            }
            // Allow first composition + BrowserViewModel init (session restore
            // on IO) to settle; a crash there kills the test process = failure.
            Thread.sleep(2_000)
        }
    }
}
