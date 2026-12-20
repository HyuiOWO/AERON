package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.data.entity.HistoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * History UI state. Holds no history business logic: it forwards calls to the
 * Rust `Storage` and mirrors the returned rows into Compose-observable flows.
 */
class HistoryViewModel(app: Application) : AndroidViewModel(app) {
    private val storage = (app as AERONApplication).storage

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _history = MutableStateFlow<List<HistoryEntity>>(emptyList())
    val history: StateFlow<List<HistoryEntity>> = _history.asStateFlow()

    private val _filtered = MutableStateFlow<List<HistoryEntity>>(emptyList())
    val filtered: StateFlow<List<HistoryEntity>> = _filtered.asStateFlow()

    init { refresh() }

    /** Re-read history from Rust and re-apply the active query filter. */
    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        _history.value = storage.recentHistory().map {
            HistoryEntity(it.id, it.url, it.title, it.visitTime)
        }
        applyFilter()
    }

    fun setQuery(q: String) {
        _query.value = q
        applyFilter()
    }

    private fun applyFilter() {
        val q = _query.value
        _filtered.value = if (q.isBlank()) {
            _history.value
        } else {
            _history.value.filter {
                it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
            }
        }
    }

    fun delete(id: Long) = viewModelScope.launch(Dispatchers.IO) {
        storage.deleteHistory(id)
        refresh()
    }

    fun clear() = viewModelScope.launch(Dispatchers.IO) {
        storage.clearHistory(0)
        refresh()
    }
}
