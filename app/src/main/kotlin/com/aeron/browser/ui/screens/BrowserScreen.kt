package com.aeron.browser.ui.screens

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.pulltorefresh.PullRefreshIndicator
import androidx.compose.material.pulltorefresh.pullRefresh
import androidx.compose.material.pulltorefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.components.AddressBar
import com.aeron.browser.ui.components.CrashReportDialog
import com.aeron.browser.ui.rememberReducedMotion
import com.aeron.browser.ui.safeNavigate
import com.aeron.browser.util.CrashReporter
import com.aeron.browser.viewmodel.BrowserViewModel
import com.aeron.browser.viewmodel.StorageViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import uniffi.aeron_core.QrMatrix
import uniffi.aeron_core.prettyHost
import uniffi.aeron_core.qrMatrix
import uniffi.aeron_core.siteSecurity
import java.io.File

@Composable
fun BrowserScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
    adblockVm: StorageViewModel,
    bookmarkVm: StorageViewModel,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = context.applicationContext as AERONApplication
    val clipboard = LocalClipboardManager.current

    val tab = browserVm.currentTab
    val addressCompact by browserVm.addressCompact
    val webViewGeneration by browserVm.webViewGeneration
    val reduceMotion = rememberReducedMotion()
    val animMillis = if (reduceMotion) 0 else 220
    val canGoBack by browserVm.canGoBack
    val canGoForward by browserVm.canGoForward
    val isLoading by browserVm.isLoading
    val progress by browserVm.progress
    val loadError by browserVm.loadError
    val blocked by adblockVm.blockedCount.collectAsStateWithLifecycle()
    val displayHost by browserVm.displayHost
    val focusCount by browserVm.focusAddressBar
    // Find-in-page bar state (v0.7.0), owned by Rust UiState.
    val findOpen by browserVm.findOpen
    val findCurrent by browserVm.findCurrent
    val findTotal by browserVm.findTotal
    // Ads blocked on the page being viewed (engine keyed by source host);
    // recomputed whenever the polled total ticks or the tab URL changes.
    val blockedForPage =
        remember(tab?.url, blocked) {
            AdblockManager.blockedCountFor(prettyHost(tab?.url ?: ""))
        }
    val bookmarks by bookmarkVm.bookmarks.collectAsStateWithLifecycle()

    val isBookmarked = tab?.url?.let { u -> bookmarks.any { it.url == u } } ?: false
    // Origin class from Rust (v0.7.0): the lock/shield badge and the
    // site-info panel both consume this code; Kotlin only localizes it.
    val securityClass = remember(tab?.url) { siteSecurity(tab?.url ?: "") }
    val isSecure = securityClass == "https"

    var menuExpanded by remember { mutableStateOf(false) }
    var siteInfoOpen by remember { mutableStateOf(false) }
    var qrOpen by remember { mutableStateOf(false) }
    val desktopMode by browserVm.desktopMode
    val videoFullscreen by browserVm.videoFullscreen
    // Chrome hides entirely in fullscreen and PiP (v0.7.2): the bottom bar
    // is not composed at all, so the video keeps the full window.
    val chromeVisible by browserVm.chromeVisible
    // Single source of truth for the address-bar mode (see AddressBar). Lifted
    // here so the system Back press can collapse it before anything else.
    var addressExpanded by remember { mutableStateOf(false) }

    // Rust asks for the omnibox (repeated "new tab" on a blank tab).
    LaunchedEffect(focusCount) { if (focusCount > 0) addressExpanded = true }

    // If the previous run crashed, surface the captured log on this launch.
    var showCrash by remember { mutableStateOf(CrashReporter.hasCrash(app)) }
    val crashLog = remember(showCrash) { if (showCrash) CrashReporter.getLastCrash(app) else null }

    BackHandler(enabled = true) {
        if (videoFullscreen) {
            // 0) Exit video fullscreen before any other Back action (v0.7.1).
            browserVm.exitFullscreen()
        } else if (findOpen) {
            // 0) Close the find bar first.
            browserVm.closeFind()
        } else if (addressExpanded) {
            // 1) Collapse an expanded address bar first.
            addressExpanded = false
        } else {
            // 2) Back within the page, 3) back to Home, 4) otherwise minimise.
            val handled = browserVm.handleSystemBack()
            if (!handled) (context as? ComponentActivity)?.moveTaskToBack(true)
        }
    }

    Scaffold(
        bottomBar = {
            // The whole bottom area is padded for the system navigation bar so
            // nothing is hidden behind gesture/home indicators.
            if (chromeVisible) {
                Column(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = 4.dp),
                ) {
                    if (isLoading) {
                        val animatedProgress by animateFloatAsState(
                            targetValue = progress / 100f,
                            animationSpec = tween(durationMillis = animMillis),
                            label = "loadProgress",
                        )
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                        )
                    }

                    FindBar(
                        open = findOpen,
                        query = browserVm.findQuery.value,
                        current = findCurrent,
                        total = findTotal,
                        animMillis = animMillis,
                        onQueryChange = { browserVm.findQueryChanged(it) },
                        onNext = { browserVm.findNextMatch() },
                        onPrevious = { browserVm.findPreviousMatch() },
                        onClose = { browserVm.closeFind() },
                    )

                    // Scrolling down hides both bars (Rust decides via
                    // PageScrolled -> addressCompact); editing always shows them.
                    AnimatedVisibility(
                        visible = !addressCompact || addressExpanded,
                        enter =
                        expandVertically(
                            expandFrom = Alignment.Bottom,
                            animationSpec = tween(durationMillis = animMillis),
                        ) +
                            fadeIn(animationSpec = tween(durationMillis = animMillis)),
                        exit =
                        shrinkVertically(
                            shrinkTowards = Alignment.Bottom,
                            animationSpec = tween(durationMillis = animMillis),
                        ) +
                            fadeOut(animationSpec = tween(durationMillis = animMillis)),
                    ) {
                        Column {
                            AddressBar(
                                expanded = addressExpanded,
                                onExpandedChange = { addressExpanded = it },
                                url = tab?.url ?: "",
                                isLoading = isLoading,
                                isSecure = isSecure,
                                onNavigate = { browserVm.navigate(it) },
                                onReload = { if (isLoading) browserVm.stop() else browserVm.reload() },
                                blockedCount = blockedForPage,
                                displayHost = displayHost,
                                suggestions = browserVm.suggestions,
                                onQueryChange = { browserVm.addressQuery(it) },
                                onSiteInfo = { if (!tab?.url.isNullOrBlank()) siteInfoOpen = true },
                                onSwipeNext = { browserVm.nextTab() },
                                onSwipePrev = { browserVm.previousTab() },
                            )
                            if (tab?.let { app.tabManager.isSavedCopy(it.id) } == true) {
                                Text(
                                    stringResource(R.string.saved_offline),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 16.dp, top = 2.dp),
                                )
                            }
                            val popupUrl by browserVm.popupBlockedUrl
                            if (popupUrl.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        stringResource(R.string.popup_blocked, popupUrl),
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    TextButton(onClick = {
                                        browserVm.allowPopupOnce()
                                        browserVm.dismissPopup()
                                    }) { Text(stringResource(R.string.popup_allow_once)) }
                                    TextButton(
                                        onClick = { browserVm.dismissPopup() },
                                    ) { Text(stringResource(R.string.close)) }
                                }
                            }

                            val toolbarColor by animateColorAsState(
                                targetValue =
                                if (tab?.isIncognito == true) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                animationSpec = tween(durationMillis = if (reduceMotion) 0 else 300),
                                label = "incognitoTint",
                            )
                            Surface(
                                color = toolbarColor,
                                tonalElevation = 2.dp,
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(52.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(
                                        onClick = { if (browserVm.canGoBack.value) browserVm.goBack() },
                                        enabled = canGoBack,
                                    ) {
                                        Icon(
                                            Icons.Filled.ArrowBack,
                                            contentDescription = stringResource(R.string.back),
                                        )
                                    }

                                    IconButton(
                                        onClick = { browserVm.goForward() },
                                        enabled = canGoForward,
                                    ) {
                                        Icon(
                                            Icons.Filled.ArrowForward,
                                            contentDescription = stringResource(R.string.forward),
                                        )
                                    }

                                    IconButton(onClick = { browserVm.goHome() }) {
                                        Icon(Icons.Filled.Home, contentDescription = stringResource(R.string.home))
                                    }

                                    IconButton(onClick = { nav.navigate(Screen.Tabs.route) }) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                Icons.Filled.Dashboard,
                                                contentDescription = stringResource(R.string.tabs),
                                            )
                                            Spacer(Modifier.width(2.dp))
                                            Text("${browserVm.tabs.size}", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }

                                    Box {
                                        IconButton(onClick = { menuExpanded = true }) {
                                            Icon(
                                                Icons.Filled.MoreVert,
                                                contentDescription = stringResource(R.string.menu),
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = menuExpanded,
                                            onDismissRequest = { menuExpanded = false },
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.desktop_site)) },
                                                trailingIcon = {
                                                    if (desktopMode) {
                                                        Icon(Icons.Filled.Check, contentDescription = null)
                                                    }
                                                },
                                                onClick = {
                                                    menuExpanded = false
                                                    browserVm.toggleDesktop()
                                                },
                                                enabled = tab != null && !tab.url.isBlank() && !tab.onHome,
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.find_in_page)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    browserVm.openFind()
                                                },
                                                enabled = tab != null && !tab.url.isBlank() && !tab.onHome,
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.share_page)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    val pageUrl = tab?.url
                                                    if (!pageUrl.isNullOrBlank()) {
                                                        try {
                                                            val send =
                                                                Intent(Intent.ACTION_SEND).apply {
                                                                    type = "text/plain"
                                                                    putExtra(Intent.EXTRA_TEXT, pageUrl)
                                                                    putExtra(
                                                                        Intent.EXTRA_SUBJECT,
                                                                        tab?.title?.ifBlank { null },
                                                                    )
                                                                }
                                                            context.startActivity(Intent.createChooser(send, null))
                                                        } catch (t: Throwable) {
                                                            android.util.Log.e("BrowserScreen", "share page failed", t)
                                                        }
                                                    }
                                                },
                                                enabled = tab != null && !tab.url.isBlank() && !tab.onHome,
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.copy_link)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    tab?.url?.takeIf { it.isNotBlank() }?.let { pageUrl ->
                                                        clipboard.setText(AnnotatedString(pageUrl))
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(R.string.link_copied),
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                },
                                                enabled = tab != null && !tab.url.isBlank() && !tab.onHome,
                                            )
                                            val pageUrlDirect = tab?.url
                                            if (!pageUrlDirect.isNullOrBlank() &&
                                                uniffi.aeron_core.isDirectMedia(pageUrlDirect)
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.open_with_app)) },
                                                    onClick = {
                                                        menuExpanded = false
                                                        try {
                                                            val viewIntent =
                                                                Intent(Intent.ACTION_VIEW).apply {
                                                                    setData(android.net.Uri.parse(pageUrlDirect))
                                                                }
                                                            context.startActivity(
                                                                Intent.createChooser(viewIntent, null),
                                                            )
                                                        } catch (t: Throwable) {
                                                            android.util.Log.e(
                                                                "BrowserScreen",
                                                                "open with app failed",
                                                                t,
                                                            )
                                                            Toast.makeText(
                                                                context,
                                                                context.getString(R.string.open_with_app_failed),
                                                                Toast.LENGTH_SHORT,
                                                            ).show()
                                                        }
                                                    },
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.show_qr)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    qrOpen = true
                                                },
                                                enabled = tab != null && !tab.url.isBlank() && !tab.onHome,
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.picture_in_picture)) },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Filled.PlayArrow,
                                                        contentDescription = null,
                                                    )
                                                },
                                                enabled = videoFullscreen,
                                                onClick = {
                                                    menuExpanded = false
                                                    browserVm.enterPip()
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.print_page)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    browserVm.printPage()
                                                },
                                                enabled = tab != null && !tab.url.isBlank() && !tab.onHome,
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.add_bookmark)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    tab?.url?.let { u ->
                                                        if (isBookmarked) {
                                                            bookmarkVm.remove(u)
                                                        } else {
                                                            bookmarkVm.add(u, tab.title.ifBlank { u })
                                                        }
                                                    }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.history)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    nav.safeNavigate(Screen.History.route)
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.bookmarks)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    nav.safeNavigate(Screen.Bookmarks.route)
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.downloads)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    nav.safeNavigate(Screen.Downloads.route)
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.settings)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    nav.safeNavigate(Screen.Settings.route)
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.new_tab)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    browserVm.newTab()
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (tab == null || tab.url.isBlank()) {
                HomeScreen(nav, browserVm, bookmarkVm)
            } else {
                key(tab.id to webViewGeneration) {
                    val enterAnim = remember(tab.id, webViewGeneration) { Animatable(0f) }
                    LaunchedEffect(tab.id, webViewGeneration) {
                        enterAnim.animateTo(1f, tween(durationMillis = animMillis))
                    }
                    // Pull-to-refresh (v0.7.2 PR4): reloads at the top of
                    // the page; the indicator follows the load state.
                    val pullState =
                        rememberPullRefreshState(
                            refreshing = isLoading,
                            onRefresh = { browserVm.reload() },
                        )
                    Box(Modifier.fillMaxSize().pullRefresh(pullState)) {
                        AndroidView(
                            modifier =
                            Modifier.fillMaxSize().graphicsLayer {
                                alpha = enterAnim.value
                                val s = 0.97f + 0.03f * enterAnim.value
                                scaleX = s
                                scaleY = s
                            },
                            factory = { ctx ->
                                val wv = app.tabManager.getOrCreate(tab)
                                // Detach from any previous AndroidView host before
                                // Compose re-attaches it (fixes "child already has a
                                // parent" crashes when switching tabs).
                                (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                                wv
                            },
                        )
                        PullRefreshIndicator(
                            refreshing = isLoading,
                            state = pullState,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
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
                        if (renderGone) {
                            stringResource(
                                R.string.renderer_gone,
                            )
                        } else {
                            stringResource(R.string.load_failed)
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (renderGone) {
                            stringResource(
                                R.string.renderer_gone_hint,
                            )
                        } else {
                            stringResource(R.string.load_failed_hint)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = { browserVm.reload() }) { Text(stringResource(R.string.retry)) }
                    TextButton(onClick = { browserVm.clearLoadError() }) { Text(stringResource(R.string.close)) }
                }
            }

            if (siteInfoOpen) {
                SiteInfoDialog(
                    url = tab?.url ?: "",
                    securityClass = securityClass,
                    blockedCount = browserVm.blockedCountForCurrent(),
                    blockedDomains = browserVm.blockedDomainsForCurrent().take(5),
                    blockingDisabled = browserVm.siteBlockingDisabled(),
                    onDisableBlocking = { browserVm.disableSiteBlocking() },
                    onEnableBlocking = { browserVm.enableSiteBlocking() },
                    onReloadWithoutBlocking = { browserVm.reloadWithoutBlocking() },
                    onDismiss = { siteInfoOpen = false },
                )
            }

            if (qrOpen) {
                QrDialog(
                    url = tab?.url ?: "",
                    onDismiss = { qrOpen = false },
                )
            }

            // Per-site permission prompt (v0.7.2 PR4): the VM holds the
            // pending request; Allow/Block answers the WebView callback.
            browserVm.pendingPermission.value?.let { prompt ->
                var rememberChoice by remember(prompt) { mutableStateOf(false) }
                AlertDialog(
                    onDismissRequest = { browserVm.answerPermission(false, false) },
                    title = { Text(stringResource(R.string.permission_title)) },
                    text = {
                        Column {
                            Text(prompt.origin)
                            Spacer(Modifier.height(8.dp))
                            for (resource in prompt.resources) {
                                val label =
                                    stringResource(
                                        when (resource) {
                                            "camera" -> R.string.permission_camera
                                            "microphone" -> R.string.permission_microphone
                                            else -> R.string.permission_location
                                        },
                                    )
                                Text("• $label")
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = rememberChoice,
                                    onCheckedChange = { rememberChoice = it },
                                )
                                Text(stringResource(R.string.permission_remember))
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { browserVm.answerPermission(true, rememberChoice) }) {
                            Text(stringResource(R.string.permission_allow))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { browserVm.answerPermission(false, rememberChoice) }) {
                            Text(stringResource(R.string.permission_block))
                        }
                    },
                )
            }

            if (showCrash && crashLog != null) {
                CrashReportDialog(
                    log = crashLog,
                    onDismiss = {
                        CrashReporter.clear(app)
                        showCrash = false
                    },
                )
            }
        }
    }
}

/**
 * Find-in-page bar (v0.7.0): slides down above the address bar while open.
 * Rust owns the open flag, the query and the match counts; this composable
 * only edits a local field value, forwards debounced changes, and draws the
 * "current/total" (or not-found) label. Animation respects reduced motion
 * through [animMillis] (0 = instant).
 */
@Composable
private fun FindBar(
    open: Boolean,
    query: String,
    current: Int,
    total: Int,
    animMillis: Int,
    onQueryChange: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
) {
    var field by remember(open) { mutableStateOf(TextFieldValue(query, TextRange(0, query.length))) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(open) {
        if (open) focusRequester.requestFocus()
    }
    LaunchedEffect(field.text) {
        delay(150)
        if (field.text != query) onQueryChange(field.text)
    }
    AnimatedVisibility(
        visible = open,
        enter =
        expandVertically(
            expandFrom = Alignment.Top,
            animationSpec = tween(durationMillis = animMillis),
        ) +
            fadeIn(animationSpec = tween(durationMillis = animMillis)),
        exit =
        shrinkVertically(
            shrinkTowards = Alignment.Top,
            animationSpec = tween(durationMillis = animMillis),
        ) +
            fadeOut(animationSpec = tween(durationMillis = animMillis)),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 3.dp,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = field,
                    onValueChange = { field = it },
                    modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    singleLine = true,
                    textStyle =
                    MaterialTheme.typography.bodyMedium
                        .copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth()) {
                            if (field.text.isEmpty()) {
                                Text(
                                    stringResource(R.string.find_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (query.isNotBlank()) {
                    Text(
                        if (total == 0) {
                            stringResource(R.string.find_not_found)
                        } else {
                            stringResource(R.string.find_position, current, total)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                IconButton(onClick = onPrevious, enabled = total > 0, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.find_previous),
                    )
                }
                IconButton(onClick = onNext, enabled = total > 0, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.find_next),
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }
        }
    }
}

/**
 * Site-information panel (v0.7.0), opened from the address-bar shield/lock:
 * the Rust-built host name, the Rust origin-security class (localized here),
 * how many requests were blocked on this page with the top blocked domains,
 * and the per-site blocking toggle. All decisions stay in Rust; this dialog
 * only renders values and forwards the three actions.
 */
@Composable
private fun SiteInfoDialog(
    url: String,
    securityClass: String,
    blockedCount: Long,
    blockedDomains: List<Pair<String, Long>>,
    blockingDisabled: Boolean,
    onDisableBlocking: () -> Unit,
    onEnableBlocking: () -> Unit,
    onReloadWithoutBlocking: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(prettyHost(url)) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (securityClass == "https") Icons.Filled.Lock else Icons.Filled.LockOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            when (securityClass) {
                                "https" -> R.string.secure_connection
                                "http" -> R.string.insecure_connection
                                "file" -> R.string.local_file
                                else -> R.string.unknown_origin
                            },
                        ),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.blocked_on_page, blockedCount),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (blockingDisabled) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.blocking_disabled_site),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    for ((domain, count) in blockedDomains) {
                        Text(
                            "$domain · $count",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (blockingDisabled) {
                TextButton(
                    onClick = {
                        onEnableBlocking()
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.enable_blocking_site)) }
            } else {
                TextButton(
                    onClick = {
                        onDisableBlocking()
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.disable_blocking_site)) }
            }
        },
        dismissButton = {
            Row {
                if (!blockingDisabled) {
                    TextButton(
                        onClick = {
                            onReloadWithoutBlocking()
                            onDismiss()
                        },
                    ) { Text(stringResource(R.string.reload_without_blocking)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        },
    )
}

/**
 * "QR code for this page" dialog (v0.7.0 PR3): Rust encodes the URL into a
 * module matrix (`qr_matrix`, off the main thread); this only draws it on a
 * Canvas with a quiet-zone border, and offers image share/save. Failures
 * (too-long URL) render as an unavailable label, never a broken code.
 */
@Composable
private fun QrDialog(url: String, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val matrix by produceState<QrMatrix?>(null, url) {
        value = withContext(Dispatchers.IO) { qrMatrix(url) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.qr_title)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val m = matrix
                if (m == null) {
                    CircularProgressIndicator()
                } else if (m.size == 0) {
                    Text(stringResource(R.string.qr_unavailable))
                } else {
                    QrCanvas(m)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        url,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val m = matrix
                    if (m != null && m.size > 0) shareQrImage(context, m, url)
                },
                enabled = matrix != null && matrix!!.size > 0,
            ) { Text(stringResource(R.string.share)) }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = {
                        val m = matrix
                        if (m != null && m.size > 0) saveQrImage(context, m)
                    },
                    enabled = matrix != null && matrix!!.size > 0,
                ) { Text(stringResource(R.string.save_image)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        },
    )
}

/** Draws the Rust module matrix with a two-module quiet zone. */
@Composable
private fun QrCanvas(matrix: QrMatrix) {
    val modules = matrix.modules
    val size = matrix.size
    Canvas(modifier = Modifier.size(240.dp)) {
        val quiet = 2
        val cells = size + quiet * 2
        val cell = this.size.minDimension / cells
        drawRect(Color.White, size = this.size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (modules[y * size + x].toInt() != 0) {
                    drawRect(
                        Color.Black,
                        topLeft = Offset((x + quiet) * cell, (y + quiet) * cell),
                        size = Size(cell, cell),
                    )
                }
            }
        }
    }
}

/** Renders the matrix to a shareable/savable PNG bitmap (white quiet zone included). */
private fun renderQrBitmap(matrix: QrMatrix): Bitmap {
    val quiet = 4
    val cells = matrix.size + quiet * 2
    val px = 640
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    canvas.drawColor(android.graphics.Color.WHITE)
    val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK }
    val cell = px.toFloat() / cells
    val modules = matrix.modules
    val size = matrix.size
    for (y in 0 until size) {
        for (x in 0 until size) {
            if (modules[y * size + x].toInt() != 0) {
                canvas.drawRect(
                    (x + quiet) * cell,
                    (y + quiet) * cell,
                    (x + quiet + 1) * cell,
                    (y + quiet + 1) * cell,
                    paint,
                )
            }
        }
    }
    return bmp
}

/** Shares the QR image (FileProvider over the cache copy) with the page URL as text. */
private fun shareQrImage(context: Context, matrix: QrMatrix, url: String) {
    try {
        val dir = File(context.cacheDir, "qr-share").apply { mkdirs() }
        val file = File(dir, "page-qr.png")
        file.outputStream().use { out -> renderQrBitmap(matrix).compress(Bitmap.CompressFormat.PNG, 100, out) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, url)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(Intent.createChooser(send, null))
    } catch (t: Throwable) {
        android.util.Log.e("BrowserScreen", "share QR image failed", t)
    }
}

/** Saves the QR PNG to Pictures (MediaStore on API 29+, app pictures dir below). */
private fun saveQrImage(context: Context, matrix: QrMatrix) {
    try {
        val bmp = renderQrBitmap(matrix)
        val name = "aeron-page-qr.png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values =
                ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AERON")
                }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            uri?.let { u ->
                context.contentResolver.openOutputStream(u)?.use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir
            File(dir, name).outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
        Toast.makeText(context, context.getString(R.string.qr_saved), Toast.LENGTH_SHORT).show()
    } catch (t: Throwable) {
        android.util.Log.e("BrowserScreen", "save QR image failed", t)
    }
}
