package com.aeron.browser.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.key
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    val context = androidx.compose.ui.platform.LocalContext.current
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

    BackHandler(enabled = true) {
        if (browserVm.canGoBack.value) browserVm.goBack()
        else if ((tab?.url ?: "").isNotBlank()) browserVm.goHome()
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { if (browserVm.canGoBack.value) browserVm.goBack() },
                enabled = canGoBack,
            ) { Icon(Icons.Filled.ArrowBack, contentDescription = "Quay lại") }

            IconButton(
                onClick = { browserVm.goForward() },
                enabled = canGoForward,
            ) { Icon(Icons.Filled.ArrowForward, contentDescription = "Tiến tới") }

            IconButton(
                onClick = { if (isLoading) browserVm.stop() else browserVm.reload() },
            ) { Icon(if (isLoading) Icons.Filled.Stop else Icons.Filled.Refresh, contentDescription = "Tải lại") }

            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))

            if (blocked > 0) {
                SuggestionChip(
                    onClick = { nav.navigate(Screen.Adblock.route) },
                    label = { Text(stringResource(R.string.blocked_count, blocked)) },
                )
            }

            var menuExpanded by remember { mutableStateOf(false) }
            IconButton(onClick = { menuExpanded = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Menu")
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history)) },
                    onClick = { menuExpanded = false; nav.navigate(Screen.History.route) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.bookmarks)) },
                    onClick = { menuExpanded = false; nav.navigate(Screen.Bookmarks.route) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.downloads)) },
                    onClick = { menuExpanded = false; nav.navigate(Screen.Downloads.route) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.settings)) },
                    onClick = { menuExpanded = false; nav.navigate(Screen.Settings.route) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.new_tab)) },
                    onClick = { menuExpanded = false; browserVm.newTab() },
                )
            }
        }

        if (isLoading) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == null || tab.url.isBlank()) {
                HomeScreen(nav, browserVm, bookmarkVm)
            } else {
                key(tab.id) {
                    AndroidView(
                        factory = { ctx -> app.tabManager.getOrCreate(tab) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            if (loadError != null) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("Không thể tải trang", style = MaterialTheme.typography.titleMedium)
                    Text("Kiểm tra kết nối mạng và thử lại.", style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
                    TextButton(onClick = { browserVm.reload() }) { Text("Thử lại") }
                    TextButton(onClick = { browserVm.loadError.value = null }) { Text("Đóng") }
                }
            }
        }

        AddressBar(
            url = tab?.url ?: "",
            onNavigate = { browserVm.navigate(it) },
            onHome = { browserVm.goHome() },
            onTabsClick = { nav.navigate(Screen.Tabs.route) },
            onToggleBookmark = {
                tab?.url?.let { u ->
                    if (isBookmarked) bookmarkVm.remove(u)
                    else bookmarkVm.add(u, tab.title.ifBlank { u })
                }
            },
            isBookmarked = isBookmarked,
        )
    }
}
