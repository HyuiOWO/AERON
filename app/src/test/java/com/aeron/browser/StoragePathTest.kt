package com.aeron.browser

import android.app.Application
import com.aeron.browser.util.CrashReporter
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Plain Application so Robolectric never runs AERONApplication.onCreate,
 *  which would load the native Rust core (unavailable on the host JVM). These
 *  tests cover the pure-Android startup helpers the v0.5.6 crash lived in;
 *  full cold start is covered by the instrumented StartupSmokeTest on the
 *  emulator (.github/workflows/smoke-test.yml). */
class PlainTestApplication : Application()

/**
 * Regression tests for the v0.5.6 cold-start crash (hotfix v0.5.7):
 * `getDatabasePath("")` threw StringIndexOutOfBoundsException in
 * AERONApplication.onCreate before any UI appeared. [StorageManager.databaseDir]
 * is the single place that derives the DB directory now, and it must always
 * return a usable existing directory. Runs for real in CI via
 * `:app:testDebugUnitTest` (build-and-test.yml).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainTestApplication::class)
class StoragePathTest {

    @Test
    fun databaseDirIsUsableAndExists() {
        val context = RuntimeEnvironment.getApplication()
        val dir = StorageManager.databaseDir(context)
        assertTrue("dir must exist: $dir", dir.exists())
        assertTrue("dir must be a directory: $dir", dir.isDirectory)
        assertTrue("name must be non-empty: $dir", dir.name.isNotEmpty())
        assertTrue(
            "expected the databases dir, got: ${dir.absolutePath}",
            dir.absolutePath.contains("databases"),
        )
        assertTrue(File(dir, "aeron.db").absolutePath.endsWith("aeron.db"))
    }

    @Test
    fun crashReporterRecordAppendsNonFatalEntry() {
        val app = RuntimeEnvironment.getApplication()
        CrashReporter.record(app, "test-step", IllegalStateException("boom"))
        val log = File(app.filesDir, "aeron_crash.log")
        assertTrue("crash log must be written", log.exists())
        assertTrue(log.readText().contains("boom"))
    }

    @Test
    fun crashReporterInstallSurfacesPreviousLog() {
        // v0.5.8: the one-time DataStore session migration was deleted with
        // SessionMigration, so this test now guards the other pure-Android
        // startup helper: install() (first step of onCreate) must not throw
        // on a fresh install and must surface a pre-existing crash log.
        val app = RuntimeEnvironment.getApplication()
        CrashReporter.clear(app)
        CrashReporter.install(app)
        assertTrue("no crash recorded yet", CrashReporter.getLastCrash(app) == null)
        val marker = "--- non-fatal [prev-launch] --- marker-12345"
        File(app.filesDir, "aeron_crash.log").writeText(marker)
        CrashReporter.install(app)
        val surfaced = CrashReporter.getLastCrash(app)
        assertTrue("previous log must surface: $surfaced", surfaced?.contains("marker-12345") == true)
    }
}
