package com.aeron.browser

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Performance measurements for the v0.7.3 PR3 UI pass (item E): cold start
 * (activity start -> browser UI interactive) and Tabs-open (bottom-bar tabs
 * button -> Tabs screen title). Results report through instrumentation
 * status as `PERF ...` lines (surfaced by the TEMP diagnostic dump into CI
 * annotations); they assert nothing about magnitude — this is a measuring
 * instrument, not a gate, so slow emulator boots cannot flake the suite.
 * Compose has no per-node AndroidViews, so UiAutomator semantics are the
 * observation channel.
 */
@RunWith(AndroidJUnit4::class)
class PerfMeasureTest {
    @Test
    fun coldStartAndTabsOpenTimings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val startAt = SystemClock.elapsedRealtime()
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val device = UiDevice.getInstance(instrumentation)
        val tabsDesc = context.getString(R.string.tabs)
        // Cold start: until the bottom-bar tabs button exists (browser UI
        // composed, session restored, first frame interactive).
        val homeDeadline = startAt + 15_000
        var homeAt = -1L
        while (SystemClock.elapsedRealtime() < homeDeadline) {
            if (device.findObject(By.desc(tabsDesc)) != null) {
                homeAt = SystemClock.elapsedRealtime()
                break
            }
            Thread.sleep(100)
        }
        perf("PERF cold_start_ms=${if (homeAt < 0L) -1L else homeAt - startAt}")
        if (homeAt < 0L) {
            activity.finish()
            return
        }
        // Tabs open: tap the tabs button, wait for the "Tabs · N" title.
        val button = device.wait(Until.findObject(By.desc(tabsDesc)), 10_000)
        if (button == null) {
            perf("PERF tabs_open_ms=-2 (tabs button not found)")
            activity.finish()
            return
        }
        val tapAt = SystemClock.elapsedRealtime()
        button.click()
        val titleDeadline = tapAt + 10_000
        var tabsAt = -1L
        val titlePattern = Regex(".*·\\s*\\d+.*")
        while (SystemClock.elapsedRealtime() < titleDeadline) {
            val obj =
                device.findObjects(By.textContains("·")).firstOrNull {
                    titlePattern.matches(it.text ?: "")
                }
            if (obj != null) {
                tabsAt = SystemClock.elapsedRealtime()
                break
            }
            Thread.sleep(100)
        }
        perf("PERF tabs_open_ms=${if (tabsAt < 0L) -1L else tabsAt - tapAt}")
        activity.finish()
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
