package com.aeron.browser

import android.app.Application
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.DownloadCoordinator
import com.aeron.browser.browser.TabWebViewManager
import com.aeron.browser.util.CrashReporter

class AERONApplication : Application() {

    lateinit var tabManager: TabWebViewManager
        private set

    override fun onCreate() {
        super.onCreate()
        tabManager = TabWebViewManager(this)
        AdblockManager.init(this)
        CrashReporter.install(this)
    }

    /** Called by a WebView's DownloadListener. */
    fun onDownloadRequested(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        DownloadCoordinator.onDownloadRequested(this, url, userAgent, contentDisposition, mimeType)
    }
}
