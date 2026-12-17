package com.aeron.browser.viewmodel

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.TabWebViewManager
import com.aeron.browser.data.db.AppDatabase
import com.aeron.browser.data.repository.HistoryRepository
import com.aeron.browser.data.session.SessionDataStore
import com.aeron.browser.data.settings.SettingsDataStore
import com.aeron.browser.model.SearchEngines
import com.aeron.browser.model.Tab
import com.aeron.browser.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Owns the list of open tabs and the navigation state for the active tab. One
 * instance is shared across the whole app (activity-scoped).
 */
class BrowserViewModel(app: Application) : AndroidViewModel(app),
    TabWebViewManager.BrowserEvents {

    private val historyRepo = HistoryRepository(AppDatabase.getDatabase(app))
    private val settings = SettingsDataStore(app)
    private val sessionStore = SessionDataStore(app)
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
        // Restore the last session (non-incognito tabs only) and then persist the
        // tab set on every subsequent change so it survives a process death.
        viewModelScope.launch {
            sessionStore.load()?.takeIf { it.tabs.isNotEmpty() }?.let { saved ->
                tabs.clear()
                tabs.addAll(saved.tabs)
                currentTabId.value = saved.selectedTabId ?: saved.tabs.first().id
                syncNavigationState()
            }
            snapshotFlow { tabs.toList() to currentTabId.value }
                .collectLatest { (list, sel) -> sessionStore.save(list, sel) }
        }
    }

    fun newTab(incognito: Boolean = false) {
        val t = Tab(isIncognito = incognito)
        tabs.add(t)
        currentTabId.value = t.id
    }

    fun selectTab(id: String) {
        currentTabId.value = id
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
        tabs[idx] = tab.copy(url = url)
        loadError.value = null
        tabManager.load(tab.copy(url = url), url)
        syncNavigationState()
    }

    /** Clear the active tab's URL so the Home overlay is shown. */
    fun goHome() {
        val tab = currentTab ?: return
        val idx = tabs.indexOfFirst { it.id == tab.id }
        tabs[idx] = tab.copy(url = "", title = "")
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
        canGoBack.value = tabManager.canGoBack(id)
        canGoForward.value = tabManager.canGoForward(id)
    }

    private fun updateTab(id: String, transform: (Tab) -> Tab) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx >= 0) tabs[idx] = transform(tabs[idx])
    }

    private fun currentSearchEngineId(): String = _searchEngineId.value
}
