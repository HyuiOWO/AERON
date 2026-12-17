package com.aeron.browser.data.repository

import com.aeron.browser.data.db.AppDatabase
import com.aeron.browser.data.db.HistoryDao
import com.aeron.browser.data.entity.HistoryEntity
import kotlinx.coroutines.flow.Flow

class HistoryRepository(db: AppDatabase) {
    private val dao: HistoryDao = db.historyDao()

    fun observeAll(): Flow<List<HistoryEntity>> = dao.observeAll()

    fun search(q: String): Flow<List<HistoryEntity>> = dao.search("%$q%")

    suspend fun insert(entry: HistoryEntity) = dao.insert(entry)

    suspend fun delete(id: Long) = dao.deleteById(id)

    suspend fun clear() = dao.clear()
}
