package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.data.settings.SettingsDataStore
import com.aeron.browser.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URL

class AdblockViewModel(app: Application) : AndroidViewModel(app) {
    private val ds = SettingsDataStore(app)

    val whitelist: StateFlow<Set<String>> =
        ds.whitelist.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val filterListUrl: StateFlow<String> =
        ds.filterListUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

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
    }

    fun addWhitelist(domain: String) = viewModelScope.launch(Dispatchers.IO) {
        val host = UrlUtils.hostOf(domain) ?: domain
        ds.addWhitelist(host)
        AdblockManager.addWhitelist(host)
    }

    fun removeWhitelist(domain: String) = viewModelScope.launch(Dispatchers.IO) {
        val host = UrlUtils.hostOf(domain) ?: domain
        ds.removeWhitelist(host)
        AdblockManager.removeWhitelist(host)
    }

    fun setFilterListUrl(url: String) = viewModelScope.launch(Dispatchers.IO) {
        ds.setFilterListUrl(url)
    }

    /** Download the configured list and rebuild the engine from it. */
    fun updateLists() = viewModelScope.launch(Dispatchers.IO) {
        try {
            val url = ds.filterListUrl.first()
            if (url.isBlank()) {
                _lastError.value = "Chưa cấu hình URL danh sách lọc"
                return@launch
            }
            val text = URL(url).readText()
            java.io.File(getApplication<Application>().filesDir, "filter_list_custom.txt").writeText(text)
            AdblockManager.reload(getApplication())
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
