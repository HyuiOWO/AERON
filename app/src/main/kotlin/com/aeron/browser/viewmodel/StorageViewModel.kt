package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.browser.AdblockManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.aeron_core.BookmarkRow
import uniffi.aeron_core.HistoryRow
import uniffi.aeron_core.hostOf
import java.io.File
import java.net.URL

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

    init {
        refreshBookmarks()
        refreshHistory()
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

    fun setQuery(q: String) { _query.value = q; refreshBookmarks() }

    fun add(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.addBookmark(url, title.ifBlank { url }); refreshBookmarks()
    }

    fun remove(url: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.removeBookmark(url); refreshBookmarks()
    }

    fun updateTitle(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.addBookmark(url, title); refreshBookmarks()
    }

    // --- history ---
    private fun refreshHistory() = viewModelScope.launch(Dispatchers.IO) {
        _history.value = storage.searchHistory("")
        _filteredHistory.value = storage.searchHistory(_historyQuery.value)
    }

    fun setHistoryQuery(q: String) { _historyQuery.value = q; refreshHistory() }

    fun delete(id: Long) = viewModelScope.launch(Dispatchers.IO) {
        storage.deleteHistory(id); refreshHistory()
    }

    fun clear() = viewModelScope.launch(Dispatchers.IO) {
        storage.clearHistory(0); refreshHistory()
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

    /** Download the configured custom list and rebuild the engine from it. */
    fun updateLists() = viewModelScope.launch(Dispatchers.IO) {
        val url = storage.getSetting("filter_list_url") ?: ""
        if (url.isBlank()) {
            _lastError.value = "Chưa cấu hình URL danh sách lọc"
            return@launch
        }
        try {
            val text = URL(url).readText()
            File(aeronApp.filesDir, "filter_list_custom.txt").writeText(text)
            AdblockManager.reload(aeronApp)
            _lastError.value = null
        } catch (e: Throwable) {
            _lastError.value = e.message ?: "Lỗi tải danh sách lọc"
        }
    }

    fun resetStats() {
        AdblockManager.resetStats()
        _blockedCount.value = 0
    }

    fun clearError() { _lastError.value = null }
}
