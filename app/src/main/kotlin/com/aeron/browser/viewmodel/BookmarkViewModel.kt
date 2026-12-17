package com.aeron.browser.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.data.db.AppDatabase
import com.aeron.browser.data.entity.BookmarkEntity
import com.aeron.browser.data.repository.BookmarkRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BookmarkViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = BookmarkRepository(AppDatabase.getDatabase(app))

    val bookmarks: StateFlow<List<BookmarkEntity>> = repo.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    val filtered: StateFlow<List<BookmarkEntity>> = combine(bookmarks, _query) { list, q ->
        if (q.isBlank()) list else list.filter {
            it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setQuery(q: String) { _query.value = q }

    fun add(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        repo.upsert(BookmarkEntity(url = url, title = title.ifBlank { url }, createdTime = System.currentTimeMillis()))
    }

    fun remove(url: String) = viewModelScope.launch(Dispatchers.IO) { repo.delete(url) }

    fun updateTitle(url: String, title: String) = viewModelScope.launch(Dispatchers.IO) {
        repo.upsert(BookmarkEntity(url = url, title = title, createdTime = System.currentTimeMillis()))
    }

    fun isBookmarked(url: String): Boolean = bookmarks.value.any { it.url == url }
}
