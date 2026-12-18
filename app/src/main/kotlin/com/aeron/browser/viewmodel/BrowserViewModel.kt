package com.aeron.browser.viewmodel

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.TabWebViewManager
import com.aeron.browser.data.db.AppDatabase
import com.aeron.browser.data.repository.HistoryRepository
import com.aeron.browser.data.settings.SettingsDataStore
import com.aeron.browser.model.SearchEngines
import com.aeron.browser.model.Tab
import com.aeron.browser.util.BackAction
import com.aeron.browser.util.UrlUtils
import com.aeron.browser.util.decideBackAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the list of open tabs and the navigation state for the active tab. One
 * instance is shared across the whole app (activity-scoped).
 */
class BrowserViewModel(app: Application) : AndroidViewModel(app),
    TabWebViewManager.BrowserEvents {

    private val historyRepo = HistoryRepository(AppDatabase.getDatabase(app))
    private val settings = SettingsDataStore(app)
    private val tabManager: TabWebViewManager
        get() = getApplication<AERONApplication>().tabManager

    private val _searchEngineId = MutableStateFlow("google")
    val searchEngineId = _searchEngineId

    val tabs: SnapshotStateList<Tab> = mutableStateListOf(Tab())
    var currentTabId = mutableStateOf(tabs.first().id)
        private set

    var canGoBack = mutableStateOf(false)
        private set
    var canGoForward = mutableStateOf(false)
        private set
    var progress = mutableStateOf(0)
        private set
    var isLoading = mutableStateOf(false)
        private set
    var loadError = mutableStateOf<String?>(null)
        private set
    var blockedCount = mutableStateOf(0L)
        private set

    /**
     * Bumped whenever a tab's WebView must be rebuilt from scratch (e.g. its
     * renderer died). Used as part of the Compose `key` for the AndroidView so
     * the dead view is replaced with a fresh one.
     */
    var webViewGeneration = mutableStateOf(0)
        private set

    val currentTab: Tab?
        get() = tabs.firstOrNull { it.id == currentTabId.value }

    init {
        tabManager.events = this
        viewModelScope.launch {
            settings.searchEngineId.collect { _searchEngineId.value = it }
        }
    }

    fun newTab(incognito: Boolean = false) {
        val t = Tab(isIncognito = incognito)
        tabs.add(t)
        currentTabId.value = t.id
    }

    fun selectTab(id: String) {
        val old = currentTabId.value
        if (old != id) tabManager.pause(old)
        currentTabId.value = id
        tabManager.resume(id)
        syncNavigationState()
    }

    fun closeTab(id: String) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        tabs.removeAt(index)
        tabManager.destroy(id)
        if (tabs.isEmpty()) tabs.add(Tab())
        if (currentTabId.value == id) {
            currentTabId.value = tabs.getOrNull(index.coerceAtMost(tabs.lastIndex))?.id
                ?: tabs.last().id
        }
        syncNavigationState()
    }

    /** Load a URL (or search query) in the current tab, creating one if needed. */
    fun navigate(input: String) {
        val engine = SearchEngines.byId(currentSearchEngineId())
        val url = UrlUtils.normalize(input, engine)
        val tab = currentTab ?: run { newTab(); currentTab!! }
        val idx = tabs.indexOfFirst { it.id == tab.id }
        tabs[idx] = tab.copy(url = url, onHome = false)
        loadError.value = null
        tabManager.load(tab.copy(url = url, onHome = false), url)
        syncNavigationState()
    }

    /** Clear the active tab's URL so the Home overlay is shown. */
    fun goHome() {
        val tab = currentTab ?: return
        val idx = tabs.indexOfFirst { it.id == tab.id }
        tabs[idx] = tab.copy(url = "", title = "", onHome = true)
        syncNavigationState()
    }

    fun goBack() {
        val id = currentTabId.value
        if (tabManager.canGoBack(id)) {
            tabManager.goBack(id)
            syncNavigationState()
        }
    }

    fun goForward() {
        val id = currentTabId.value
        if (tabManager.canGoForward(id)) {
            tabManager.goForward(id)
            syncNavigationState()
        }
    }

    fun reload() = tabManager.reload(currentTabId.value)
    fun stop() = tabManager.stopLoading(currentTabId.value)

    /** True when the active tab is on the Home overlay (no web page loaded). */
    val isOnHome: Boolean
        get() = currentTab?.onHome ?: true

    /**
     * System Back press handling, following the required order:
     *   1. collapse an expanded address bar (handled by the UI layer),
     *   2. if on a web page and the WebView can go back -> goBack;
     *   3. if on a web page -> return to Home;
     *   4. if already on Home -> move the task to the background.
     * Returns true if the app consumed the back press (so no further handling).
     */
    fun handleSystemBack(): Boolean {
        val tab = currentTab ?: return false
        return when (
            decideBackAction(
                addressBarExpanded = false, // the UI collapses the bar before calling this
                canGoBack = tabManager.canGoBack(tab.id),
                onHome = tab.onHome,
            )
        ) {
            BackAction.GO_BACK -> {
                tabManager.goBack(tab.id)
                syncNavigationState()
                true
            }
            BackAction.GO_HOME -> {
                goHome()
                true
            }
            else -> false // caller should moveTaskToBack
        }
    }

    // --- TabWebViewManager.BrowserEvents ---
    override fun onUrlChanged(tabId: String, url: String) {
        // A new page is starting to load, so any previous error overlay can go.
        if (tabId == currentTabId.value) loadError.value = null
        updateTab(tabId) { it.copy(url = url) }
        if (tabId == currentTabId.value) syncNavigationState()
    }

    override fun onRenderProcessGone(tabId: String) {
        if (tabId == currentTabId.value) {
            loadError.value = "render_gone"
            // Force the AndroidView to rebuild with a fresh WebView. getOrCreate
            // will create a new one because onRenderProcessGone already removed
            // the dead instance from the manager.
            webViewGeneration.value++
        }
    }

    override fun onTitleChanged(tabId: String, title: String) {
        updateTab(tabId) { it.copy(title = title) }
    }

    override fun onProgress(tabId: String, value: Int) {
        if (tabId == currentTabId.value) {
            progress.value = value
            isLoading.value = value < 100
        }
    }

    override fun onPageFinished(tabId: String, url: String) {
        if (tabId == currentTabId.value) {
            blockedCount.value = AdblockManager.blockedCount()
            syncNavigationState()
        }
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        if (!tab.isIncognito) {
            viewModelScope.launch(Dispatchers.IO) {
                historyRepo.insert(
                    com.aeron.browser.data.entity.HistoryEntity(
                        url = url,
                        title = tab.title,
                        visitTime = System.currentTimeMillis(),
                    )
                )
            }
        }
    }

    override fun onError(tabId: String) {
        if (tabId == currentTabId.value) loadError.value = "connection_error"
    }

    private fun syncNavigationState() {
        val id = currentTabId.value
        // Back navigation is only offered while on a real web page; when the tab
        // is on Home there is nowhere to go back to (Back then minimises).
        canGoBack.value = tabManager.canGoBack(id) && !(currentTab?.onHome ?: true)
        canGoForward.value = tabManager.canGoForward(id)
    }

    private fun updateTab(id: String, transform: (Tab) -> Tab) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx >= 0) tabs[idx] = transform(tabs[idx])
    }

    private fun currentSearchEngineId(): String = _searchEngineId.value
}
