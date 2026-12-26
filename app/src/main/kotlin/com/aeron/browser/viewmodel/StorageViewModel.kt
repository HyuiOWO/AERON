package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.FilterListUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.aeron_core.BookmarkRow
import uniffi.aeron_core.HistoryRow
import uniffi.aeron_core.hostOf

// Single thin ViewModel for the storage-backed screens (bookmarks, history,
// settings, adblock), replacing the former Bookmark/History/Settings/Adblock
// ViewModels. All filtering/search lives in Rust Storage; this class only
// forwards calls and mirrors rows/settings into StateFlows. Sections share
// the names the screens already used (bookmarks: query/filtered/bookmarks;
// history: historyQuery/filteredHistory/history; settings & adblock as before).
class StorageViewModel(app: Application) : AndroidViewModel(app) {
    private val aeronApp = app as AERONApplication
    private val storage = aeronApp.storage

    // --- bookmarks ---
    private val _query = MutableStateFlow("")
    val query = _query.asStateFlow()
    private val _bookmarks = MutableStateFlow<List<BookmarkRow>>(emptyList())
    val bookmarks = _bookmarks.asStateFlow()
    private val _filtered = MutableStateFlow<List<BookmarkRow>>(emptyList())
    val filtered = _filtered.asStateFlow()

    // --- history ---
    private val _historyQuery = MutableStateFlow("")
    val historyQuery = _historyQuery.asStateFlow()
    private val _history = MutableStateFlow<List<HistoryRow>>(emptyList())
    val history = _history.asStateFlow()
    private val _filteredHistory = MutableStateFlow<List<HistoryRow>>(emptyList())
    val filteredHistory = _filteredHistory.asStateFlow()

    // --- settings ---
    private val _adblockEnabled =
        MutableStateFlow(storage.getSetting("adblock_enabled")?.toBooleanStrictOrNull() ?: true)
    val adblockEnabled = _adblockEnabled.asStateFlow()
    private val _themeMode = MutableStateFlow(storage.getSetting("theme_mode") ?: "SYSTEM")
    val themeMode = _themeMode.asStateFlow()
    private val _searchEngineId = MutableStateFlow(storage.getSetting("search_engine") ?: "google")
    val searchEngineId = _searchEngineId.asStateFlow()

    // --- video (v0.7.1 PR2): persisted here, pushed to the tab manager ---
    private val _allowAutoplay =
        MutableStateFlow(
            storage.getSetting("allow_autoplay")?.toBooleanStrictOrNull() ?: false,
        )
    val allowAutoplay = _allowAutoplay.asStateFlow()
    private val _fullscreenGestures =
        MutableStateFlow(
            storage.getSetting("fullscreen_gestures")?.toBooleanStrictOrNull() ?: true,
        )
    val fullscreenGestures = _fullscreenGestures.asStateFlow()
    private val _videoOrientation =
        MutableStateFlow(storage.getSetting("video_orientation") ?: "auto")
    val videoOrientation = _videoOrientation.asStateFlow()

    // --- adblock ---
    private val _whitelist = MutableStateFlow<Set<String>>(emptySet())
    val whitelist = _whitelist.asStateFlow()
    private val _filterListUrl = MutableStateFlow(storage.getSetting("filter_list_url") ?: "")
    val filterListUrl = _filterListUrl.asStateFlow()
    private val _blockedCount = MutableStateFlow(0L)
    val blockedCount = _blockedCount.asStateFlow()
    private val _isReady = MutableStateFlow(AdblockManager.isReady())
    val isReady = _isReady.asStateFlow()
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError = _lastError.asStateFlow()
    private val _filterLists = MutableStateFlow<List<FilterListUi>>(emptyList())
    val filterLists = _filterLists.asStateFlow()
    private val _filterPreset =
        MutableStateFlow(
            storage.getSetting("filter_preset") ?: "balanced",
        )
        ; val filterPreset = _filterPreset.asStateFlow()
    private val _cosmeticOn =
        MutableStateFlow(
            storage.getSetting("cosmetic_enabled")?.toBooleanStrictOrNull() ?: true,
        )
        ; val cosmeticOn = _cosmeticOn.asStateFlow()
    private val _trackersOn =
        MutableStateFlow(
            storage.getSetting("trackers_enabled")?.toBooleanStrictOrNull() ?: true,
        )
        ; val trackersOn = _trackersOn.asStateFlow()
    private val _popupsOn =
        MutableStateFlow(
            storage.getSetting("popups_enabled")?.toBooleanStrictOrNull() ?: true,
        )
        ; val popupsOn = _popupsOn.asStateFlow()
    private val _engineStats = MutableStateFlow(uniffi.aeron_core.EngineStats(0, 0))
    val engineStats = _engineStats.asStateFlow()
    private val _engineDiag = MutableStateFlow("")
    val engineDiag = _engineDiag.asStateFlow()
    private val _engineLoadMs = MutableStateFlow(0L)
    val engineLoadMs = _engineLoadMs.asStateFlow()
    private val _filterTest = MutableStateFlow<List<Pair<String, Boolean>>>(emptyList())
    val filterTest = _filterTest.asStateFlow()

