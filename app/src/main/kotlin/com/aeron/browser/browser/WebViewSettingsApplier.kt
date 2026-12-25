package com.aeron.browser.browser

import android.os.Handler
import android.webkit.WebSettings
import android.webkit.WebView
import java.util.concurrent.ConcurrentHashMap

// WebView settings block (extracted in v0.7.2 PR2): cache modes (Rust
// cache_mode_for decides, Kotlin maps to constants), the autoplay gate,
// desktop UA, and the connectivity callback that re-applies cache modes
// when the network comes and goes. Per-tab incognito/UA state lives here;
// the facade only creates WebViews.
class WebViewSettingsApplier(
    private val context: android.content.Context,
    private val mainHandler: Handler,
    private val webViews: ConcurrentHashMap<String, WebView>,
) {
    // Per-tab incognito flags + WebView cache policy (v0.6.2 PR3): the mode
    // string comes from Rust cache_mode_for(url, online, incognito,
    // allow_saved); Kotlin only maps it to WebSettings constants, on main.
    private val incognitoTabs = ConcurrentHashMap<String, Boolean>()

    // Desktop mode (v0.7.0): the platform UA captured before any override,
    // and the applied flag per tab. Rust decides per host (user_agent_for);
    // Kotlin only stores the platform string and applies the result.
    private val defaultUas = ConcurrentHashMap<String, String>()
    private val desktopTabs = ConcurrentHashMap<String, Boolean>()

    fun setIncognito(tabId: String, incognito: Boolean) {
        incognitoTabs[tabId] = incognito
    }

    // Drop per-tab state; returns whether the tab was incognito (the caller
    // wipes its cache/history before destroying the WebView).
    fun removeTab(tabId: String): Boolean {
        defaultUas.remove(tabId)
        desktopTabs.remove(tabId)
        return incognitoTabs.remove(tabId) == true
    }

    fun isSavedCopy(tabId: String): Boolean =
        !isOnline() && incognitoTabs[tabId] != true && CacheManager.allowSavedPages

    fun refreshCacheModes() {
        mainHandler.post {
            try {
                webViews.forEach { (id, wv) -> applyCacheMode(id, wv) }
            } catch (t: Throwable) {
                android.util.Log.e("WebViewSettingsApplier", "refreshCacheModes failed", t)
            }
        }
    }

    // Autoplay gate flip (v0.7.1 PR2): applies to every live WebView.
    fun applyAutoplayToAll(enabled: Boolean) {
        try {
            mainHandler.post {
                webViews.values.forEach { wv ->
                    runCatching {
                        wv.settings.mediaPlaybackRequiresUserGesture = !enabled
                    }
                }
            }
        } catch (t: Throwable) {
            android.util.Log.e("WebViewSettingsApplier", "applyAutoplayToAll failed", t)
        }
    }

    // Capture the platform UA at create time and apply a remembered
    // desktop choice before the first load (mirrors the old create path).
    fun prepareNewWebView(tabId: String, wv: WebView) {
        defaultUas[tabId] = wv.settings.userAgentString ?: ""
        if (desktopTabs[tabId] == true) {
            try {
                wv.settings.userAgentString =
                    uniffi.aeron_core.userAgentFor(defaultUas[tabId] ?: "", true)
            } catch (t: Throwable) {
                android.util.Log.e("WebViewSettingsApplier", "apply desktop UA at create failed", t)
            }
        }
    }

    private fun isOnline(): Boolean = try {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val net = cm?.activeNetwork
        val caps =
            if (net !=
                null
            ) {
                cm.getNetworkCapabilities(net)
            } else {
                null
            }
        ; caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) ==
            true
    } catch (t: Throwable) {
        true
    }

    fun applyCacheMode(id: String, wv: WebView) {
        try {
            val mode =
                try {
                    uniffi.aeron_core.cacheModeFor(
                        wv.url ?: "",
                        isOnline(),
                        incognitoTabs[id] == true,
                        CacheManager.allowSavedPages,
                    )
                } catch (
                    t: Throwable,
                ) {
                    "default"
                }
            ; wv.settings.cacheMode =
                when (mode) {
                    "no_cache" -> WebSettings.LOAD_NO_CACHE
                    "cache_else_network" -> WebSettings.LOAD_CACHE_ELSE_NETWORK
                    else -> WebSettings.LOAD_DEFAULT
                }
        } catch (
            t: Throwable,
        ) {
            android.util.Log.e("WebViewSettingsApplier", "applyCacheMode failed", t)
        }
    }

    init {
        try {
            context.getSystemService(android.net.ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(n: android.net.Network) {
                        refreshCacheModes()
                    }

                    override fun onLost(n: android.net.Network) {
                        refreshCacheModes()
                    }
                },
            )
        } catch (t: Throwable) {
            android.util.Log.e("WebViewSettingsApplier", "network callback failed", t)
        }
    }

    fun setDesktopMode(tabId: String, enabled: Boolean) {
        mainHandler.post {
            try {
                desktopTabs[tabId] = enabled
                val wv = webViews[tabId] ?: return@post
                val platformUa = defaultUas[tabId] ?: wv.settings.userAgentString ?: ""
                wv.settings.userAgentString = uniffi.aeron_core.userAgentFor(platformUa, enabled)
                wv.settings.useWideViewPort = true
                wv.settings.loadWithOverviewMode = true
            } catch (t: Throwable) {
                android.util.Log.e("WebViewSettingsApplier", "setDesktopMode failed", t)
            }
        }
    }
}
