package com.aeron.browser.browser

import android.os.Handler
import android.webkit.WebView
import java.util.concurrent.ConcurrentHashMap

// Find in page (v0.7.0, extracted in v0.7.2 PR2): Rust owns the bar state
// and supplies the query variants (as typed, then diacritic-stripped);
// this runs the platform WebView find on the main thread, trying variants
// in order until one matches, then reports (current, total) via [onResult].
// A per-tab generation guards against stale listener callbacks from a
// superseded search. All steps are posted to the main handler and wrapped
// in try/catch (a find failure must never crash browsing).
class FindInPageController(
    private val mainHandler: Handler,
    private val webViews: ConcurrentHashMap<String, WebView>,
    private val onResult: (tabId: String, current: Int, total: Int) -> Unit,
) {
    private val findGenerations = ConcurrentHashMap<String, Int>()

    fun findInPage(tabId: String, queries: List<String>) {
        mainHandler.post {
            try {
                val wv = webViews[tabId] ?: return@post
                if (queries.isEmpty()) {
                    onResult(tabId, 0, 0)
                    return@post
                }
                val generation =
                    findGenerations.merge(tabId, 1) { old, _ -> old + 1 } ?: 1
                findInWebView(tabId, wv, queries, 0, generation)
            } catch (t: Throwable) {
                android.util.Log.e("FindInPageController", "findInPage failed", t)
            }
        }
    }

    private fun findInWebView(
        tabId: String,
        wv: WebView,
        queries: List<String>,
        index: Int,
        generation: Int,
    ) {
        if (index >= queries.size) {
            onResult(tabId, 0, 0)
            return
        }
        wv.setFindListener(
            object : WebView.FindListener {
                override fun onFindResultReceived(
                    activeMatchOrdinal: Int,
                    numberOfMatches: Int,
                    isDone: Boolean,
                ) {
                    try {
                        if (!isDone) return
                        if (findGenerations[tabId] != generation) return
                        if (numberOfMatches > 0) {
                            onResult(tabId, activeMatchOrdinal + 1, numberOfMatches)
                        } else {
                            findInWebView(tabId, wv, queries, index + 1, generation)
                        }
                    } catch (t: Throwable) {
                        android.util.Log.e("FindInPageController", "find listener failed", t)
                    }
                }
            },
        )
        wv.findAllAsync(queries[index])
    }

    fun findNextInPage(tabId: String, forward: Boolean) {
        mainHandler.post {
            try {
                webViews[tabId]?.findNext(forward)
            } catch (t: Throwable) {
                android.util.Log.e("FindInPageController", "findNext failed", t)
            }
        }
    }

    fun clearFind(tabId: String) {
        mainHandler.post {
            try {
                findGenerations.merge(tabId, 1) { old, _ -> old + 1 }
                webViews[tabId]?.apply {
                    clearMatches()
                    setFindListener(null)
                }
            } catch (t: Throwable) {
                android.util.Log.e("FindInPageController", "clearFind failed", t)
            }
        }
    }

    fun removeTab(tabId: String) {
        findGenerations.remove(tabId)
    }
}
