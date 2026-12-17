package com.aeron.browser.util

import com.aeron.browser.model.SearchEngine

object UrlUtils {

    /**
     * Heuristic to decide whether a typed string is a URL (open directly) or a
     * search query (send to the search engine).
     *
     * Pure Kotlin (no Android dependencies) so it can be unit-tested on the JVM.
     */
    fun looksLikeUrl(input: String): Boolean {
        val t = input.trim()
        if (t.isEmpty()) return false
        if (t.startsWith("http://", ignoreCase = true) ||
            t.startsWith("https://", ignoreCase = true) ||
            t.startsWith("about:") ||
            t.startsWith("data:") ||
            t.startsWith("file:") ||
            t.startsWith("javascript:")
        ) {
            return true
        }
        if (t.contains(' ')) return false
        // A bare IPv4 address is a URL.
        if (t.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) return true
        // Anything with a dot and a plausible TLD-ish suffix counts as a URL.
        if (t.contains('.')) {
            val tld = t.substringAfterLast('.', "")
            if (tld.length in 2..24 && tld.all { it.isLetter() }) return true
        }
        return false
    }

    /**
     * Normalise user input into a loadable URL, falling back to a search query.
     */
    fun normalize(input: String, engine: SearchEngine): String {
        val t = input.trim()
        return if (looksLikeUrl(t)) {
            if (t.startsWith("http", ignoreCase = true)) t else "https://$t"
        } else {
            engine.query(t)
        }
    }

    /** Extract the registrable host from a URL, or null if it cannot be parsed. */
    fun hostOf(input: String): String? {
        val t = input.trim()
        val url = if (t.startsWith("http", ignoreCase = true)) t else "https://$t"
        val noScheme = url.substringAfter("://", url)
        val host = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return if (host.isNotEmpty()) host.lowercase() else null
    }

    /** A short, human friendly label for a URL (host, or the URL itself). */
    fun prettyHost(url: String): String = hostOf(url) ?: url
}
