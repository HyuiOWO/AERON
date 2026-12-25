package com.aeron.browser

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aeron.browser.browser.TabWebViewManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.TabState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Web-feature surfaces (v0.7.2 PR4) on a real Activity: per-site permission
 * prompts route through the client events and answer the WebView request;
 * the file chooser without a hosting Activity cancels its callback instead
 * of leaking the page. The picker happy path and JS dialogs need the
 * system UI / a human, so they stay on the device checklist.
 */
@RunWith(AndroidJUnit4::class)
class WebFeaturesTest {
    private class PermissionEvents(var decisionValue: String = "ask", var promptAnswer: Boolean = true) :
        TabWebViewManager.BrowserEvents {
        @Volatile var promptCount = 0

        @Volatile var lastOrigin: String? = null

        @Volatile var lastResources: List<String>? = null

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

        override fun permissionDecision(origin: String, resource: String): String = decisionValue

        override fun onPermissionPrompt(origin: String, resources: List<String>, answer: (Boolean, Boolean) -> Unit) {
            promptCount++
            lastOrigin = origin
            lastResources = resources
            answer(promptAnswer, false)
        }
    }

    private class FakePermissionRequest(private val originUri: Uri, private val resArray: Array<String>) :
        PermissionRequest() {
        @Volatile var granted: Array<String>? = null

        @Volatile var denied = false

        override fun getOrigin(): Uri = originUri

        override fun getResources(): Array<String> = resArray

        override fun grant(resources: Array<String>?) {
            granted = resources
        }

        override fun deny() {
            denied = true
        }
    }

    private class FakeFileCallback : ValueCallback<Array<Uri>> {
        @Volatile var called = false

        @Volatile var value: Array<Uri>? = null

        override fun onReceiveValue(v: Array<Uri>?) {
            called = true
            value = v
        }
    }

    private class FakeChooserParams : WebChromeClient.FileChooserParams() {
        override fun getAcceptTypes(): Array<String> = arrayOf("*/*")

        override fun getMode(): Int = WebChromeClient.FileChooserParams.MODE_OPEN

        override fun getTitle(): CharSequence? = null

        override fun getFilenameHint(): String? = null

        override fun createIntent(): Intent = Intent(Intent.ACTION_GET_CONTENT)

        override fun isCaptureEnabled(): Boolean = false
    }

