package com.aeron.browser.browser

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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

    // All filter-list disk/network work runs here (IO), never on the caller's
    // thread — initFilterList used to download on the main thread (v0.5.7).
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var enabled = true
    @Volatile private var ready = false
    @Volatile private var engine: AdblockEngine? = null

    val adblockEnabled get() = enabled
    fun isReady() = ready
    fun setEnabled(v: Boolean) { enabled = v }

    /**
     * Load the filter list in the background and return immediately: a
     * still-fresh cached list (< [MAX_AGE_SECS]) is parsed first and flips
     * [ready] as soon as the engine has rules; a stale/missing list is then
     * downloaded on IO and reloaded. [shouldBlock] stays permissive
     * (allow-all) until the engine is ready.
     */
    fun initFilterList(app: Application) {
        scope.launch {
            runCatching {
                val eng = engine ?: AdblockEngine(emptyList()).also { engine = it }
                val file = File(app.filesDir, "filter_list.txt")
                if (file.exists()) ready = eng.reloadFromFile(file.absolutePath)
                if (!file.exists() || eng.needsUpdate(file.absolutePath, MAX_AGE_SECS)) {
                    download(DEFAULT_LIST, file)
                    ready = eng.reloadFromFile(file.absolutePath)
                }
            }.onFailure { Log.e(TAG, "initFilterList failed", it) }
        }
    }

    /**
     * Blocking refresh — call ONLY from a background thread (AdblockViewModel
     * calls it on Dispatchers.IO). Cold start uses [initFilterList] instead.
     */
    fun reload(app: Application) {
        val file = File(app.filesDir, "filter_list.txt")
        download(DEFAULT_LIST, file)
        val eng = engine ?: AdblockEngine(emptyList()).also { engine = it }
        ready = eng.reloadFromFile(file.absolutePath)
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
