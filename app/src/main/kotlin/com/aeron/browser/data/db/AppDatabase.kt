package com.aeron.browser.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.aeron.browser.data.entity.BookmarkEntity
import com.aeron.browser.data.entity.HistoryEntity

/**
 * Room database backing history and bookmarks (SQLite under the hood).
 */
@Database(
    entities = [HistoryEntity::class, BookmarkEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun bookmarkDao(): BookmarkDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "aeron.db",
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
    }
}
