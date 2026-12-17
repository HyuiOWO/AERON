package com.aeron.browser.data.repository

import com.aeron.browser.data.db.AppDatabase
import com.aeron.browser.data.db.BookmarkDao
import com.aeron.browser.data.entity.BookmarkEntity
import kotlinx.coroutines.flow.Flow

class BookmarkRepository(db: AppDatabase) {
    private val dao: BookmarkDao = db.bookmarkDao()

    fun observeAll(): Flow<List<BookmarkEntity>> = dao.observeAll()

    fun search(q: String): Flow<List<BookmarkEntity>> = dao.search("%$q%")

    suspend fun upsert(bookmark: BookmarkEntity) = dao.upsert(bookmark)

    suspend fun findByUrl(url: String): BookmarkEntity? = dao.findByUrl(url)

    suspend fun delete(url: String) = dao.deleteByUrl(url)
}
