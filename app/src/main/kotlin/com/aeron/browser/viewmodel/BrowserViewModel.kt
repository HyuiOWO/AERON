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
import com.aeron.browser.data.session.SessionDataStore
import com.aeron.browser.data.session.SessionMigration
import com.aeron.browser.model.Tab
import uniffi.aeron_core.Action
import uniffi.aeron_core.BackAction
import uniffi.aeron_core.BrowserSession
import uniffi.aeron_core.Effect
import uniffi.aeron_core.Storage
import uniffi.aeron_core.TabState
import uniffi.aeron_core.UiState
import uniffi.aeron_core.Update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Thin bridge between the Compose UI / WebView and the Rust core. It owns no tab
 * or navigation business logic: every decision (create/close/select tab,
 * navigate, Back policy, session save/restore, address-bar state) is made by the
 * `BrowserSession` Rust object, which it mirrors into [uiState]. The ViewModel
 * only forwards events to Rust, executes the WebView side-effects the core
 * cannot, and keeps Compose-observable mirrors of [uiState] for the few widgets
 * that read granular state.
 */
class BrowserViewModel(app: Application) : AndroidViewModel(app),
    TabWebViewManager.BrowserEvents {

    private val storage: Storage = (app as AERONApplication).storage
    private val sessionStore = SessionDataStore(app)
    /** Single source of truth for tab/session/navigation state (Rust-owned). */
    private val session = BrowserSession()

    private val _searchEngineId = MutableStateFlow(storage.getSetting("search_engine") ?: "google")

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
    var isReady = mutableStateOf(false)
        private set
    /** Bumped when a tab's WebView must be rebuilt (e.g. renderer died). */
    var webViewGeneration = mutableStateOf(0)
        private set

    /** Mirror of the Rust session, for any UI that wishes to render it directly. */
    val uiState: MutableStateFlow<UiState> = MutableStateFlow(pullUiState())

    val currentTab: Tab?
        get() = tabs.firstOrNull { it.id == currentTabId.value }

    private val tabManager: TabWebViewManager
        get() = getApplication<AERONApplication>().tabManager

    init {
        tabManager.events = this
        // Hand the Rust session a Storage handle so it records history on
        // PageFinished without Kotlin round-tripping through the FFI per page.
        session.setStorage(storage)
        viewModelScope.launch(Dispatchers.IO) {
            _searchEngineId.value = storage.getSetting("search_engine") ?: "google"
            try {
                // One-time v0.5.3 session migration, on IO (v0.5.7: replaces the
                // old runBlocking on the main thread in Application.onCreate).
                // Idempotent + never throws; must finish before load() so an
                // upgrading user's tabs are restored on this very launch.
                runCatching { SessionMigration.run(app) }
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

    private fun TabState.toKotlin() = Tab(id, url, title, isIncognito, onHome)

    /** Build the Kotlin [UiState] from the granular Rust accessors (no extra FFI method). */
    private fun pullUiState(): UiState = UiState(
        session.tabs(),
        session.selectedTabId(),
        session.onHome(),
        session.displayUrl(),
        session.addressExpanded(),
        session.addressText(),
        session.canGoBackActive(),
    )

    /** Mirror a tab list into the Compose-observable list (diff-by-id, no clear()). */
    private fun syncTabs() {
        val map = session.tabs().associateBy { it.id }
        tabs.filter { it.id !in map }.forEach { tabs.remove(it) }
        for (ts in map.values) {
            val k = ts.toKotlin()
            val pos = tabs.indexOfFirst { it.id == k.id }
            if (pos >= 0) { if (tabs[pos] != k) tabs[pos] = k } else tabs.add(k)
        }
        uiState.value = pullUiState()
    }

    private fun syncNavigationState() {
        val id = currentTabId.value
        session.setCanGoBack(tabManager.canGoBack(id))
        canGoBack.value = session.canGoBackActive()
        canGoForward.value = tabManager.canGoForward(id)
        uiState.value = pullUiState()
    }

    /** Apply an [Update] from Rust: mirror tabs + run the one-shot [Effect]s. */
    private fun applyUpdate(u: Update) {
        currentTabId.value = u.state.selectedTabId
        syncTabs()
        canGoBack.value = u.state.canGoBack
        for (e in u.effects) {
            when (e) {
                is Effect.LoadUrl -> { val t = currentTab ?: return; tabManager.load(t, e.url) }
                is Effect.GoBack -> tabManager.goBack(currentTabId.value)
                is Effect.GoForward -> tabManager.goForward(currentTabId.value)
                is Effect.Reload -> tabManager.reload(currentTabId.value)
                is Effect.Stop -> tabManager.stopLoading(currentTabId.value)
            }
        }
    }

    /** Persist the (non-incognito) session; clears the blob when nothing to save. */
    private fun persistSession() = viewModelScope.launch(Dispatchers.IO) {
        if (session.tabs().any { !it.isIncognito }) sessionStore.save(session.save())
        else sessionStore.clear()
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
        applyUpdate(session.dispatch(Action.Navigate(input, engineId())))
        persistSession()
    }

    /** Clear the active tab's URL so the Home overlay is shown. */
    fun goHome() {
        session.goHome(currentTabId.value)
        syncTabs()
        syncNavigationState()
        persistSession()
    }

    fun goBack() { applyUpdate(session.dispatch(Action.Back)); syncNavigationState() }
    fun goForward() = applyUpdate(session.dispatch(Action.Forward))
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
     *   4. if already on Home -> return false (caller should minimise the app).
     * Returns true if the app consumed the back press.
     */
    fun handleSystemBack(): Boolean {
        val tab = currentTab ?: return false
        return when (session.decideBackAction(false)) {
            BackAction.GO_BACK -> { tabManager.goBack(tab.id); syncNavigationState(); true }
            BackAction.GO_HOME -> { goHome(); true }
            else -> false
        }
    }

    // --- TabWebViewManager.BrowserEvents ---
    override fun onUrlChanged(tabId: String, url: String) {
        session.setPageUrl(tabId, url)
        if (tabId == currentTabId.value) { loadError.value = null; syncTabs(); syncNavigationState() }
    }

    override fun onRenderProcessGone(tabId: String) {
        if (tabId == currentTabId.value) { loadError.value = "render_gone"; webViewGeneration.value++ }
    }

    override fun onTitleChanged(tabId: String, title: String) {
        session.setTitle(tabId, title)
        if (tabId == currentTabId.value) syncTabs()
    }

    override fun onProgress(tabId: String, value: Int) {
        if (tabId == currentTabId.value) { progress.value = value; isLoading.value = value < 100 }
    }

    override fun onPageFinished(tabId: String, url: String) {
        if (tabId == currentTabId.value) {
            blockedCount.value = AdblockManager.blockedCount()
            syncNavigationState()
        }
        // History is written by Rust on PageFinished (via dispatch), so the core
        // owns the data decision; Kotlin only forwards the event.
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            session.dispatch(Action.PageFinished(url, tab.title, tab.isIncognito))
        }
    }

    override fun onError(tabId: String) {
        if (tabId == currentTabId.value) loadError.value = "connection_error"
    }

    private fun engineId(): String = storage.getSetting("search_engine") ?: _searchEngineId.value
}
