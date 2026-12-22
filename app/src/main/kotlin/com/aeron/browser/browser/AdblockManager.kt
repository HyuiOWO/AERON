package com.aeron.browser.browser

import android.app.Application
import android.util.Log
import uniffi.aeron_core.AdblockEngine
import java.io.File
import java.net.URL

// Facade over the Rust AdblockEngine: matching, cache-freshness, per-host
// counting and the whitelist live in Rust; only the Android HTTP download and
// the WebView intercept bridge remain on the Kotlin side.
object AdblockManager {
    private const val TAG = "AdblockManager"
    private const val DEFAULT_LIST =
        "https://raw.githubusercontent.com/easylist/easylist/master/easylist/easylist.txt"
    private const val MAX_AGE_SECS = 86400L

    @Volatile private var enabled = true
    @Volatile private var ready = false
    @Volatile private var engine: AdblockEngine? = null

    val adblockEnabled get() = enabled
    fun isReady() = ready
    fun setEnabled(v: Boolean) { enabled = v }

    fun initFilterList(app: Application) {
        if (engine == null) engine = AdblockEngine(emptyList())
        val file = File(app.filesDir, "filter_list.txt")
        if (engine!!.needsUpdate(file.absolutePath, MAX_AGE_SECS)) download(DEFAULT_LIST, file)
        ready = engine!!.reloadFromFile(file.absolutePath)
    }

    fun reload(app: Application) {
        val file = File(app.filesDir, "filter_list.txt")
        download(DEFAULT_LIST, file)
        ready = engine?.reloadFromFile(file.absolutePath) ?: false
    }

    private fun download(url: String, file: File) {
        try { file.writeText(URL(url).readText()) }
        catch (e: Throwable) { Log.e(TAG, "download failed", e) }
    }

    // The bridge: WebView shouldInterceptRequest -> Rust checkNetwork.
    fun shouldBlock(requestUrl: String, sourceUrl: String = "", type: String = "other"): Boolean {
        if (!enabled || !ready) return false
        return try { engine?.checkNetwork(requestUrl, sourceUrl, type)?.matched ?: false }
        catch (e: Throwable) { Log.e(TAG, "shouldBlock", e); false }
    }

    fun addWhitelist(h: String) = engine?.addToWhitelist(h)
    fun removeWhitelist(h: String) = engine?.removeFromWhitelist(h)
    fun blockedCount() = engine?.blockedCount() ?: 0L
    fun resetStats() = engine?.resetStats()
}
