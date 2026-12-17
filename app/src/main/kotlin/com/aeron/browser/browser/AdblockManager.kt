package com.aeron.browser.browser

import android.content.Context
import android.util.Log
import com.aeron.browser.data.settings.SettingsDataStore
import com.aeron.browser.util.UrlUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import uniffi.aeron_core.AdblockEngine

/**
 * Kotlin-side façade over the Rust ad-blocking core ([AdblockEngine] generated
 * by UniFFI from `core/`). A single engine instance is shared by every tab.
 *
 * If the native library failed to load (e.g. an unsupported ABI) every check
 * degrades to "allow" so the browser stays usable — we never pretend to block.
 */
object AdblockManager {
    private const val TAG = "AdblockManager"

    @Volatile
    var adblockEnabled: Boolean = true
        private set

    @Volatile
    private var engine: AdblockEngine? = null

    @Volatile
    var lastError: String? = null
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun isReady(): Boolean = engine != null

    /** Build the engine from the bundled list + any downloaded custom list. */
    fun init(context: Context) {
        scope.launch {
            try {
                val rules = loadRules(context)
                engine = AdblockEngine(rules)
                // Re-apply the persisted whitelist.
                SettingsDataStore(context).whitelist.first().forEach { engine?.addToWhitelist(it) }
                lastError = null
                Log.i(TAG, "Adblock engine ready with ${rules.size} rules")
            } catch (e: Throwable) {
                lastError = e.message
                Log.e(TAG, "Failed to initialise adblock engine", e)
            }
        }
    }

    /** Rebuild the engine (e.g. after a list update) on a background thread. */
    fun reload(context: Context) {
        scope.launch {
            try {
                val rules = loadRules(context)
                engine = AdblockEngine(rules)
                SettingsDataStore(context).whitelist.first().forEach { engine?.addToWhitelist(it) }
                lastError = null
            } catch (e: Throwable) {
                lastError = e.message
            }
        }
    }

    private fun loadRules(context: Context): List<String> {
        val rules = mutableListOf<String>()
        runCatching {
            context.assets.open("filters/easylist_base.txt").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val t = line.trim()
                    if (t.isNotEmpty() && !t.startsWith("!")) rules += t
                }
            }
        }
        val custom = java.io.File(context.filesDir, "filter_list_custom.txt")
        if (custom.exists()) {
            runCatching {
                custom.readLines().forEach { line ->
                    val t = line.trim()
                    if (t.isNotEmpty() && !t.startsWith("!")) rules += t
                }
            }
        }
        return rules
    }

    /**
     * Decide whether a network request should be blocked.
     * [requestType] uses adblock-rust vocabulary ("document", "script",
     * "image", "stylesheet", "font", "media", "xmlhttprequest", "other", ...).
     */
    fun shouldBlock(url: String, sourceUrl: String, requestType: String): Boolean {
        if (!adblockEnabled) return false
        val eng = engine ?: return false
        return try {
            eng.checkNetwork(url, sourceUrl, requestType).matched
        } catch (e: Throwable) {
            Log.w(TAG, "check failed: ${e.message}")
            false
        }
    }

    fun blockedCount(): Long = runCatching { engine?.blockedCount() ?: 0 }.getOrDefault(0)

    fun addWhitelist(domain: String) {
        UrlUtils.hostOf(domain)?.let { engine?.addToWhitelist(it) }
    }

    fun removeWhitelist(domain: String) {
        UrlUtils.hostOf(domain)?.let { engine?.removeFromWhitelist(it) }
    }

    fun isWhitelisted(domain: String): Boolean =
        UrlUtils.hostOf(domain)?.let { engine?.isWhitelisted(it) } ?: false

    fun resetStats() {
        runCatching { engine?.resetStats() }
    }

    fun setEnabled(enabled: Boolean) {
        adblockEnabled = enabled
    }
}
