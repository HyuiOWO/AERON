package com.aeron.browser.data.entity

/**
 * One visited page. Mirrors a `history` table row produced by the Rust
 * `Storage` (ported from the old Room `HistoryEntity`). Repeated visits create
 * separate rows so the user can see the full history timeline.
 */
data class HistoryEntity(
    val id: Long = 0,
    val url: String,
    val title: String,
    val visitTime: Long,
)
