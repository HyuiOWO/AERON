package com.aeron.browser.browser

import android.app.Application
import android.util.Log
import com.aeron.browser.AERONApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import uniffi.aeron_core.AdblockEngine
import uniffi.aeron_core.hostOf

/**
 * Android-side façade over the Rust [AdblockEngine]. Acts as a singleton object
 * factory, mirroring the pattern the old `engine` global used. All matching and
 * statistics live in Rust; this class only manages the filter-list download,
 * the live enable switch, and the in-memory session whitelist.
 */
object AdblockManager {

    private const val TAG = "AdblockManager"
    private const val DEFAULT_FILTER_LIST =
        "https://raw.githubusercontent.com/easylist/easylist/master/easylist/easylist.txt"

    @Volatile private var _enabled = true
    @Volatile private var _ready = false
    @Volatile private var _engine: AdblockEngine? = null

    fun isEnabled(): Boolean = _enabled
    val adblockEnabled: Boolean get() = _enabled
    fun isReady(): Boolean = _ready

    /** Flip the live enable switch (also persisted via Storage in the VM). */
    fun setEnabled(value: Boolean) { _enabled = value }

    /** Default filter-list file on disk. */
    private fun defaultListFile(app: Application): File =
        File(app.filesDir, "filter_list.txt")

    /** Optional user-provided filter-list file on disk. */
    private fun customListFile(app: Application): File =
        File(app.filesDir, "filter_list_custom.txt")

    /** Download the default list once and build the engine. Safe to call twice. */
    fun initFilterList(app: Application) {
        val file = defaultListFile(app)
        if (!file.exists()) {
            try {
                URL(DEFAULT_FILTER_LIST).readText().let { file.writeText(it) }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to download default filter list", e)
            }
        }
        rebuild(file)
    }

    /** Rebuild the engine from the on-disk list files (default + custom). */
    fun reload(app: Application) {
        val file = defaultListFile(app)
        rebuild(file)
    }

    private fun rebuild(file: File) {
        if (!file.exists()) { _ready = false; return }
        try {
            val rules = file.readText().lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("!") }
                .toList()
            _engine = AdblockEngine(rules)
            _ready = true
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to build adblock engine", e)
            _ready = false
        }
    }

    /** Add the session whitelist rule so this host is never blocked. */
    fun addWhitelist(host: String) {
        hostOf(host)?.let { _engine?.addToWhitelist(it) }
    }

    fun removeWhitelist(host: String) {
        hostOf(host)?.let { _engine?.removeFromWhitelist(it) }
    }

    /**
     * Decide whether to block a request. Returns false when ad blocking is
     * disabled or the engine is not ready (caller should then allow the
     * request). Runs the Rust match on the caller's thread (cheap).
     */
    fun shouldBlock(requestUrl: String): Boolean =
        shouldBlock(requestUrl, "", "other")

    /**
     * Overload matching the legacy 3-argument call from [TabWebViewManager]:
     * `shouldBlock(url, source, type)`. The Rust engine matches on a single URL
     * (WebView does not reliably expose the initiator or resource type), so
     * [sourceUrl] and [resourceType] are accepted for API compatibility but the
     * decision uses [requestUrl] only.
     */
    fun shouldBlock(requestUrl: String, sourceUrl: String, resourceType: String): Boolean {
        if (!_enabled || !_ready) return false
        return try {
            _engine?.checkNetwork(requestUrl, sourceUrl, resourceType)?.matched ?: false
        } catch (e: Throwable) {
            Log.e(TAG, "shouldBlock error", e)
            false
        }
    }

    fun blockedCount(): Long = _engine?.blockedCount() ?: 0L
    fun resetStats() { _engine?.resetStats() }

    /** Convenience for the app module to access the engine directly if needed. */
    fun engine(): AdblockEngine? = _engine
}
