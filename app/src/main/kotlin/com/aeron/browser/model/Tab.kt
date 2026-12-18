package com.aeron.browser.model

import java.util.UUID

/**
 * A browser tab. The actual page is rendered by a [android.webkit.WebView]
 * that lives in [com.aeron.browser.browser.TabWebViewManager]; this model only
 * holds the lightweight metadata we need for the UI and tab management.
 */
data class Tab(
    val id: String = UUID.randomUUID().toString(),
    val url: String = "",
    val title: String = "",
    val isIncognito: Boolean = false,
    /** True when the Home overlay should be shown for this tab (no web page loaded). */
    val onHome: Boolean = true,
)
