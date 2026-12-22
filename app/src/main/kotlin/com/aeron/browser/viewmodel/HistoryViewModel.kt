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
import uniffi.aeron_core.HistoryRow

/**
 * History UI state. Holds no history business logic: it forwards calls to the
 * Rust `Storage` and mirrors the returned rows into Compose-observable flows.
 * Query filtering is done in Rust (`search_history`); Kotlin only maps rows.
 */
class HistoryViewModel(app: Application) : AndroidViewModel(app) {
    private val storage = (app as AERONApplication).storage

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _history = MutableStateFlow<List<HistoryEntity>>(emptyList())
    val history: StateFlow<List<HistoryEntity>> = _history.asStateFlow()

    private val _filtered = MutableStateFlow<List<HistoryEntity>>(emptyList())
    val filtered: StateFlow<List<HistoryEntity>> = _filtered.asStateFlow()

    init { refresh() }

    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        _history.value = storage.searchHistory("").toEntities()
        _filtered.value = storage.searchHistory(_query.value).toEntities()
    }

    fun setQuery(q: String) { _query.value = q; refresh() }

    fun delete(id: Long) = viewModelScope.launch(Dispatchers.IO) {
        storage.deleteHistory(id)
        refresh()
    }

    fun clear() = viewModelScope.launch(Dispatchers.IO) {
        storage.clearHistory(0)
        refresh()
    }

    private fun List<HistoryRow>.toEntities() =
        map { HistoryEntity(it.id, it.url, it.title, it.visitTime) }
}
