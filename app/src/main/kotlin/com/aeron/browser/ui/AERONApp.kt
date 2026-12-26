package com.aeron.browser.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.aeron.browser.DeepLinkHandler
import com.aeron.browser.R
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.DownloadCoordinator
import com.aeron.browser.ui.screens.AboutScreen
import com.aeron.browser.ui.screens.AdblockSettingsScreen
import com.aeron.browser.ui.screens.BookmarksScreen
import com.aeron.browser.ui.screens.BrowserScreen
import com.aeron.browser.ui.screens.CacheScreen
import com.aeron.browser.ui.screens.DownloadsScreen
import com.aeron.browser.ui.screens.HistoryScreen
import com.aeron.browser.ui.screens.SettingsScreen
import com.aeron.browser.ui.screens.TabsScreen
import com.aeron.browser.ui.screens.WhitelistScreen
import com.aeron.browser.ui.theme.AERONMotion
import com.aeron.browser.ui.theme.AERONTheme
import com.aeron.browser.viewmodel.BrowserViewModel
import com.aeron.browser.viewmodel.StorageViewModel
import kotlinx.coroutines.flow.first

@Composable
fun AERONApp() {
    val storageVm: StorageViewModel = viewModel()
    val browserVm: BrowserViewModel = viewModel()

    val themeMode by storageVm.themeMode.collectAsStateWithLifecycle()
    val adblockEnabled by storageVm.adblockEnabled.collectAsStateWithLifecycle()

    // theme_mode is one of: SYSTEM | LIGHT | DARK | AMOLED.
    // SYSTEM follows the device; in dark mode it uses the pure-black AMOLED look.
    val systemDark = isSystemInDarkTheme()
    val (darkTheme, amoled) =
        when (themeMode) {
            "LIGHT" -> false to false
            "DARK" -> true to false
            "AMOLED" -> true to true
            else -> systemDark to systemDark
        }

    // Keep the native blocker enabled flag in sync with the persisted setting.
    LaunchedEffect(adblockEnabled) { AdblockManager.setEnabled(adblockEnabled) }

    // Open URLs/text launched from outside the app (VIEW/SEND, cold or
    // warm): wait for the restored session, then dispatch every arrival
    // into Rust (v0.7.2; the StateFlow makes warm intents observable).
    LaunchedEffect(Unit) {
        snapshotFlow { browserVm.isReady.value }.first { it }
        DeepLinkHandler.pendingUrl.collect { url ->
            if (url != null) {
                browserVm.openExternalUrl(url)
                DeepLinkHandler.pendingUrl.value = null
            }
        }
    }

    AERONTheme(darkTheme = darkTheme, amoled = amoled) {
        // Dangerous-extension confirmation (v0.7.4 PR3): shown wherever a
        // download is triggered; the plan was already made by Rust.
        val pendingDownload by DownloadCoordinator.pendingConfirmation.collectAsStateWithLifecycle()
        pendingDownload?.let { pending ->
            AlertDialog(
                onDismissRequest = { DownloadCoordinator.cancelPending() },
                title = { Text(stringResource(R.string.download_confirm_title)) },
                text = { Text(stringResource(R.string.download_confirm_body, pending.filename)) },
                confirmButton = {
                    TextButton(onClick = { DownloadCoordinator.confirmPending() }) {
                        Text(stringResource(R.string.download_confirm_button))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { DownloadCoordinator.cancelPending() }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
        // Root surface (v0.6.3): guarantees onBackground content color on
        // every route, so no screen can render invisible black-on-black text.
        Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
            if (!browserVm.isReady.value) {
                // Brief loading screen while the saved session is restored, so the
                // real tabs appear all at once instead of flashing empty.
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else {
                val nav = rememberNavController()
                // Download completion deep link (v0.7.4 PR3).
                LaunchedEffect(nav) {
                    DeepLinkHandler.pendingDownloads.collect { pending ->
                        if (pending) {
                            nav.navigate(Screen.Downloads.route) { launchSingleTop = true }
                            DeepLinkHandler.pendingDownloads.value = false
                        }
                    }
                }
                // Screen transitions: soft fade + slight horizontal slide,
                // 250 ms; instant when the system reduce-motion setting is on.
                val reduceMotion = rememberReducedMotion()
                val dur = if (reduceMotion) 0 else AERONMotion.DurationMedium
                NavHost(
                    navController = nav,
                    startDestination = Screen.Browser.route,
                    enterTransition = { fadeIn(tween(dur)) + slideInHorizontally(tween(dur)) { it / 3 } },
                    exitTransition = { fadeOut(tween(dur)) + slideOutHorizontally(tween(dur)) { -it / 3 } },
                    popEnterTransition = { fadeIn(tween(dur)) + slideInHorizontally(tween(dur)) { -it / 3 } },
                    popExitTransition = { fadeOut(tween(dur)) + slideOutHorizontally(tween(dur)) { it / 3 } },
                ) {
                    composable(Screen.Browser.route) {
                        BrowserScreen(nav, browserVm, storageVm, storageVm)
                    }
                    composable(Screen.Tabs.route) { TabsScreen(nav, browserVm) }
                    composable(Screen.History.route) { HistoryScreen(nav, storageVm, browserVm) }
                    composable(Screen.Bookmarks.route) { BookmarksScreen(nav, storageVm, browserVm) }
                    composable(Screen.Settings.route) { SettingsScreen(nav, storageVm) }
                    composable(Screen.Adblock.route) {
                        AdblockSettingsScreen(nav, storageVm, adblockEnabled, storageVm::setAdblockEnabled)
                    }
                    composable(Screen.Whitelist.route) { WhitelistScreen(nav, storageVm) }
                    composable(Screen.Downloads.route) { DownloadsScreen(nav) }
                    composable(Screen.About.route) { AboutScreen(nav, browserVm) }
                    composable(Screen.Cache.route) { CacheScreen(nav) }
                }
            }
        }
    }
}
