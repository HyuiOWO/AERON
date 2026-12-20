package com.aeron.browser.data.entity

/**
 * A saved bookmark, keyed by [url]. Mirrors a `bookmarks` table row from the
 * Rust `Storage`; re-saving the same URL updates the title instead of
 * duplicating the entry (the Rust side uses INSERT OR REPLACE).
 */
data class BookmarkEntity(
    val url: String,
    val title: String,
    val createdTime: Long,
)