    private fun awaitMain(instrumentation: Instrumentation, description: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val ok = AtomicBoolean(false)
            instrumentation.runOnMainSync { ok.set(cond()) }
            if (ok.get()) return
            Thread.sleep(200)
        }
        fail(description)
    }

    private fun fakeTab(id: String) = TabState(
        id = id,
        url = "",
        title = "",
        isIncognito = false,
        onHome = false,
        pinned = false,
        groupId = "",
        thumbKey = "",
        lastActiveMs = 0,
    )

    private fun loadFakeWebView(
        instrumentation: Instrumentation,
        activity: Activity,
        manager: TabWebViewManager,
        tabId: String,
    ): WebView {
        val wvRef = AtomicReference<WebView>()
        val dataUrl =
            "data:text/html;base64," +
                Base64.encodeToString(
                    "<!doctype html><html><body>web features</body></html>"
                        .toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP,
                )
        instrumentation.runOnMainSync {
            val wv = manager.getOrCreate(fakeTab(tabId))
            wvRef.set(wv)
            (activity.window.decorView as? ViewGroup)?.addView(
                wv,
                ViewGroup.LayoutParams(1, 1),
            )
            manager.load(fakeTab(tabId), dataUrl)
        }
        awaitMain(instrumentation, "test page never attached") {
            wvRef.get().isAttachedToWindow
        }
        return wvRef.get()
    }

    private fun setup(
        instrumentation: Instrumentation,
        events: PermissionEvents,
        tabId: String,
    ): Triple<Activity, TabWebViewManager, WebView> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val manager = (activity.application as AERONApplication).tabManager
        Thread.sleep(1_000) // let first composition wire the real VM events
        manager.events = events
        val wv = loadFakeWebView(instrumentation, activity, manager, tabId)
        return Triple(activity, manager, wv)
    }

    private fun teardown(
        instrumentation: Instrumentation,
        activity: Activity,
        manager: TabWebViewManager,
        realEvents: TabWebViewManager.BrowserEvents?,
        tabId: String,
    ) {
        manager.events = realEvents
        instrumentation.runOnMainSync { manager.destroy(tabId) }
    }

    @Test
    fun permissionAskPromptAllowGrants() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val events = PermissionEvents(decisionValue = "ask", promptAnswer = true)
        val tabId = "webfeat-perm-allow"
        val (activity, manager, wv) = setup(instrumentation, events, tabId)
        val realEvents = manager.events
        try {
            val fake =
                FakePermissionRequest(
                    Uri.parse("https://a.test"),
                    arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE),
                )
            instrumentation.runOnMainSync {
                wv.webChromeClient?.onPermissionRequest(fake)
            }
            awaitMain(instrumentation, "permission request never granted") {
                fake.granted != null
            }
            assertEquals(1, events.promptCount)
            assertEquals("https://a.test", events.lastOrigin)
            assertEquals(listOf("camera"), events.lastResources)
            assertTrue(fake.granted!!.contentEquals(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)))
            assertEquals(false, fake.denied)
        } finally {
            teardown(instrumentation, activity, manager, realEvents, tabId)
        }
    }

    @Test
    fun permissionStoredDenySkipsPrompt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val events = PermissionEvents(decisionValue = "deny", promptAnswer = true)
        val tabId = "webfeat-perm-deny"
        val (activity, manager, wv) = setup(instrumentation, events, tabId)
        val realEvents = manager.events
        try {
            val fake =
                FakePermissionRequest(
                    Uri.parse("https://a.test"),
                    arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE),
                )
            instrumentation.runOnMainSync {
                wv.webChromeClient?.onPermissionRequest(fake)
            }
            awaitMain(instrumentation, "permission request never denied") {
                fake.denied
            }
            assertEquals(0, events.promptCount)
            assertNull(fake.granted)
        } finally {
            teardown(instrumentation, activity, manager, realEvents, tabId)
        }
    }

    @Test
    fun permissionPromptBlockDenies() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val events = PermissionEvents(decisionValue = "ask", promptAnswer = false)
        val tabId = "webfeat-perm-block"
        val (activity, manager, wv) = setup(instrumentation, events, tabId)
        val realEvents = manager.events
        try {
            val fake =
                FakePermissionRequest(
                    Uri.parse("https://a.test:8443"),
                    arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE),
                )
            instrumentation.runOnMainSync {
                wv.webChromeClient?.onPermissionRequest(fake)
            }
            awaitMain(instrumentation, "blocked request never denied") {
                fake.denied
            }
            // Origin canonicalization keeps the non-default port.
            assertEquals("https://a.test:8443", events.lastOrigin)
        } finally {
            teardown(instrumentation, activity, manager, realEvents, tabId)
        }
    }

    @Test
    fun fileChooserWithoutActivityCancels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val events = PermissionEvents()
        val tabId = "webfeat-filechooser"
        val (activity, manager, wv) = setup(instrumentation, events, tabId)
        val realEvents = manager.events
        val prevActivity = AtomicReference<Activity?>(null)
        try {
            instrumentation.runOnMainSync {
                prevActivity.set(manager.activityRef)
                manager.activityRef = null
            }
            val callback = FakeFileCallback()
            instrumentation.runOnMainSync {
                wv.webChromeClient?.onShowFileChooser(wv, callback, FakeChooserParams())
            }
            awaitMain(instrumentation, "file callback never answered") {
                callback.called
            }
            assertNull(callback.value)
        } finally {
            instrumentation.runOnMainSync { manager.activityRef = prevActivity.get() }
            teardown(instrumentation, activity, manager, realEvents, tabId)
        }
    }
}
