package com.aeron.browser

import android.app.Application
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.DownloadUtil
import com.aeron.browser.browser.TabWebViewManager

class AERONApplication : Application() {

    lateinit var tabManager: TabWebViewManager
        private set

    override fun onCreate() {
        super.onCreate()
        tabManager = TabWebViewManager(this)
        AdblockManager.init(this)
    }

    /** Called by a WebView's DownloadListener. */
    fun onDownloadRequested(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        DownloadUtil.enqueue(this, url, userAgent, contentDisposition, mimeType)
    }
}
