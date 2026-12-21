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
import com.aeron.browser.data.entity.HistoryEntity
import com.aeron.browser.data.session.SessionDataStore
import com.aeron.browser.model.Tab
import uniffi.aeron_core.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.aeron_core.Action
import uniffi.aeron_core.BackAction
import uniffi.aeron_core.BrowserSession
import uniffi.aeron_core.Effect
import uniffi.aeron_core.TabState
import uniffi.aeron_core.UiState
import uniffi.aeron_core.Update

/**
 * Thin bridge between the Compose UI / WebView and the Rust core. It owns no tab
 * or navigation business logic of its own: every decision (create/close/select
 * tab, navigate, Back policy, session save/restore, address-bar state) is made
 * by the `BrowserSession` Rust object. This ViewModel only forwards events to it,
 * mirrors the returned [TabState] list into a Compose-observable list for
 * rendering, and executes the WebView side-effects the Rust core cannot (loading
 * a URL, going back, pausing/resuming, …).
 *
 * NOTE: UniFFI exposes the UDL `snake_case` interface as `camelCase` Kotlin
 * methods (e.g. `new_tab` -> `newTab`, `decide_back_action` -> `decideBackAction`),
 * and flat enums as SHOUTY_SNAKE_CASE entries (`BackAction.GO_BACK`).
 */
