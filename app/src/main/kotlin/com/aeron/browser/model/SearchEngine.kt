package com.aeron.browser.model

import java.net.URLEncoder

/**
 * A search engine the user can pick as the default.
 * [searchUrl] must already end with the query separator, e.g.
 * `"https://www.google.com/search?q="` — the user query is appended (URL
 * encoded) by [query].
 */
data class SearchEngine(
    val id: String,
    val name: String,
    val searchUrl: String,
) {
    fun query(q: String): String =
        searchUrl + URLEncoder.encode(q, "UTF-8")
}

object SearchEngines {
    val ALL: List<SearchEngine> = listOf(
        SearchEngine("google", "Google", "https://www.google.com/search?q="),
        SearchEngine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="),
        SearchEngine("bing", "Bing", "https://www.bing.com/search?q="),
        SearchEngine("brave", "Brave", "https://search.brave.com/search?q="),
        SearchEngine("ecosia", "Ecosia", "https://www.ecosia.org/search?q="),
        SearchEngine("startpage", "Startpage", "https://www.startpage.com/sp/search?query="),
        SearchEngine("mojeek", "Mojeek", "https://www.mojeek.com/search?q="),
        SearchEngine("yandex", "Yandex", "https://yandex.com/search/?text="),
    )

    fun byId(id: String): SearchEngine = ALL.firstOrNull { it.id == id } ?: ALL[0]
}
