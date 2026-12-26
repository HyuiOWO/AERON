package com.aeron.browser

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start measurement for the v0.7.3 PR3 UI pass (item E): activity
 * start -> browser UI interactive (bottom bar composed). The result
 * reports through instrumentation status as `PERF cold_start_ms=...`
 * (surfaced by the TEMP diagnostic dump into CI annotations); it asserts
 * nothing about magnitude — a measuring instrument, not a gate.
 *
 * Observation channel: UiAutomator semantics. The neo is the bottom-bar
 * overflow-menu button (contentDescription = R.string.menu, a bare icon
 * button) or, on the start page, the address hint text — both only exist
 * once BrowserScreen is composed.
 */
@RunWith(AndroidJUnit4::class)
class PerfMeasureTest {
    @Test
    fun coldStartTiming() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val device = UiDevice.getInstance(instrumentation)
        val menuDesc = context.getString(R.string.menu)
        val hintText = context.getString(R.string.address_hint)
        val startAt = SystemClock.elapsedRealtime()
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val deadline = startAt + 15_000
        var homeAt = -1L
        while (SystemClock.elapsedRealtime() < deadline) {
            val interactive =
                device.findObject(By.desc(menuDesc)) != null ||
                    device.findObject(By.text(hintText)) != null
            if (interactive) {
                homeAt = SystemClock.elapsedRealtime()
                break
            }
            Thread.sleep(100)
        }
        perf("PERF cold_start_ms=${if (homeAt < 0L) -1L else homeAt - startAt}")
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
