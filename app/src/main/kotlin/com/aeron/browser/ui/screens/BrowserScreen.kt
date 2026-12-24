package com.aeron.browser.ui.screens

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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import kotlinx.coroutines.delay
import uniffi.aeron_core.prettyHost
import uniffi.aeron_core.siteSecurity

@Composable
fun BrowserScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
    adblockVm: StorageViewModel,
    bookmarkVm: StorageViewModel,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = context.applicationContext as AERONApplication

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
    val desktopMode by browserVm.desktopMode
    // Single source of truth for the address-bar mode (see AddressBar). Lifted
    // here so the system Back press can collapse it before anything else.
    var addressExpanded by remember { mutableStateOf(false) }

    // Rust asks for the omnibox (repeated "new tab" on a blank tab).
    LaunchedEffect(focusCount) { if (focusCount > 0) addressExpanded = true }

    // If the previous run crashed, surface the captured log on this launch.
    var showCrash by remember { mutableStateOf(CrashReporter.hasCrash(app)) }
    val crashLog = remember(showCrash) { if (showCrash) CrashReporter.getLastCrash(app) else null }

    BackHandler(enabled = true) {
        if (findOpen) {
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
                                ) { Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }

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
                                        Icon(Icons.Filled.Dashboard, contentDescription = stringResource(R.string.tabs))
                                        Spacer(Modifier.width(2.dp))
                                        Text("${browserVm.tabs.size}", style = MaterialTheme.typography.labelMedium)
                                    }
                                }

                                Box {
                                    IconButton(onClick = { menuExpanded = true }) {
                                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.menu))
                                    }
                                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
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