class BrowserViewModel(app: Application) : AndroidViewModel(app),
    TabWebViewManager.BrowserEvents {

    private val storage: Storage = (app as AERONApplication).storage
    private val sessionStore = SessionDataStore(app)

    /** Single source of truth for tab/session/navigation state (Rust-owned). */
    private val session = BrowserSession()

    private val _searchEngineId = MutableStateFlow("google")
    val searchEngineId = _searchEngineId

    val tabs: SnapshotStateList<Tab> = mutableStateListOf()
    var currentTabId = mutableStateOf(session.selectedTabId())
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
     * True once the saved session has been restored. The UI shows a short
     * loading screen until this flips, so restored tabs never flash empty.
     */
    var isReady = mutableStateOf(false)
        private set

    /** Bumped when a tab's WebView must be rebuilt (e.g. renderer died). */
    var webViewGeneration = mutableStateOf(0)
        private set

    val currentTab: Tab?
        get() = tabs.firstOrNull { it.id == currentTabId.value }

    private val tabManager: TabWebViewManager
        get() = getApplication<AERONApplication>().tabManager

    init {
        tabManager.events = this
        // Hand the Rust session a Storage handle so it can record history on
        // PageFinished (see AeronCore dispatch) without Kotlin round-tripping.
        session.setStorage(storage)
        viewModelScope.launch(Dispatchers.IO) {
            _searchEngineId.value = storage.getSetting("search_engine") ?: "google"
        }
        // Restore the previous session on a background thread, then reveal the UI.
        // We deliberately do NOT mirror a default tab first — that would flash a
        // placeholder tab before the real session appears. A short loading
        // screen (browserVm.isReady) covers the gap instead.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                sessionStore.load()?.let { session.restore(it) }
            } finally {
                withContext(Dispatchers.Main) {
                    currentTabId.value = session.selectedTabId()
                    syncTabs()
                    syncNavigationState()
                    isReady.value = true
                }
            }
        }
    }

    private fun TabState.toKotlin(): Tab =
        Tab(id = id, url = url, title = title, isIncognito = isIncognito, onHome = onHome)

    /**
     * Mirror a tab list (from the Rust session or a `UiState`) into the
     * Compose-observable list using a diff-by-id update: drop tabs that
     * disappeared, update existing tabs in place, and append new ones. We never
     * `clear()` the whole list — doing so briefly empties the UI and flashes the
     * Home overlay / empty tabs.
     */
    private fun mirrorTabs(incoming: List<TabState>) {
        val map = incoming.associateBy { it.id }
        tabs.map { it.id }.filter { it !in map }.forEach { gone ->
            tabs.removeIf { it.id == gone }
        }
        for (ts in incoming) {
            val k = ts.toKotlin()
            val pos = tabs.indexOfFirst { it.id == k.id }
            if (pos >= 0) {
                if (tabs[pos] != k) tabs[pos] = k
            } else {
                tabs.add(k)
            }
        }
    }

    private fun syncTabs() = mirrorTabs(session.tabs())

    /**
     * Apply a [Update] returned by the Rust core: mirror the tab list into the
     * Compose-observable list and execute the one-shot [Effect]s (WebView/OS ops
     * the Rust core cannot do itself, e.g. loading a URL or going back).
     */
    private fun applyUpdate(u: Update) {
        currentTabId.value = u.state.selectedTabId
        mirrorTabs(u.state.tabs)
        canGoBack.value = u.state.canGoBack
        for (e in u.effects) {
            when (e) {
                is Effect.LoadUrl -> {
                    val tab = currentTab ?: return
                    tabManager.load(tab, e.url)
                }
                is Effect.GoBack -> tabManager.goBack(currentTabId.value)
                is Effect.GoForward -> tabManager.goForward(currentTabId.value)
                is Effect.Reload -> tabManager.reload(currentTabId.value)
                is Effect.Stop -> tabManager.stopLoading(currentTabId.value)
            }
        }
    }

    /** Persist the (non-incognito) session; clears the blob when nothing to save. */
    private fun persistSession() {
        viewModelScope.launch(Dispatchers.IO) {
            if (session.tabs().any { !it.isIncognito }) {
                sessionStore.save(session.save())
            } else {
                sessionStore.clear()
            }
        }
    }

    fun newTab(incognito: Boolean = false) {
        applyUpdate(session.dispatch(Action.NewTab(incognito)))
        persistSession()
    }

    fun selectTab(id: String) {
        val old = currentTabId.value
        if (old != id) tabManager.pause(old)
        applyUpdate(session.dispatch(Action.SwitchTab(id)))
        tabManager.resume(id)
        persistSession()
    }

    fun closeTab(id: String) {
        applyUpdate(session.dispatch(Action.CloseTab(id)))
        tabManager.destroy(id)
        persistSession()
    }

    /** Load a URL (or search query) in the current tab, creating one if needed. */
    fun navigate(input: String) {
        applyUpdate(session.dispatch(Action.Navigate(input, currentSearchEngineId())))
        persistSession()
    }

    /** Clear the active tab's URL so the Home overlay is shown. */
    fun goHome() {
        val id = currentTabId.value
        session.goHome(id)
        syncTabs()
        syncNavigationState()
        persistSession()
    }

    fun goBack() {
        applyUpdate(session.dispatch(Action.Back))
        syncNavigationState()
    }

    fun goForward() {
        applyUpdate(session.dispatch(Action.Forward))
    }

    fun reload() = applyUpdate(session.dispatch(Action.Reload))
    fun stop() = tabManager.stopLoading(currentTabId.value)

    /** True when the active tab is on the Home overlay (no web page loaded). */
    val isOnHome: Boolean
        get() = currentTab?.onHome ?: true

    /**
     * System Back press handling, following the required order:
     *   1. collapse an expanded address bar (handled by the UI layer first),
     *   2. if on a web page and the WebView can go back -> goBack;
     *   3. if on a web page -> return to Home;
     *   4. if already on Home -> move the task to the background.
     * Returns true if the app consumed the back press.
     */
    fun handleSystemBack(): Boolean {
        val tab = currentTab ?: return false
        return when (session.decideBackAction(false)) {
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
        session.setPageUrl(tabId, url)
        if (tabId == currentTabId.value) loadError.value = null
        if (tabId == currentTabId.value) {
            syncTabs()
            syncNavigationState()
        }
    }

    override fun onRenderProcessGone(tabId: String) {
        if (tabId == currentTabId.value) {
            loadError.value = "render_gone"
            // Force the AndroidView to rebuild with a fresh WebView.
            webViewGeneration.value++
        }
    }

    override fun onTitleChanged(tabId: String, title: String) {
        session.setTitle(tabId, title)
        if (tabId == currentTabId.value) syncTabs()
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
        // History is now written by Rust on PageFinished (via dispatch) so the
        // core owns the data decision; Kotlin only forwards the event. Run off
        // the UI thread to avoid a synchronous DB write on the WebView callback.
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            session.dispatch(Action.PageFinished(url, tab.title, tab.isIncognito))
        }
    }

    override fun onError(tabId: String) {
        if (tabId == currentTabId.value) loadError.value = "connection_error"
    }

    private fun syncNavigationState() {
        val id = currentTabId.value
        // The WebView is the source of truth for canGoBack; feed it into the
        // Rust session so the Back policy can decide correctly.
        session.setCanGoBack(tabManager.canGoBack(id))
        canGoBack.value = session.canGoBackActive()
        canGoForward.value = tabManager.canGoForward(id)
    }

    private fun currentSearchEngineId(): String =
        storage.getSetting("search_engine") ?: _searchEngineId.value
}
