package com.aeron.browser.viewmodel

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aeron.browser.AERONApplication
import com.aeron.browser.browser.TabWebViewManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.aeron_core.*
import java.io.File

// Thin bridge between Compose/WebView and the Rust BrowserSession. Every
// decision (tabs, navigation, load state, back policy, history) lives in Rust
// behind dispatch(Action); this class only forwards events, mirrors UiState
// into Compose snapshot state, persists the session file on IO, and executes
// the returned Effects on the WebView. Tab metadata is Rust TabState directly.
class BrowserViewModel(app: Application) : AndroidViewModel(app), TabWebViewManager.BrowserEvents {

    private val storage = (app as AERONApplication).storage
    private val session = BrowserSession()
    private val sessionFile = File(app.filesDir, "aeron_session.json")

    val tabs: SnapshotStateList<TabState> = mutableStateListOf()
    val tabGroups: SnapshotStateList<TabGroup> = mutableStateListOf()
    val uiState: MutableStateFlow<UiState> = MutableStateFlow(pullUiState())
    val currentTabId = mutableStateOf(session.selectedTabId())
    val canGoBack = mutableStateOf(false); val canGoForward = mutableStateOf(false)
    val progress = mutableStateOf(0); val isLoading = mutableStateOf(false)
    val loadError = mutableStateOf<String?>(null); val webViewGeneration = mutableStateOf(0L)
    val addressCompact = mutableStateOf(false); val closedCount = mutableStateOf(0); val sortMode = mutableStateOf("recent")
    val isReady = mutableStateOf(false)

    val currentTab: TabState? get() = tabs.firstOrNull { it.id == currentTabId.value }
    private val tabManager get() = getApplication<AERONApplication>().tabManager

