package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.browser.AdblockManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Settings UI state. All settings live in the Rust `Storage` (key/value
 * strings); this ViewModel only mirrors them into flows and writes back through
 * Rust, also flipping the live ad-block switch when the toggle changes.
 */
class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val storage = (app as AERONApplication).storage

    private val _adblockEnabled =
        MutableStateFlow(storage.getSetting("adblock_enabled")?.toBooleanStrictOrNull() ?: true)
    val adblockEnabled: StateFlow<Boolean> = _adblockEnabled.asStateFlow()

    private val _themeMode = MutableStateFlow(storage.getSetting("theme_mode") ?: "SYSTEM")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _searchEngineId = MutableStateFlow(storage.getSetting("search_engine") ?: "google")
    val searchEngineId: StateFlow<String> = _searchEngineId.asStateFlow()

    private val _javascriptEnabled =
        MutableStateFlow(storage.getSetting("javascript_enabled")?.toBooleanStrictOrNull() ?: true)
    val javascriptEnabled: StateFlow<Boolean> = _javascriptEnabled.asStateFlow()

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

    fun setJavascriptEnabled(value: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        storage.setSetting("javascript_enabled", value.toString())
        _javascriptEnabled.value = value
    }
}
