package com.aeron.browser.browser

import android.app.Application
import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import uniffi.aeron_core.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// Adblock engine facade (v0.6.3 PR4: registry access lives in
// FilterListRegistry, downloads in FilterListDownloader). Rust owns the
// registry, presets, matching, cosmetic CSS and counters; Kotlin keeps the
// engine instance, rebuilds it from the downloaded files (on-disk engine
// cache first), and bridges WebView interception.
object AdblockManager {
    private const val TAG = "AdblockManager"
    private const val MAX_AGE_SECS = 86_400L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var storage: Storage? = null

    @Volatile private var enabled = true

    @Volatile private var ready = false

    @Volatile private var engine: AdblockEngine? = null

    @Volatile private var cosmeticOn = true

    @Volatile private var popupsOnCache = true

    @Volatile var engineSource = "unknown"

    @Volatile var engineLoadMs = 0L
    private val bypassUrls = ConcurrentHashMap.newKeySet<String>()
    val adblockEnabled get() = enabled

    fun isReady() = ready

    fun setEnabled(v: Boolean) {
        enabled = v
    }

    fun bypassPage(url: String) {
        bypassUrls.add(url)
    }

    fun bind(
        app: Application,
        st: Storage,
    ) {
        storage = st
        FilterListRegistry.storage = st
        FilterListDownloader.storage =
            st
        cosmeticOn = st.getSetting("cosmetic_enabled")?.toBooleanStrictOrNull() ?: true
        popupsOnCache =
            st.getSetting("popups_enabled")?.toBooleanStrictOrNull() ?: true
    }

    fun registry() = FilterListRegistry.registry()

    fun listEnabled(id: String) = FilterListRegistry.listEnabled(id)

    fun listStates(): List<FilterListUi> = FilterListRegistry.listStates()

    fun initFilterList(app: Application) {
        scope.launch {
            runCatching {
                if (storage ==
                    null
                ) {
                    bind(app, (app as com.aeron.browser.AERONApplication).storage)
                }
                ; if (storage?.getSetting("filter_preset") ==
                    null
                ) {
                    applyPreset(app, "balanced")
                }
                rebuildFromDisk(app)
                val missing =
                    FilterListRegistry.registry().filter {
                        FilterListRegistry.listEnabled(it.id) &&
                            !FilterListRegistry.file(app, it.id).exists()
                    }
                ; if (missing.isNotEmpty()) {
                    missing.forEach { FilterListDownloader.downloadInto(app, it.id, it.url) }
                    rebuildFromDisk(app)
                }
            }.onFailure { Log.e(TAG, "init failed", it) }
        }
    }

    fun rebuildFromDisk(app: Context) {
        val e =
            engine ?: AdblockEngine(emptyList()).also { engine = it }
        val st = storage
        e.setCosmeticEnabled(cosmeticOn)
        val files =
            FilterListRegistry
                .registry()
                .filter {
                    FilterListRegistry.listEnabled(it.id)
                }.map { FilterFile(it.id, FilterListRegistry.file(app, it.id).absolutePath) }
        val popupsOn = (
            storage?.getSetting("popups_enabled")?.toBooleanStrictOrNull()
                ?: true
        )
        val engineCache = File(app.cacheDir, "engine.cache")
        val warm =
            try {
                e.loadEngineCache(engineCache.absolutePath, files, popupsOn)
            } catch (
                t: Throwable,
            ) {
                false
            }
        val t0 = System.nanoTime()
        val r =
            if (warm) {
                Log.i(TAG, "engine cache hit (${files.size} list(s))")
                emptyList()
            } else {
                try {
                    e.reloadFromFiles(files, popupsOn)
                } catch (
                    t: Throwable,
                ) {
                    Log.e(TAG, "rebuild", t)
                    emptyList()
                }
            }
        ; if (!warm) runCatching { e.saveEngineCache(engineCache.absolutePath, files, popupsOn) }
        engineSource =
            if (warm) "cache" else "built"
        engineLoadMs = (System.nanoTime() - t0) / 1_000_000
        ready = true
        for (x in r) {
            st?.setSetting("filter_${x.id}_rules", x.rules.toString())
            st?.setSetting("filter_${x.id}_error", x.error)
        }
    }

    fun setListEnabled(
        app: Context,
        id: String,
        on: Boolean,
    ) {
        storage?.setSetting("filter_${id}_enabled", if (on) "1" else "0")
        storage?.setSetting("filter_preset", "custom")
        rebuildFromDisk(app)
    }

    fun applyPreset(
        app: Context,
        preset: String,
    ) {
        storage?.setSetting("filter_preset", preset)
        if (preset ==
            "balanced" ||
            preset == "strong"
        ) {
            val ids = FilterListRegistry.presetIds(preset)
            for (i in FilterListRegistry.registry()) {
                storage?.setSetting(
                    "filter_${i.id}_enabled",
                    if (i.id in
                        ids
                    ) {
                        "1"
                    } else {
                        "0"
                    },
                )
            }
        }
        rebuildFromDisk(app)
    }