    init {
        tabManager.events = this
        session.setStorage(storage) // Rust writes history on PageFinished.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { if (sessionFile.exists()) session.restore(sessionFile.readText()) }
            withContext(Dispatchers.Main) {
                uiState.value = pullUiState(); currentTabId.value = session.selectedTabId()
                syncTabs(session.tabs()); canGoBack.value = session.canGoBackActive()
                tabGroups.addAll(uiState.value.groups); closedCount.value = uiState.value.closedCount
                sortMode.value = uiState.value.sortMode; isReady.value = true
            }
        }
    }

    // Snapshot for init/post-restore; load fields are Rust-side defaults at
    // both moments (live values arrive via dispatch Updates in applyUpdate).
    private fun pullUiState(): UiState = UiState(
        session.tabs(), session.selectedTabId(), session.onHome(), session.displayUrl(),
        session.addressExpanded(), session.addressText(), session.canGoBackActive(), 0, false, "", false, 0,
        session.closedCount(), session.sortMode(), session.groups(), session.addressCompact())

    private fun syncTabs(list: List<TabState>) {
        val map = list.associateBy { it.id }
        tabs.removeAll { it.id !in map }
        for (ts in map.values) {
            val i = tabs.indexOfFirst { it.id == ts.id }
            if (i >= 0) { if (tabs[i] != ts) tabs[i] = ts } else tabs.add(ts) }
    }

    private fun applyUpdate(u: Update) {
        val s = u.state
        uiState.value = s
        currentTabId.value = s.selectedTabId
        canGoBack.value = s.canGoBack; canGoForward.value = s.canGoForward; loadError.value = s.loadError.takeIf { it.isNotEmpty() }
        progress.value = s.progress; isLoading.value = s.isLoading; webViewGeneration.value = s.generation
        closedCount.value = s.closedCount; sortMode.value = s.sortMode; addressCompact.value = s.addressCompact
        tabGroups.clear(); tabGroups.addAll(s.groups); syncTabs(s.tabs)
        for (e in u.effects) when (e) {
            is Effect.LoadUrl -> currentTab?.let { tabManager.load(it, e.url) }
            is Effect.GoBack -> tabManager.goBack(currentTabId.value)
            is Effect.GoForward -> tabManager.goForward(currentTabId.value)
            is Effect.Reload -> tabManager.reload(currentTabId.value)
            is Effect.Stop -> tabManager.stopLoading(currentTabId.value)
            is Effect.CaptureThumbnail -> tabManager.captureThumbnail(e.id, e.thumbKey)
        }
    }

    private fun persistSession() = viewModelScope.launch(Dispatchers.IO) {
        runCatching { if (session.tabs().any { !it.isIncognito }) sessionFile.writeText(session.save()) else sessionFile.delete() } }

    fun newTab(incognito: Boolean = false) =
        applyUpdate(session.dispatch(Action.NewTab(incognito))).also { persistSession() }

    fun selectTab(id: String) {
        if (currentTabId.value != id) tabManager.pause(currentTabId.value)
        applyUpdate(session.dispatch(Action.SwitchTab(id)))
        tabManager.resume(id); persistSession()
    }

    fun closeTab(id: String) =
        applyUpdate(session.dispatch(Action.CloseTab(id))).also { tabManager.destroy(id); persistSession() }

    fun navigate(input: String) = applyUpdate(
        session.dispatch(Action.Navigate(input, storage.getSetting("search_engine") ?: "google")),
    ).also { persistSession() }

    fun goHome() = applyUpdate(session.dispatch(Action.GoHome)).also { persistSession() }
    fun goBack() = applyUpdate(session.dispatch(Action.Back))
    fun goForward() = applyUpdate(session.dispatch(Action.Forward))
    fun reload() = applyUpdate(session.dispatch(Action.Reload))
    fun stop() = applyUpdate(session.dispatch(Action.Stop))
    fun clearLoadError() = applyUpdate(session.dispatch(Action.ClearLoadError))

    // v0.6.0 tab organization: pure forwards; Rust decides order/pins/groups.
    fun togglePin(id: String) = applyUpdate(session.dispatch(Action.TogglePin(id))).also { persistSession() }; fun closeOthers(id: String) = applyUpdate(session.dispatch(Action.CloseOthers(id))).also { persistSession() }
    fun closeAllTabs() = applyUpdate(session.dispatch(Action.CloseAll)).also { persistSession() }; fun restoreClosedTab() = applyUpdate(session.dispatch(Action.RestoreClosedTab)).also { persistSession() }
    fun sortTabs(mode: String) = applyUpdate(session.dispatch(Action.SortTabs(mode))).also { persistSession() }; fun moveTab(id: String, toIndex: Int) = applyUpdate(session.dispatch(Action.MoveTab(id, toIndex))).also { persistSession() }
    fun assignTabGroup(id: String, groupId: String) = applyUpdate(session.dispatch(Action.AssignTabGroup(id, groupId))).also { persistSession() }; fun deleteTabGroup(groupId: String) = applyUpdate(session.dispatch(Action.DeleteTabGroup(groupId))).also { persistSession() }
    fun newTabGroup(name: String): String = applyUpdate(session.dispatch(Action.NewTabGroup(name))).let { session.groups().lastOrNull()?.id ?: "" }

    fun handleSystemBack(): Boolean = currentTab?.let { tab ->
        when (session.decideBackAction(false)) {
            BackAction.GO_BACK -> { tabManager.goBack(tab.id); true }
            BackAction.GO_HOME -> { goHome(); true }
            else -> false
        }
    } ?: false

    // --- TabWebViewManager.BrowserEvents: forward only, Rust decides ---
    override fun onPageStarted(tabId: String, url: String) = applyUpdate(session.dispatch(Action.PageStarted(tabId, url)))

    override fun onUrlChanged(tabId: String, url: String) = applyUpdate(session.dispatch(Action.UrlChanged(tabId, url, tabManager.canGoBack(tabId), tabManager.canGoForward(tabId))))

    override fun onTitleChanged(tabId: String, title: String) = applyUpdate(session.dispatch(Action.TitleChanged(tabId, title)))

    override fun onProgress(tabId: String, value: Int) = applyUpdate(session.dispatch(Action.ProgressChanged(tabId, value)))

    override fun onPageFinished(tabId: String, url: String) = applyUpdate(session.dispatch(Action.PageFinished(tabId, url)))

    override fun onError(tabId: String) = applyUpdate(session.dispatch(Action.LoadError(tabId)))

    override fun onRenderProcessGone(tabId: String) = applyUpdate(session.dispatch(Action.RenderGone(tabId)))

    override fun onPageScrolled(tabId: String, y: Int) = applyUpdate(session.dispatch(Action.PageScrolled(tabId, y)))
}
