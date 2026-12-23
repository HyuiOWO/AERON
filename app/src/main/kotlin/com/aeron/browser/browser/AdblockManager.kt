package com.aeron.browser.browser

import android.app.Application
import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import java.io.*
import java.net.*
import java.util.concurrent.ConcurrentHashMap
import uniffi.aeron_core.*

data class FilterListUi(val id: String, val name: String, val url: String, val enabled: Boolean, val rules: Long, val updatedMs: Long, val error: String, val busy: Boolean = false)

// v0.6.2 multi-list facade: Rust owns the registry, presets, matching,
// cosmetic CSS and counters; Kotlin only downloads list files (15s timeouts,
// retry+backoff, ETag/Last-Modified), persists per-list state via Rust
// settings, and bridges WebView interception.
object AdblockManager {
    private const val TAG = "AdblockManager"; private const val MAX_AGE_SECS = 86_400L; private val TRACKER_LISTS = setOf("easyprivacy", "ublock-privacy")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO); private var storage: Storage? = null
    @Volatile private var enabled = true; @Volatile private var ready = false
    @Volatile private var engine: AdblockEngine? = null; @Volatile private var cosmeticOn = true; @Volatile private var popupsOnCache = true; @Volatile var engineSource = "unknown"; @Volatile var engineLoadMs = 0L
    private val bypassUrls = ConcurrentHashMap.newKeySet<String>()
    val adblockEnabled get() = enabled
    fun isReady() = ready; fun setEnabled(v: Boolean) { enabled = v }; fun bypassPage(url: String) { bypassUrls.add(url) }
    fun bind(app: Application, st: Storage) { storage = st; cosmeticOn = st.getSetting("cosmetic_enabled")?.toBooleanStrictOrNull() ?: true; popupsOnCache = st.getSetting("popups_enabled")?.toBooleanStrictOrNull() ?: true }
    private fun file(app: Context, id: String) = File(File(app.filesDir, "filterlists").apply { mkdirs() }, "$id.txt")
    fun registry(): List<FilterListInfo> = try { filterLists(storage?.getSetting("filter_list_url") ?: "") } catch (e: Throwable) { Log.e(TAG, "registry", e); emptyList() }
    private fun balancedIds(): Set<String> = try { presetListIds("balanced", java.util.Locale.getDefault().language).toSet() } catch (e: Throwable) { if (java.util.Locale.getDefault().language.startsWith("vi")) setOf("easylist", "easyprivacy", "ublock-ads", "abpvn") else setOf("easylist", "easyprivacy", "ublock-ads") }
    fun listEnabled(id: String): Boolean { var on = storage?.getSetting("filter_${id}_enabled")?.let { it == "1" } ?: balancedIds().contains(id); if (on && id in TRACKER_LISTS && !(storage?.getSetting("trackers_enabled")?.toBooleanStrictOrNull() ?: true)) on = false; return on }
    fun listStates(): List<FilterListUi> { val st = storage; return registry().map { FilterListUi(it.id, it.name, it.url, listEnabled(it.id), st?.getSetting("filter_${it.id}_rules")?.toLongOrNull() ?: 0L, st?.getSetting("filter_${it.id}_updated")?.toLongOrNull() ?: 0L, st?.getSetting("filter_${it.id}_error") ?: "") } }
    fun initFilterList(app: Application) { scope.launch { runCatching { if (storage == null) bind(app, (app as com.aeron.browser.AERONApplication).storage); if (storage?.getSetting("filter_preset") == null) applyPreset(app, "balanced"); rebuildFromDisk(app); val missing = registry().filter { listEnabled(it.id) && !file(app, it.id).exists() }; if (missing.isNotEmpty()) { missing.forEach { downloadInto(app, it.id, it.url) }; rebuildFromDisk(app) } }.onFailure { Log.e(TAG, "init failed", it) } } }
    fun rebuildFromDisk(app: Context) { val e = engine ?: AdblockEngine(emptyList()).also { engine = it }; val st = storage; e.setCosmeticEnabled(cosmeticOn); val files = registry().filter { listEnabled(it.id) }.map { FilterFile(it.id, file(app, it.id).absolutePath) }; val popupsOn = (storage?.getSetting("popups_enabled")?.toBooleanStrictOrNull() ?: true); val engineCache = File(app.cacheDir, "engine.cache"); val warm = try { e.loadEngineCache(engineCache.absolutePath, files, popupsOn) } catch (t: Throwable) { false }; val t0 = System.nanoTime(); val r = if (warm) { Log.i(TAG, "engine cache hit (${files.size} list(s))"); emptyList() } else try { e.reloadFromFiles(files, popupsOn) } catch (t: Throwable) { Log.e(TAG, "rebuild", t); emptyList() }; if (!warm) runCatching { e.saveEngineCache(engineCache.absolutePath, files, popupsOn) }; engineSource = if (warm) "cache" else "built"; engineLoadMs = (System.nanoTime() - t0) / 1_000_000; ready = true; for (x in r) { st?.setSetting("filter_${x.id}_rules", x.rules.toString()); st?.setSetting("filter_${x.id}_error", x.error) } }
    fun setListEnabled(app: Context, id: String, on: Boolean) { storage?.setSetting("filter_${id}_enabled", if (on) "1" else "0"); storage?.setSetting("filter_preset", "custom"); rebuildFromDisk(app) }
    fun applyPreset(app: Context, preset: String) { storage?.setSetting("filter_preset", preset); if (preset == "balanced" || preset == "strong") { val ids = try { presetListIds(preset, java.util.Locale.getDefault().language).toSet() } catch (t: Throwable) { emptySet() }; for (i in registry()) storage?.setSetting("filter_${i.id}_enabled", if (i.id in ids) "1" else "0") }; rebuildFromDisk(app) }
    fun setCosmeticEnabled(v: Boolean) { cosmeticOn = v; storage?.setSetting("cosmetic_enabled", v.toString()); engine?.setCosmeticEnabled(v) }; fun setTrackersEnabled(app: Context, v: Boolean) { storage?.setSetting("trackers_enabled", v.toString()); rebuildFromDisk(app) }; fun setPopupsEnabled(app: Context, v: Boolean) { popupsOnCache = v; storage?.setSetting("popups_enabled", v.toString()); rebuildFromDisk(app) }
    fun updateList(app: Context, id: String): String { val info = registry().firstOrNull { it.id == id } ?: return "error"; val r = downloadInto(app, id, info.url); if (r != "error") rebuildFromDisk(app); return r }
    fun updateAllBlocking(app: Context): Int { val e = engine ?: AdblockEngine(emptyList()).also { engine = it }; var n = 0; for (i in registry()) { if (!listEnabled(i.id)) continue; val f = file(app, i.id); if (!f.exists() || e.needsUpdate(f.absolutePath, MAX_AGE_SECS)) { if (downloadInto(app, i.id, i.url) != "error") n++ } }; if (n > 0) rebuildFromDisk(app); return n }
    private fun downloadInto(app: Context, id: String, url: String): String {
        val st = storage; if (url.isBlank()) { st?.setSetting("filter_${id}_error", "NO_URL"); return "error" }
        val f = file(app, id); var err: Throwable? = null
        for (a in 0..2) { try {
                val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 15_000; instanceFollowRedirects = true; st?.getSetting("filter_${id}_etag")?.takeIf { it.isNotBlank() }?.let { setRequestProperty("If-None-Match", it) }; st?.getSetting("filter_${id}_lastmod")?.takeIf { it.isNotBlank() }?.let { setRequestProperty("If-Modified-Since", it) } }
                val code = c.responseCode; if (code == HttpURLConnection.HTTP_NOT_MODIFIED) { st?.setSetting("filter_${id}_updated", System.currentTimeMillis().toString()); return "not-modified" }
                if (code != 200) { st?.setSetting("filter_${id}_error", "HTTP_$code"); return "error" }
                val bytes = c.inputStream.readBytes(); if (bytes.isEmpty()) { st?.setSetting("filter_${id}_error", "EMPTY_BODY"); return "error" }
                c.getHeaderField("ETag")?.let { st?.setSetting("filter_${id}_etag", it) }; c.getHeaderField("Last-Modified")?.let { st?.setSetting("filter_${id}_lastmod", it) }
                val tmp = File(f.parentFile, "$id.txt.tmp"); tmp.writeBytes(bytes); if (!tmp.renameTo(f)) tmp.copyTo(f, overwrite = true)
                st?.setSetting("filter_${id}_updated", System.currentTimeMillis().toString()); st?.setSetting("filter_${id}_error", ""); return "ok"
            } catch (e: Throwable) { err = e; if (a < 2) Thread.sleep(1_000L shl a) } }
        Log.e(TAG, "download $id failed", err); st?.setSetting("filter_${id}_error", "NETWORK_ERROR"); return "error"
    }
    fun shouldBlock(requestUrl: String, sourceUrl: String = "", type: String = "other"): Boolean { if (!enabled || !ready || bypassUrls.contains(sourceUrl)) return false; return try { engine?.checkNetwork(requestUrl, sourceUrl, type)?.matched ?: false } catch (t: Throwable) { Log.e(TAG, "shouldBlock", t); false } }
    fun cosmeticCss(url: String): String { if (!enabled || !cosmeticOn) return ""; return try { engine?.cosmeticCss(url) ?: "" } catch (t: Throwable) { "" } }; fun cosmeticGenericCss(url: String, classes: List<String>, ids: List<String>): String { if (!enabled || !cosmeticOn) return ""; return try { engine?.cosmeticGenericCss(url, classes, ids) ?: "" } catch (t: Throwable) { "" } }; fun cosmeticEnabledNow(): Boolean = enabled && cosmeticOn; fun isWhitelisted(url: String): Boolean = try { engine?.isWhitelisted(displayHost(url)) ?: false } catch (t: Throwable) { false }
    fun blockedDomainsFor(host: String): List<Pair<String, Long>> = try { engine?.blockedDomainsFor(host)?.map { it.domain to it.count } ?: emptyList() } catch (t: Throwable) { emptyList() }; fun guessType(url: String, accept: String, isMainFrame: Boolean, isXhr: Boolean): String = try { guessRequestType(url, accept, isMainFrame, isXhr) } catch (t: Throwable) { "other" }
    fun addWhitelist(h: String) = engine?.addToWhitelist(h); fun removeWhitelist(h: String) = engine?.removeFromWhitelist(h)
    fun blockedCount() = engine?.blockedCount() ?: 0L; fun blockedCountFor(h: String) = engine?.blockedCountFor(h) ?: 0L; fun resetStats() = engine?.resetStats(); fun engineStats(): EngineStats = try { engine?.engineStats() ?: EngineStats(0, 0) } catch (t: Throwable) { EngineStats(0, 0) }; fun shouldBlockPopup(url: String, sourceUrl: String, isGesture: Boolean): Boolean = try { engine?.shouldBlockPopup(url, sourceUrl, isGesture, popupsOnCache) ?: false } catch (t: Throwable) { false }; fun testSamples(): List<Pair<String, Boolean>> { val s = listOf("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js" to "script", "https://www.doubleclick.net/doubleclick.js" to "script", "https://listnhacai88.com/banner.gif" to "image", "https://developer.android.com/js/main.js" to "script"); return s.map { (u, ty) -> u to shouldBlock(u, "", ty) } }
}

class FilterUpdateWorker(ctx: Context, p: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result { runCatching { AdblockManager.updateAllBlocking(applicationContext) }; return Result.success() }
}
