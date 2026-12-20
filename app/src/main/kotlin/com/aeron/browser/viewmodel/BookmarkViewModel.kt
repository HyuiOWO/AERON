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

/**
 * Bookmarks UI state. Holds no bookmark business logic: it forwards calls to the
 * Rust `Storage` and mirrors the returned rows into Compose-observable flows.
 */
class BookmarkViewModel(app: Application) : AndroidViewModel(app) {
    private val storage = (app as AERONApplication).storage

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _bookmarks = MutableStateFlow<List<BookmarkEntity>>(emptyList())
    val bookmarks: StateFlow<List<BookmarkEntity>> = _bookmarks.asStateFlow()

    private val _filtered = MutableStateFlow<List<BookmarkEntity>>(emptyList())
    val filtered: StateFlow<List<BookmarkEntity>> = _filtered.asStateFlow()

    init { refresh() }

    /** Re-read bookmarks from Rust and re-apply the active query filter. */
    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        _bookmarks.value = storage.listBookmarks().map {
            BookmarkEntity(it.url, it.title, it.createdTime)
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
            _bookmarks.value
        } else {
            _bookmarks.value.filter {
                it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
            }
        }
    }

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
}
