package com.aeron.browser.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A saved bookmark. Bookmarks are keyed by [url] so re-saving the same URL
 * updates the title instead of duplicating the entry.
 */
@Entity(tableName = "bookmarks", primaryKeys = ["url"])
data class BookmarkEntity(
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "created_time") val createdTime: Long,
)
