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

// Storage key of the serialized per-site permission store (v0.7.2 PR4):
// `origin|resource|decision` entries joined by ';', parsed by Rust.
private const val SITE_PERMISSIONS_KEY = "site_permissions"

class BrowserViewModel(app: Application) :
    AndroidViewModel(app),
    TabWebViewManager.BrowserEvents {
    private val storage = (app as AERONApplication).storage
    private val session = BrowserSession()
    private val sessionFile = File(app.filesDir, "aeron_session.json")

    val tabs: SnapshotStateList<TabState> = mutableStateListOf()
    val tabGroups: SnapshotStateList<TabGroup> = mutableStateListOf()
    val suggestions: SnapshotStateList<SuggestionRow> = mutableStateListOf()
    val tabSections: SnapshotStateList<TabSection> = mutableStateListOf()
    val thumbTick = mutableStateOf(0)
    val uiState: MutableStateFlow<UiState> = MutableStateFlow(pullUiState())
    val currentTabId = mutableStateOf(session.selectedTabId())
    private var suggestionJob: kotlinx.coroutines.Job? = null
    val canGoBack = mutableStateOf(false)
    val canGoForward = mutableStateOf(false)
    val progress = mutableStateOf(0)
    val isLoading = mutableStateOf(false)
    val loadError = mutableStateOf<String?>(null)
    val webViewGeneration = mutableStateOf(0L)
    val popupBlockedUrl = mutableStateOf("")
    val addressCompact = mutableStateOf(false)
    val closedCount = mutableStateOf(0)
    val sortMode = mutableStateOf("recent")
    val displayHost = mutableStateOf("")
    val focusAddressBar = mutableStateOf(0)

    // Find-in-page bar (v0.7.0), mirrored from Rust UiState.
    val findOpen = mutableStateOf(false)
    val findQuery = mutableStateOf("")
    val findCurrent = mutableStateOf(0)
    val findTotal = mutableStateOf(0)

    // Desktop mode (v0.7.0), mirrored from Rust UiState.
    val desktopMode = mutableStateOf(false)

    // Video fullscreen (v0.7.1), mirrored from Rust UiState.
    val videoFullscreen = mutableStateOf(false)
    val videoFullscreenTab = mutableStateOf("")

    // Picture-in-picture (v0.7.2), mirrored from Rust UiState. chromeVisible
    // is false in fullscreen and PiP; Compose renders no chrome then.
    val pipState = mutableStateOf(PipState.INACTIVE)
    val pipTabId = mutableStateOf("")
    val pipVideoOnly = mutableStateOf(false)
    val chromeVisible = mutableStateOf(true)
    val isReady = mutableStateOf(false)

    // Video UX (v0.7.2 PR3), mirrored from Rust UiState: the playback rate
    // the overlay speed chip shows, and whether the orientation lock is on
    // (the lock button highlights then).
    val videoSpeed = mutableStateOf(1.0f)
    val orientationLocked = mutableStateOf(false)

    // Per-site permission prompt (v0.7.2 PR4): while non-null, Compose
    // shows the allow/block dialog; the answer routes back to the WebView.
    data class PermissionPromptData(val origin: String, val resources: List<String>)

    val pendingPermission = mutableStateOf<PermissionPromptData?>(null)
    private var permissionAnswer: ((Boolean, Boolean) -> Unit)? = null

    val currentTab: TabState? get() = tabs.firstOrNull { it.id == currentTabId.value }
    private val tabManager get() = getApplication<AERONApplication>().tabManager

    init {
        tabManager.events = this
        tabManager.foregroundThumb =
            { currentTab?.takeIf { it.thumbKey.isNotEmpty() }?.let { it.id to it.thumbKey } }
        session.setStorage(storage) // Rust writes history on PageFinished.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { if (sessionFile.exists()) session.restore(sessionFile.readText()) }
            withContext(Dispatchers.Main) {
                uiState.value = pullUiState()
                currentTabId.value = session.selectedTabId()
                syncTabs(session.tabs())
                canGoBack.value = session.canGoBackActive()
                tabGroups.addAll(uiState.value.groups)
                tabSections.addAll(uiState.value.tabSections)
                closedCount.value =
                    uiState.value.closedCount
                sortMode.value = uiState.value.sortMode
                displayHost.value = uiState.value.displayHost
                findOpen.value = uiState.value.findOpen
                findQuery.value = uiState.value.findQuery
                findCurrent.value = uiState.value.findCurrent
                findTotal.value = uiState.value.findTotal
                desktopMode.value = uiState.value.desktopMode
                chromeVisible.value = uiState.value.chromeVisible
                tabManager.pipSourceTabId = currentTabId.value
                tabManager.setDesktopMode(currentTabId.value, uiState.value.desktopMode)
                // Video settings (v0.7.1 PR2) from Rust-backed storage; the
                // defaults here mirror StorageViewModel's exactly.
                tabManager.applyAllowAutoplay(
                    storage.getSetting("allow_autoplay")?.toBooleanStrictOrNull() ?: false,
                )
                tabManager.applyPipEnabled(
                    storage.getSetting("pip_enabled")?.toBooleanStrictOrNull() ?: true,
                )
                tabManager.applyFullscreenGestures(
                    storage.getSetting("fullscreen_gestures")?.toBooleanStrictOrNull() ?: true,
                )
                tabManager.applyVideoOrientationSetting(
                    storage.getSetting("video_orientation") ?: "auto",
                )
                isReady.value =
                    true
            }
        }
    }

    // Snapshot for init/post-restore; load fields are Rust-side defaults at
    // both moments (live values arrive via dispatch Updates in applyUpdate).
    private fun pullUiState(): UiState = UiState(
        tabs = session.tabs(),
        selectedTabId = session.selectedTabId(),
        onHome = session.onHome(),
        displayUrl = session.displayUrl(),
        addressExpanded = session.addressExpanded(),
        addressText = session.addressText(),
        canGoBack = session.canGoBackActive(),
        progress = 0,
        isLoading = false,
        loadError = "",
        canGoForward = false,
        generation = 0,
        closedCount = session.closedCount(),
        sortMode = session.sortMode(),
        groups = session.groups(),
        addressCompact = session.addressCompact(),
        displayHost = session.displayHost(),
        tabSections = session.tabSections(),
        findOpen = false,
        findQuery = "",
        findCurrent = 0,
        findTotal = 0,
        desktopMode = session.desktopMode(),
        videoFullscreen = false,
        videoFullscreenTab = "",
        pipState = PipState.INACTIVE,
        pipTabId = "",
        pipVideoOnly = false,
        chromeVisible = true,
        videoSpeed = 1.0f,
        orientationLocked = false,
    )

    private fun syncTabs(list: List<TabState>) {
        val map = list.associateBy { it.id }
        tabs.removeAll { it.id !in map }
        for (ts in map.values) {
            val i = tabs.indexOfFirst { it.id == ts.id }
            if (i >= 0) {
                if (tabs[i] != ts) tabs[i] = ts
            } else {
                tabs.add(ts)
            }
        }
    }

    private fun applyUpdate(u: Update) {
        val s = u.state
        uiState.value = s
        currentTabId.value = s.selectedTabId
        canGoBack.value = s.canGoBack
        canGoForward.value = s.canGoForward
        loadError.value =
            s.loadError.takeIf { it.isNotEmpty() }
        progress.value = s.progress
        isLoading.value = s.isLoading
        webViewGeneration.value = s.generation
        closedCount.value = s.closedCount
        sortMode.value = s.sortMode
        addressCompact.value = s.addressCompact
        displayHost.value =
            s.displayHost
        findOpen.value = s.findOpen
        findQuery.value = s.findQuery
        findCurrent.value = s.findCurrent
        findTotal.value = s.findTotal
        desktopMode.value = s.desktopMode
        videoFullscreen.value = s.videoFullscreen
        videoFullscreenTab.value = s.videoFullscreenTab
        pipState.value = s.pipState
        pipTabId.value = s.pipTabId
        pipVideoOnly.value = s.pipVideoOnly
        chromeVisible.value = s.chromeVisible
        videoSpeed.value = s.videoSpeed
        orientationLocked.value = s.orientationLocked
        tabManager.pipSourceTabId = s.selectedTabId
        tabGroups.clear()
        tabGroups.addAll(s.groups)
        tabSections.clear()
        tabSections.addAll(s.tabSections)
        syncTabs(s.tabs)
        for (e in u.effects) {
            when (e) {
                is Effect.LoadUrl -> currentTab?.let { tabManager.load(it, e.url) }
                is Effect.GoBack -> tabManager.goBack(currentTabId.value)
                is Effect.GoForward -> tabManager.goForward(currentTabId.value)
                is Effect.Reload -> tabManager.reload(currentTabId.value)
                is Effect.Stop -> tabManager.stopLoading(currentTabId.value)
                is Effect.CaptureThumbnail -> tabManager.captureThumbnail(e.id, e.thumbKey)
                is Effect.ScheduleCapture -> tabManager.scheduleCapture(e.id, e.thumbKey)
                is Effect.FocusAddressBar -> focusAddressBar.value += 1
                is Effect.FindInPage -> tabManager.findInPage(currentTabId.value, e.queries)
                is Effect.FindNext -> tabManager.findNextInPage(currentTabId.value, true)
                is Effect.FindPrevious -> tabManager.findNextInPage(currentTabId.value, false)
                is Effect.ClearFind -> tabManager.clearFind(currentTabId.value)
                is Effect.ApplyDesktopMode -> tabManager.setDesktopMode(currentTabId.value, e.enabled)
                is Effect.ExitFullscreen -> tabManager.exitFullscreen()
                is Effect.KeepFullscreenView -> {
                    // Rust says the fullscreen overlay survives into PiP;
                    // Kotlin deliberately does nothing here (v0.7.2 fix).
                }
                is Effect.StopVideo -> tabManager.stopPipVideo(e.tabId)
                is Effect.EndVideoOnly -> tabManager.endVideoOnlyPip(e.tabId)
                is Effect.ApplyPlaybackRate -> tabManager.applyPlaybackRate(e.rate)
                is Effect.ApplyOrientation -> tabManager.applyOrientationSetting(e.value)
            }
        }
    }

    private fun persistSession() = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            if (session.tabs().any { !it.isIncognito }) {
                sessionFile.writeText(
                    session.save(),
                )
            } else {
                sessionFile.delete()
            }
        }
    }

    fun newTab(incognito: Boolean = false) =
        applyUpdate(session.dispatch(Action.NewTab(incognito))).also { persistSession() }

    fun selectTab(id: String) {
        if (currentTabId.value != id) tabManager.pause(currentTabId.value)
        applyUpdate(session.dispatch(Action.SwitchTab(id)))
        tabManager.resume(id)
        persistSession()
    }

    fun closeTab(id: String) = applyUpdate(session.dispatch(Action.CloseTab(id))).also {
        tabManager.destroy(id)
        persistSession()
    }

    fun navigate(input: String) = applyUpdate(
        session.dispatch(Action.Navigate(input, storage.getSetting("search_engine") ?: "google")),
    ).also { persistSession() }

    // External VIEW/SEND payloads (v0.7.2): Rust normalizes (URL vs
    // search text) and loads into the selected tab, cold or warm.
    fun openExternalUrl(input: String) = applyUpdate(
        session.dispatch(
            Action.OpenExternalUrl(input, storage.getSetting("search_engine") ?: "google"),
        ),
    ).also { persistSession() }

    fun goHome() = applyUpdate(session.dispatch(Action.GoHome)).also { persistSession() }

    fun goBack() = applyUpdate(session.dispatch(Action.Back))

    fun goForward() = applyUpdate(session.dispatch(Action.Forward))

    fun reload() = applyUpdate(session.dispatch(Action.Reload))

    fun reloadWithoutBlocking() {
        currentTab?.url?.takeIf { it.isNotBlank() }?.let { AdblockManager.bypassPage(it) }
        reload()
    }

    private fun currentHost(): String? = currentTab
        ?.url
        ?.takeIf {
            it.isNotBlank()
        }?.let { it.substringAfter("://").substringBefore('/').substringBefore(':') }

    fun blockedCountForCurrent(): Long = currentHost()?.let { AdblockManager.blockedCountFor(it) } ?: 0L

    fun blockedDomainsForCurrent(): List<Pair<String, Long>> =
        currentHost()?.let { AdblockManager.blockedDomainsFor(it) } ?: emptyList()

    fun disableSiteBlocking() {
        currentHost()?.let { AdblockManager.addWhitelist(it) }
        reload()
    }

    fun siteBlockingDisabled(): Boolean =
        currentTab?.url?.takeIf { it.isNotBlank() }?.let { AdblockManager.isWhitelisted(it) } ?: false

    fun enableSiteBlocking() {
        currentHost()?.let { AdblockManager.removeWhitelist(it) }
        reload()
    }

    fun stop() = applyUpdate(session.dispatch(Action.Stop))

    fun clearLoadError() = applyUpdate(session.dispatch(Action.ClearLoadError))

    // v0.6.0 tab organization: pure forwards; Rust decides order/pins/groups.
    fun togglePin(id: String) = applyUpdate(session.dispatch(Action.TogglePin(id))).also { persistSession() }

    fun closeOthers(id: String) = applyUpdate(session.dispatch(Action.CloseOthers(id))).also { persistSession() }

    fun closeAllTabs() = applyUpdate(session.dispatch(Action.CloseAll)).also { persistSession() }

    fun restoreClosedTab() = applyUpdate(session.dispatch(Action.RestoreClosedTab)).also { persistSession() }

    fun sortTabs(mode: String) = applyUpdate(session.dispatch(Action.SortTabs(mode))).also { persistSession() }

    fun moveTab(id: String, toIndex: Int) = applyUpdate(session.dispatch(Action.MoveTab(id, toIndex))).also {
        persistSession()
    }

    fun assignTabGroup(id: String, groupId: String) =
        applyUpdate(session.dispatch(Action.AssignTabGroup(id, groupId))).also {
            persistSession()
        }

    fun deleteTabGroup(groupId: String) = applyUpdate(session.dispatch(Action.DeleteTabGroup(groupId))).also {
        persistSession()
    }

    fun newTabGroup(name: String): String = applyUpdate(session.dispatch(Action.NewTabGroup(name))).let {
        session.groups().lastOrNull()?.id
            ?: ""
    }

    fun closeBlankTabs() {
        val before = tabs.map { it.id }.toSet()
        applyUpdate(session.dispatch(Action.CloseBlankTabs))
        before.forEach { id ->
            if (tabs.none {
                    it.id ==
                        id
                }
            ) {
                tabManager.destroy(id)
            }
        }
        persistSession()
    }

    fun addressQuery(query: String) {
        suggestionJob?.cancel()
        suggestionJob =
            viewModelScope.launch {
                kotlinx.coroutines.delay(120)
                val r = withContext(Dispatchers.IO) { storage.suggestions(query) }
                suggestions.clear()
                suggestions.addAll(r)
            }
    }

    fun handleSystemBack(): Boolean {
        val tab =
            currentTab ?: return false
        return when (session.decideBackAction(false)) {
            BackAction.EXIT_FULLSCREEN -> {
                tabManager.exitFullscreen()
                true
            }
            BackAction.GO_BACK -> {
                tabManager.goBack(tab.id)
                true
            }
            BackAction.GO_HOME -> {
                goHome()
                true
            }
            else -> false
        }
    }

    // --- TabWebViewManager.BrowserEvents: forward only, Rust decides ---
    override fun onPageStarted(tabId: String, url: String) =
        applyUpdate(session.dispatch(Action.PageStarted(tabId, url)))

    override fun onUrlChanged(tabId: String, url: String) = applyUpdate(
        session.dispatch(
            Action.UrlChanged(tabId, url, tabManager.canGoBack(tabId), tabManager.canGoForward(tabId)),
        ),
    )

    override fun onTitleChanged(tabId: String, title: String) =
        applyUpdate(session.dispatch(Action.TitleChanged(tabId, title)))

    override fun onProgress(tabId: String, value: Int) =
        applyUpdate(session.dispatch(Action.ProgressChanged(tabId, value)))

    override fun onPageFinished(tabId: String, url: String) =
        applyUpdate(session.dispatch(Action.PageFinished(tabId, url)))

    override fun onError(tabId: String) = applyUpdate(session.dispatch(Action.LoadError(tabId)))

    override fun onRenderProcessGone(tabId: String) = applyUpdate(session.dispatch(Action.RenderGone(tabId)))

    override fun onPopupBlocked(tabId: String, url: String) {
        if (tabId ==
            currentTabId.value
        ) {
            popupBlockedUrl.value = url
        }
    }

    fun allowPopupOnce() {
        tabManager.allowPopupOnce(currentTabId.value)
    }

    fun dismissPopup() {
        popupBlockedUrl.value =
            ""
    }

    // Find in page (v0.7.0): pure forwards; Rust owns the bar state and the
    // query-variant order, TabWebViewManager runs the platform find.
    fun openFind() = applyUpdate(session.dispatch(Action.OpenFind))

    fun closeFind() = applyUpdate(session.dispatch(Action.CloseFind))

    fun findQueryChanged(query: String) = applyUpdate(session.dispatch(Action.FindQueryChanged(query)))

    fun findNextMatch() = applyUpdate(session.dispatch(Action.FindNext))

    fun findPreviousMatch() = applyUpdate(session.dispatch(Action.FindPrevious))

    fun toggleDesktop() = applyUpdate(session.dispatch(Action.ToggleDesktop))

    // Video fullscreen (v0.7.1): pure forwards; Rust owns the marker and
    // Back priority, TabWebViewManager owns the platform overlay.
    fun exitFullscreen() = tabManager.exitFullscreen()

    // PiP menu entry (v0.7.1 PR2): the manager asks Rust before entering.
    fun enterPip() = tabManager.enterPipFor(currentTabId.value)

    // Picture-in-picture lifecycle (v0.7.2): pure forwards; Rust owns the
    // state machine and tells the manager whether to keep the overlay.
    override fun onPipEntering(tabId: String, videoOnly: Boolean) =
        applyUpdate(session.dispatch(Action.PipEntering(tabId, videoOnly)))

    override fun onPipEntered() = applyUpdate(session.dispatch(Action.PipEntered))

    override fun onPipExited(reason: String) = applyUpdate(session.dispatch(Action.PipExited(reason)))

    override fun onPageExitedFullscreen(tabId: String): Boolean {
        val u = session.dispatch(Action.PageExitedFullscreen)
        val keep = u.effects.any { it is Effect.KeepFullscreenView }
        applyUpdate(u)
        return keep
    }

    // Video UX buttons (v0.7.2 PR3): the overlay lacks Rust access, so it
    // reports through these callbacks and Rust decides the snapped rate /
    // locked axis; the resulting Apply* effects execute on the manager.
    override fun setVideoSpeed(speed: Float) = applyUpdate(session.dispatch(Action.SetSpeed(speed)))

    override fun toggleOrientationLock(setting: String, width: Int, height: Int) =
        applyUpdate(session.dispatch(Action.ToggleOrientationLock(setting, width, height)))

    // Per-site permissions (v0.7.2 PR4): decisions read the Rust-parsed
    // serialized store; a prompt supersedes (denies) any pending one.
    override fun permissionDecision(origin: String, resource: String): String =
        permissionDecision(
            storage.getSetting(SITE_PERMISSIONS_KEY) ?: "",
            origin,
            resource,
        )

    override fun onPermissionPrompt(
        origin: String,
        resources: List<String>,
        answer: (Boolean, Boolean) -> Unit,
    ) {
        permissionAnswer?.invoke(false, false)
        permissionAnswer = { granted, remember ->
            if (remember) {
                var serialized = storage.getSetting(SITE_PERMISSIONS_KEY) ?: ""
                val decision = if (granted) "allow" else "deny"
                for (resource in resources) {
                    serialized =
                        permissionWithDecision(serialized, origin, resource, decision)
                }
                storage.setSetting(SITE_PERMISSIONS_KEY, serialized)
            }
            answer(granted, false)
        }
        pendingPermission.value = PermissionPromptData(origin, resources)
    }

    fun answerPermission(granted: Boolean, remember: Boolean) {
        val answer = permissionAnswer
        permissionAnswer = null
        pendingPermission.value = null
        answer?.invoke(granted, remember)
    }

    // Print / save-as-PDF via the system print framework (v0.7.2 PR4).
    fun printPage() = tabManager.printPage(currentTabId.value)

    override fun onVideoFullscreenEntered(tabId: String) =
        applyUpdate(session.dispatch(Action.VideoFullscreenEntered(tabId)))

    override fun onVideoFullscreenExited(tabId: String) = applyUpdate(session.dispatch(Action.VideoFullscreenExited))

    // Swipe-to-switch (v0.7.0 PR3): Rust picks the adjacent tab.
    fun nextTab() = applyUpdate(session.dispatch(Action.NextTab))

    fun previousTab() = applyUpdate(session.dispatch(Action.PreviousTab))

    override fun onFindResult(tabId: String, current: Int, total: Int) =
        applyUpdate(session.dispatch(Action.FindResult(current, total)))

    override fun onPageScrolled(tabId: String, y: Int) = applyUpdate(session.dispatch(Action.PageScrolled(tabId, y)))

    override fun onThumbnailReady(tabId: String) {
        thumbTick.value +=
            1
    }
}