    fun setCosmeticEnabled(v: Boolean) {
        cosmeticOn = v
        storage?.setSetting("cosmetic_enabled", v.toString())
        engine?.setCosmeticEnabled(v)
    }

    fun setTrackersEnabled(
        app: Context,
        v: Boolean,
    ) {
        storage?.setSetting("trackers_enabled", v.toString())
        rebuildFromDisk(app)
    }

    fun setPopupsEnabled(
        app: Context,
        v: Boolean,
    ) {
        popupsOnCache =
            v
        storage?.setSetting("popups_enabled", v.toString())
        rebuildFromDisk(app)
    }

    fun updateList(
        app: Context,
        id: String,
    ): String {
        val info =
            FilterListRegistry.registry().firstOrNull { it.id == id } ?: return "error"
        val r = FilterListDownloader.downloadInto(app, id, info.url)
        if (r !=
            "error"
        ) {
            rebuildFromDisk(app)
        }
        return r
    }

    fun updateAllBlocking(app: Context): Int {
        val e =
            engine ?: AdblockEngine(emptyList()).also { engine = it }
        var n = 0
        for (i in FilterListRegistry.registry()) {
            if (!FilterListRegistry.listEnabled(i.id)) continue
            val f = FilterListRegistry.file(app, i.id)
            if (!f.exists() ||
                e.needsUpdate(f.absolutePath, MAX_AGE_SECS)
            ) {
                if (FilterListDownloader.downloadInto(app, i.id, i.url) !=
                    "error"
                ) {
                    n++
                }
            }
        }
        if (n > 0) rebuildFromDisk(app)
        return n
    }

    fun shouldBlock(
        requestUrl: String,
        sourceUrl: String = "",
        type: String = "other",
    ): Boolean {
        if (!enabled ||
            !ready ||
            bypassUrls.contains(sourceUrl)
        ) {
            return false
        }
        return try {
            engine?.checkNetwork(requestUrl, sourceUrl, type)?.matched
                ?: false
        } catch (t: Throwable) {
            Log.e(TAG, "shouldBlock", t)
            false
        }
    }

    fun cosmeticCss(url: String): String {
        if (!enabled ||
            !cosmeticOn
        ) {
            return ""
        }
        return try {
            engine?.cosmeticCss(url) ?: ""
        } catch (t: Throwable) {
            ""
        }
    }

    fun cosmeticGenericCss(
        url: String,
        classes: List<String>,
        ids: List<String>,
    ): String {
        if (!enabled ||
            !cosmeticOn
        ) {
            return ""
        }
        return try {
            engine?.cosmeticGenericCss(url, classes, ids) ?: ""
        } catch (t: Throwable) {
            ""
        }
    }

    fun cosmeticEnabledNow(): Boolean = enabled && cosmeticOn

    fun isWhitelisted(url: String): Boolean =
        try {
            engine?.isWhitelisted(displayHost(url))
                ?: false
        } catch (t: Throwable) {
            false
        }

    fun blockedDomainsFor(host: String): List<Pair<String, Long>> =
        try {
            engine?.blockedDomainsFor(host)?.map {
                it.domain to
                    it.count
            }
                ?: emptyList()
        } catch (t: Throwable) {
            emptyList()
        }

    fun guessType(
        url: String,
        accept: String,
        isMainFrame: Boolean,
        isXhr: Boolean,
    ): String =
        try {
            guessRequestType(url, accept, isMainFrame, isXhr)
        } catch (t: Throwable) {
            "other"
        }

    fun addWhitelist(h: String) = engine?.addToWhitelist(h)

    fun removeWhitelist(h: String) = engine?.removeFromWhitelist(h)

    fun blockedCount() = engine?.blockedCount() ?: 0L

    fun blockedCountFor(h: String) = engine?.blockedCountFor(h) ?: 0L

    fun resetStats() = engine?.resetStats()

    fun engineStats(): EngineStats =
        try {
            engine?.engineStats()
                ?: EngineStats(0, 0)
        } catch (t: Throwable) {
            EngineStats(0, 0)
        }

    fun shouldBlockPopup(
        url: String,
        sourceUrl: String,
        isGesture: Boolean,
    ): Boolean =
        try {
            engine?.shouldBlockPopup(url, sourceUrl, isGesture, popupsOnCache)
                ?: false
        } catch (t: Throwable) {
            false
        }

    fun testSamples(): List<Pair<String, Boolean>> {
        val s =
            listOf(
                "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js" to "script",
                "https://www.doubleclick.net/doubleclick.js" to "script",
                "https://listnhacai88.com/banner.gif" to "image",
                "https://developer.android.com/js/main.js" to "script",
            )
        ; return s.map { (u, ty) ->
            u to
                shouldBlock(u, "", ty)
        }
    }
}

class FilterUpdateWorker(
    ctx: Context,
    p: androidx.work.WorkerParameters,
) : androidx.work.CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        runCatching { AdblockManager.updateAllBlocking(applicationContext) }
        return Result.success()
    }
}
