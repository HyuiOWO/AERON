package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.data.entity.BookmarkEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import uniffi.aeron_core.BookmarkRow

/**
 * Bookmarks UI state. Holds no bookmark business logic: it forwards calls to the
 * Rust `Storage` and mirrors the returned rows into Compose-observable flows.
 * Query filtering is done in Rust (`search_bookmarks`), so the Kotlin side only
 * maps rows to entities.
 */
class BookmarkViewModel(app: Application) : AndroidViewModel(app) {
    private val storage = (app as AERONApplication).storage

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<BookmarkEntity>>(emptyList())
    val bookmarks: StateFlow<List<BookmarkEntity>> = _bookmarks.asStateFlow()

    private val _filtered = MutableStateFlow<List<BookmarkEntity>>(emptyList())
    val filtered: StateFlow<List<BookmarkEntity>> = _filtered.asStateFlow()

    init { refresh() }

    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        _bookmarks.value = storage.searchBookmarks("").toEntities()
        _filtered.value = storage.searchBookmarks(_query.value).toEntities()
    }

    fun setQuery(q: String) { _query.value = q; refresh() }

    fun add(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.addBookmark(url, title.ifBlank { url })
        refresh()
    }

    fun remove(url: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.removeBookmark(url)
        refresh()
    }

    fun updateTitle(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        storage.addBookmark(url, title)
        refresh()
    }

    fun isBookmarked(url: String): Boolean = _bookmarks.value.any { it.url == url }

    private fun List<BookmarkRow>.toEntities() =
        map { BookmarkEntity(it.url, it.title, it.createdTime) }
}
