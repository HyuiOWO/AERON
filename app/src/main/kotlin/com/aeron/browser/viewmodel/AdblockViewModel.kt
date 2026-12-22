package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.browser.AdblockManager
import uniffi.aeron_core.hostOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.URL

/**
 * Adblock UI state. Blocking, counting and the whitelist live in Rust; this
 * ViewModel only mirrors the persisted whitelist + filter-list URL from
 * `Storage`, polls the live blocked count / readiness from the engine, and pushes
 * the user's whitelist edits to both Rust `Storage` and the live `AdblockEngine`.
 */
class AdblockViewModel(app: Application) : AndroidViewModel(app) {
    private val aeronApp = app as AERONApplication
    private val storage = aeronApp.storage

    private val _whitelist = MutableStateFlow<Set<String>>(emptySet())
    val whitelist: StateFlow<Set<String>> = _whitelist.asStateFlow()

    private val _filterListUrl = MutableStateFlow(storage.getSetting("filter_list_url") ?: "")
    val filterListUrl: StateFlow<String> = _filterListUrl.asStateFlow()

    private val _blockedCount = MutableStateFlow(0L)
    val blockedCount = _blockedCount.asStateFlow()

    private val _isReady = MutableStateFlow(AdblockManager.isReady())
    val isReady = _isReady.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError = _lastError.asStateFlow()

    init {
        viewModelScope.launch {
            while (isActive) {
                _blockedCount.value = AdblockManager.blockedCount()
                _isReady.value = AdblockManager.isReady()
                delay(1000)
            }
        }
        viewModelScope.launch(Dispatchers.IO) { _whitelist.value = storage.listWhitelist().toSet() }
    }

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
