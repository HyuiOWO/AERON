package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.data.settings.SettingsDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val ds = SettingsDataStore(app)

    val adblockEnabled: StateFlow<Boolean> =
        ds.adblockEnabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val themeMode: StateFlow<String> =
        ds.themeMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "SYSTEM")
    val searchEngineId: StateFlow<String> =
        ds.searchEngineId.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "google")
    val javascriptEnabled: StateFlow<Boolean> =
        ds.javascriptEnabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val whitelist: StateFlow<Set<String>> =
        ds.whitelist.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun setAdblockEnabled(value: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        ds.setAdblockEnabled(value)
        AdblockManager.setEnabled(value)
    }

    fun setThemeMode(value: String) = viewModelScope.launch(Dispatchers.IO) {
        ds.setThemeMode(value)
    }

    fun setSearchEngine(id: String) = viewModelScope.launch(Dispatchers.IO) {
        ds.setSearchEngine(id)
    }

    fun setJavascriptEnabled(value: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        ds.setJavascriptEnabled(value)
    }
}
