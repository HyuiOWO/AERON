package com.aeron.browser.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.components.AddressBar
import com.aeron.browser.viewmodel.AdblockViewModel
import com.aeron.browser.viewmodel.BookmarkViewModel
import com.aeron.browser.viewmodel.BrowserViewModel

@Composable
fun BrowserScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
    adblockVm: AdblockViewModel,
    bookmarkVm: BookmarkViewModel,
) {
    val context = LocalContext.current
    val app = context.applicationContext as AERONApplication

    val tab = browserVm.currentTab
    val canGoBack by browserVm.canGoBack
    val canGoForward by browserVm.canGoForward
    val isLoading by browserVm.isLoading
    val progress by browserVm.progress
    val loadError by browserVm.loadError
    val blocked by adblockVm.blockedCount.collectAsStateWithLifecycle()
    val bookmarks by bookmarkVm.bookmarks.collectAsStateWithLifecycle()

    val isBookmarked = tab?.url?.let { u -> bookmarks.any { it.url == u } } ?: false
    val isSecure = (tab?.url ?: "").startsWith("https", ignoreCase = true)

    // Whether the address bar is expanded to the full-width edit mode.
    var addressExpanded by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Android Back: collapse the address bar first, then navigate back, else home.
    BackHandler(enabled = true) {
        if (addressExpanded) {
            addressExpanded = false
        } else if (browserVm.canGoBack.value) {
            browserVm.goBack()
        } else if ((tab?.url ?: "").isNotBlank()) {
            browserVm.goHome()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (tab == null || tab.url.isBlank()) {
                    HomeScreen(nav, browserVm, bookmarkVm)
                } else {
                    key(tab.id to browserVm.webViewGeneration.value) {
                        AndroidView(
                            factory = { ctx ->
                                val wv = app.tabManager.getOrCreate(tab)
                                // Detach from any previous AndroidView host before
                                // Compose re-attaches it (fixes "child already has a
                                // parent" crashes when switching tabs).
                                (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                                wv
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                if (loadError != null) {
                    val renderGone = loadError == "render_gone"
                    Column(
                        Modifier
                            .fillMaxSize()
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            if (renderGone) stringResource(R.string.renderer_gone) else stringResource(R.string.load_failed),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            if (renderGone) stringResource(R.string.renderer_gone_hint) else stringResource(R.string.load_failed_hint),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(16.dp))
                        TextButton(onClick = { browserVm.reload() }) { Text(stringResource(R.string.retry)) }
                        TextButton(onClick = { browserVm.loadError.value = null }) { Text(stringResource(R.string.close)) }
                    }
                }
            }

            // Bottom block: address bar + merged toolbar (one unit).
            // imePadding lifts the whole block above the soft keyboard when the
            // address bar is expanded.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 4.dp),
            ) {
                if (isLoading) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                    )
                }

                AddressBar(
                    url = tab?.url ?: "",
                    title = tab?.title,
                    isSecure = isSecure,
                    isLoading = isLoading,
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                    blockedCount = blocked.toInt(),
                    tabCount = browserVm.tabs.size,
                    isBookmarked = isBookmarked,
                    expanded = addressExpanded,
                    onExpandedChange = { addressExpanded = it },
                    onNavigate = { browserVm.navigate(it) },
                    onCopy = {
                        val url = tab?.url ?: ""
                        if (url.isNotBlank()) {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("URL", url))
                            scope.launch {
                                snackbarHostState.showSnackbar(context.getString(R.string.copied))
                            }
                        }
                    },
                    onMinimize = { addressExpanded = false },
                    onBack = { browserVm.goBack() },
                    onForward = { browserVm.goForward() },
                    onHome = { browserVm.goHome() },
                    onReload = { if (isLoading) browserVm.stop() else browserVm.reload() },
                    onStop = { browserVm.stop() },
                    onTabCount = { nav.navigate(Screen.Tabs.route) },
                    onNewTab = { browserVm.newTab() },
                    onCloseTab = { tab?.id?.let { browserVm.closeTab(it) } },
                    onHistory = { nav.navigate(Screen.History.route) },
                    onBookmarks = { nav.navigate(Screen.Bookmarks.route) },
                    onSettings = { nav.navigate(Screen.Settings.route) },
                    onAbout = { nav.navigate(Screen.About.route) },
                    onBookmarkToggle = {
                        tab?.url?.let { u ->
                            if (isBookmarked) bookmarkVm.remove(u)
                            else bookmarkVm.add(u, tab.title.ifBlank { u })
                        }
                    },
                )
            }
        }
    }
}
