package com.aeron.browser.browser

import android.app.Application
import android.util.Log
import uniffi.aeron_core.AdblockEngine
import uniffi.aeron_core.hostOf
import java.io.File
import java.net.URL

/**
 * Android-side façade over the Rust [AdblockEngine]. All matching, rule
 * validation, cache-freshness decisions and per-page blocked counting live in
 * Rust; this object only performs the one platform task Rust cannot (download
 * the filter list to a cache file via the JVM's URL stack) and then forwards to
 * Rust. Kotlin callers use [shouldBlock] for the blocking decision and
 * [blockedCount]/[blockedCountFor] for the displayed counter — nothing else.
 */
object AdblockManager {

    private const val TAG = "AdblockManager"
    private const val DEFAULT_FILTER_LIST =
        "https://raw.githubusercontent.com/easylist/easylist/master/easylist/easylist.txt"
    // Re-download the cached list at most once per day (Rust decides via needsUpdate).
    private const val MAX_AGE_SECS = 24L * 3600

    @Volatile private var _enabled = true
    @Volatile private var _ready = false
    @Volatile private var _engine: AdblockEngine? = null

    fun isEnabled(): Boolean = _enabled
    val adblockEnabled: Boolean get() = _enabled
    fun isReady(): Boolean = _ready

    /** Flip the live enable switch (also persisted via Storage in the VM). */
    fun setEnabled(value: Boolean) { _enabled = value }

    /** Default filter-list cache file on disk. */
    private fun defaultListFile(app: Application): File =
        File(app.filesDir, "filter_list.txt")

    /** Optional user-provided filter-list cache file on disk. */
    private fun customListFile(app: Application): File =
        File(app.filesDir, "filter_list_custom.txt")

    /** Download (if stale) + rebuild the engine from the cache file. Safe to call twice. */
    fun initFilterList(app: Application) {
        if (_engine == null) _engine = AdblockEngine(emptyList())
        val file = defaultListFile(app)
        if (_engine!!.needsUpdate(file.absolutePath, MAX_AGE_SECS)) {
            try {
                URL(DEFAULT_FILTER_LIST).readText().let { file.writeText(it) }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to download default filter list", e)
            }
        }
        _ready = _engine!!.reloadFromFile(file.absolutePath)
    }

    /** Force a re-download and rebuild (e.g. user tapped "update lists"). */
    fun reload(app: Application) {
        val file = defaultListFile(app)
        try {
            URL(DEFAULT_FILTER_LIST).readText().let { file.writeText(it) }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to download default filter list", e)
        }
        _ready = _engine?.reloadFromFile(file.absolutePath) ?: false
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
     * Overload matching the legacy 3-argument call from [com.aeron.browser.browser.TabWebViewManager]:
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

    /** Total blocked requests across all pages (for the settings screen). */
    fun blockedCount(): Long = _engine?.blockedCount() ?: 0L

    /** Blocked requests for a single page, keyed by its source host. */
    fun blockedCountFor(host: String): Long = _engine?.blockedCountFor(host) ?: 0L

    fun resetStats() { _engine?.resetStats() }

    /** Convenience for the app module to access the engine directly if needed. */
    fun engine(): AdblockEngine? = _engine
}