    init {
        refreshBookmarks()
        refreshHistory()
        refreshFilterLists()
        viewModelScope.launch(Dispatchers.IO) { _whitelist.value = storage.listWhitelist().toSet() }
        viewModelScope.launch {
            while (isActive) {
                _blockedCount.value = AdblockManager.blockedCount()
                _isReady.value = AdblockManager.isReady()
                delay(1000)
            }
        }
    }

    // --- bookmarks ---
    private fun refreshBookmarks() = viewModelScope.launch(Dispatchers.IO) {
        _bookmarks.value = storage.searchBookmarks("")
        _filtered.value = storage.searchBookmarks(_query.value)
    }

    fun setQuery(q: String) {
        _query.value = q
        refreshBookmarks()
    }

    fun add(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.addBookmark(url, title.ifBlank { url })
        refreshBookmarks()
    }

    fun remove(url: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.removeBookmark(url)
        refreshBookmarks()
    }

    fun updateTitle(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.addBookmark(url, title)
        refreshBookmarks()
    }

    // --- history ---
    private fun refreshHistory() = viewModelScope.launch(Dispatchers.IO) {
        _history.value = storage.searchHistory("")
        _filteredHistory.value = storage.searchHistory(_historyQuery.value)
    }

    fun setHistoryQuery(q: String) {
        _historyQuery.value = q
        refreshHistory()
    }

    fun delete(id: Long) = viewModelScope.launch(Dispatchers.IO) {
        storage.deleteHistory(id)
        refreshHistory()
    }

    fun clear() = viewModelScope.launch(Dispatchers.IO) {
        storage.clearHistory(0)
        refreshHistory()
    }

    // --- settings ---
    fun setAdblockEnabled(value: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("adblock_enabled", value.toString())
        _adblockEnabled.value = value
        AdblockManager.setEnabled(value)
    }

    fun setThemeMode(value: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("theme_mode", value)
        _themeMode.value = value
    }

    fun setSearchEngine(id: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("search_engine", id)
        _searchEngineId.value = id
    }

    fun setAllowAutoplay(value: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("allow_autoplay", value.toString())
        _allowAutoplay.value = value
        aeronApp.tabManager.applyAllowAutoplay(value)
    }

    fun setFullscreenGestures(value: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("fullscreen_gestures", value.toString())
        _fullscreenGestures.value = value
        aeronApp.tabManager.applyFullscreenGestures(value)
    }

    fun setVideoOrientation(value: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("video_orientation", value)
        _videoOrientation.value = value
        aeronApp.tabManager.applyVideoOrientationSetting(value)
    }

    // --- adblock ---
    fun addWhitelist(domain: String) = viewModelScope.launch(Dispatchers.IO) {
        val host = hostOf(domain) ?: domain
        storage.addToWhitelist(host)
        AdblockManager.addWhitelist(host)
        _whitelist.value = storage.listWhitelist().toSet()
    }

    fun removeWhitelist(domain: String) = viewModelScope.launch(Dispatchers.IO) {
        val host = hostOf(domain) ?: domain
        storage.removeFromWhitelist(host)
        AdblockManager.removeWhitelist(host)
        _whitelist.value = storage.listWhitelist().toSet()
    }

    fun setFilterListUrl(url: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("filter_list_url", url)
        _filterListUrl.value = url
    }

    // --- v0.6.2 multi-list management (Rust owns registry/presets) ---
    fun refreshFilterLists() = viewModelScope.launch(Dispatchers.IO) {
        _filterLists.value = AdblockManager.listStates()
        _filterPreset.value =
            storage.getSetting("filter_preset") ?: "balanced"
        _engineStats.value = AdblockManager.engineStats()
        _engineDiag.value =
            AdblockManager.engineSource
        _engineLoadMs.value = AdblockManager.engineLoadMs
    }

    fun setFilterEnabled(id: String, on: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        AdblockManager.setListEnabled(aeronApp, id, on)
        refreshFilterLists()
    }

    fun setFilterPreset(preset: String) = viewModelScope.launch(Dispatchers.IO) {
        AdblockManager.applyPreset(aeronApp, preset)
        _filterPreset.value =
            preset
        refreshFilterLists()
    }

    fun runFilterTest() = viewModelScope.launch(Dispatchers.IO) {
        _filterTest.value =
            AdblockManager.testSamples()
    }

    fun updateFilterList(id: String) = viewModelScope.launch(Dispatchers.IO) {
        _filterLists.value =
            _filterLists.value.map {
                if (it.id ==
                    id
                ) {
                    it.copy(busy = true)
                } else {
                    it
                }
            }
        ; AdblockManager.updateList(aeronApp, id)
        _filterLists.value =
            _filterLists.value.map { if (it.id == id) it.copy(busy = false) else it }
        refreshFilterLists()
    }

    fun updateAllFilterLists() = viewModelScope.launch(Dispatchers.IO) {
        _filterLists.value =
            _filterLists.value.map { it.copy(busy = it.enabled) }
        ; AdblockManager.updateAllBlocking(aeronApp)
        refreshFilterLists()
    }

    fun setCosmeticOn(v: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        AdblockManager.setCosmeticEnabled(v)
        _cosmeticOn.value =
            v
    }

    fun setTrackersOn(v: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        AdblockManager.setTrackersEnabled(aeronApp, v)
        _trackersOn.value =
            v
        refreshFilterLists()
    }

    fun setPopupsOn(v: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        AdblockManager.setPopupsEnabled(aeronApp, v)
        _popupsOn.value =
            v
    }

    fun resetStats() {
        AdblockManager.resetStats()
        _blockedCount.value = 0
    }

    /**
     * Re-read every persisted setting/list from Rust storage and push it
     * into the live flows (and the tab manager / adblock engine where
     * applicable). Called after a backup restore so restored preferences
     * take effect immediately; state that only the Rust session reads at
     * startup (desktop sites, site permissions, open tabs) still applies
     * on next launch — the UI says so.
     */
    fun reloadAllFromStorage() = viewModelScope.launch(Dispatchers.IO) {
        val adblock = storage.getSetting("adblock_enabled")?.toBooleanStrictOrNull() ?: true
        _adblockEnabled.value = adblock
        AdblockManager.setEnabled(adblock)
        _themeMode.value = storage.getSetting("theme_mode") ?: "SYSTEM"
        _searchEngineId.value = storage.getSetting("search_engine") ?: "google"
        val autoplay = storage.getSetting("allow_autoplay")?.toBooleanStrictOrNull() ?: false
        _allowAutoplay.value = autoplay
        aeronApp.tabManager.applyAllowAutoplay(autoplay)
        val gestures = storage.getSetting("fullscreen_gestures")?.toBooleanStrictOrNull() ?: true
        _fullscreenGestures.value = gestures
        aeronApp.tabManager.applyFullscreenGestures(gestures)
        val orientation = storage.getSetting("video_orientation") ?: "auto"
        _videoOrientation.value = orientation
        aeronApp.tabManager.applyVideoOrientationSetting(orientation)
        _filterListUrl.value = storage.getSetting("filter_list_url") ?: ""
        // Sync the engine whitelist with storage (restore may have added
        // or, on Replace, removed domains).
        val storedWhitelist = storage.listWhitelist().toSet()
        val current = _whitelist.value
        (storedWhitelist - current).forEach { AdblockManager.addWhitelist(it) }
        (current - storedWhitelist).forEach { AdblockManager.removeWhitelist(it) }
        _whitelist.value = storedWhitelist
        refreshBookmarks()
        refreshHistory()
        refreshFilterLists()
    }

    fun clearError() {
        _lastError.value = null
    }
}
