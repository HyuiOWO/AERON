package com.aeron.browser.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.components.CrashReportDialog
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.ui.safeNavigate
import com.aeron.browser.util.CrashReporter
import com.aeron.browser.viewmodel.StorageViewModel
import uniffi.aeron_core.searchEngines

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavHostController, settingsVm: StorageViewModel) {
    val adblockEnabled by settingsVm.adblockEnabled.collectAsStateWithLifecycle()
    val themeMode by settingsVm.themeMode.collectAsStateWithLifecycle()
    val searchEngineId by settingsVm.searchEngineId.collectAsStateWithLifecycle()
    val allowAutoplay by settingsVm.allowAutoplay.collectAsStateWithLifecycle()
    val pipEnabled by settingsVm.pipEnabled.collectAsStateWithLifecycle()
    val fullscreenGestures by settingsVm.fullscreenGestures.collectAsStateWithLifecycle()
    val videoOrientation by settingsVm.videoOrientation.collectAsStateWithLifecycle()

    var showTheme by remember { mutableStateOf(false) }
    var showEngine by remember { mutableStateOf(false) }
    var showOrientation by remember { mutableStateOf(false) }
    var showCrash by remember { mutableStateOf(false) }
    var crashShown by remember { mutableStateOf(false) }

    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as AERONApplication
    val crashLog = remember(app) { CrashReporter.getLastCrash(app) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = { nav.performSafePop() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(16.dp),
        ) {
            SectionTitle(stringResource(R.string.settings_adblock_section))
            SwitchRow(
                label = stringResource(R.string.enable_adblock),
                checked = adblockEnabled,
                onChecked = settingsVm::setAdblockEnabled,
            )
            ClickableRow(stringResource(R.string.adblock_settings)) { nav.safeNavigate(Screen.Adblock.route) }
            ClickableRow(stringResource(R.string.whitelist)) { nav.safeNavigate(Screen.Whitelist.route) }
            Spacer8()

            SectionTitle(stringResource(R.string.appearance_search))
            ClickableRow(themeRowLabel(themeMode)) { showTheme = true }
            ClickableRow(
                stringResource(
                    R.string.settings_search_engine_row,
                    searchEngines().firstOrNull { it.id == searchEngineId }?.name ?: searchEngineId,
                ),
            ) { showEngine = true }
            Spacer8()

            SectionTitle(stringResource(R.string.video))
            SwitchRow(
                label = stringResource(R.string.allow_autoplay),
                checked = allowAutoplay,
                onChecked = settingsVm::setAllowAutoplay,
            )
            Text(
                stringResource(R.string.allow_autoplay_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            SwitchRow(
                label = stringResource(R.string.picture_in_picture),
                checked = pipEnabled,
                onChecked = settingsVm::setPipEnabled,
            )
            Text(
                stringResource(R.string.picture_in_picture_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            SwitchRow(
                label = stringResource(R.string.fullscreen_gestures),
                checked = fullscreenGestures,
                onChecked = settingsVm::setFullscreenGestures,
            )
            Text(
                stringResource(R.string.fullscreen_gestures_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            ClickableRow(orientationRowLabel(videoOrientation)) { showOrientation = true }
            ClickableRow(stringResource(R.string.video_pip_system_settings)) {
                openPipSystemSettings(app)
            }
            Text(
                stringResource(R.string.video_pip_system_settings_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            Spacer8()

            SectionTitle(stringResource(R.string.data))
            ClickableRow(stringResource(R.string.history)) { nav.safeNavigate(Screen.History.route) }
            ClickableRow(stringResource(R.string.bookmarks)) { nav.safeNavigate(Screen.Bookmarks.route) }
            ClickableRow(stringResource(R.string.downloads)) { nav.safeNavigate(Screen.Downloads.route) }
            ClickableRow(stringResource(R.string.cache_title)) { nav.safeNavigate(Screen.Cache.route) }
            Spacer8()

            SectionTitle(stringResource(R.string.about_aeron))
            ClickableRow(stringResource(R.string.about)) { nav.safeNavigate(Screen.About.route) }
            Spacer8()

            SectionTitle(stringResource(R.string.error_report))
            ClickableRow(stringResource(R.string.error_report)) {
                if (CrashReporter.hasCrash(app)) {
                    showCrash = true
                    crashShown = true
                } else {
                    crashShown = true
                }
            }
            if (crashShown && !CrashReporter.hasCrash(app)) {
                Text(
                    stringResource(R.string.no_crash_log),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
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

    if (showTheme) {
        SingleChoiceDialog(
            title = stringResource(R.string.theme),
            options =
            listOf(
                "SYSTEM" to stringResource(R.string.theme_system),
                "LIGHT" to stringResource(R.string.theme_light),
                "DARK" to stringResource(R.string.theme_dark),
                "AMOLED" to stringResource(R.string.theme_amoled),
            ),
            current = themeMode,
            onChoose = {
                settingsVm.setThemeMode(it)
                showTheme = false
            },
            onDismiss = { showTheme = false },
        )
    }
    if (showOrientation) {
        SingleChoiceDialog(
            title = stringResource(R.string.video_orientation),
            options =
            listOf(
                "auto" to stringResource(R.string.orientation_auto),
                "landscape" to stringResource(R.string.orientation_landscape),
                "portrait" to stringResource(R.string.orientation_portrait),
            ),
            current = videoOrientation,
            onChoose = {
                settingsVm.setVideoOrientation(it)
                showOrientation = false
            },
            onDismiss = { showOrientation = false },
        )
    }
    if (showEngine) {
        SingleChoiceDialog(
            title = stringResource(R.string.search_engine),
            options = searchEngines().map { it.id to it.name },
            current = searchEngineId,
            onChoose = {
                settingsVm.setSearchEngine(it)
                showEngine = false
            },
            onDismiss = { showEngine = false },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

@Composable
private fun Spacer8() = androidx.compose.foundation.layout
    .Spacer(Modifier.padding(4.dp))

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChecked)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
}

@Composable
private fun ClickableRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(Icons.Filled.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
}

@Composable
private fun SingleChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    current: String,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onChoose(value) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == current, onClick = { onChoose(value) })
                        Text(label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun orientationRowLabel(setting: String): String {
    val label =
        when (setting) {
            "landscape" -> stringResource(R.string.orientation_landscape)
            "portrait" -> stringResource(R.string.orientation_portrait)
            else -> stringResource(R.string.orientation_auto)
        }
    return stringResource(R.string.video_orientation) + ": " + label
}

@Composable
private fun themeRowLabel(mode: String): String {
    val label =
        when (mode) {
            "LIGHT" -> stringResource(R.string.theme_light)
            "DARK" -> stringResource(R.string.theme_dark)
            "AMOLED" -> stringResource(R.string.theme_amoled)
            else -> stringResource(R.string.theme_system)
        }
    return stringResource(R.string.theme) + ": " + label
}

/**
 * Opens the system PiP settings for AERON (v0.7.2): some OEMs (notably
 * Xiaomi/MIUI) silently refuse PiP until the user allows pop-up windows
 * for the app there. Falls back to the app-details page when the PiP
 * settings screen is unavailable.
 */
private fun openPipSystemSettings(context: Context) {
    try {
        // Literal action: the Settings constant needs API 31+, the screen
        // itself exists since API 26; ActivityNotFound falls back below.
        val intent =
            Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS").apply {
                data = android.net.Uri.parse("package:" + context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(intent)
    } catch (t: Throwable) {
        try {
            val fallback =
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = android.net.Uri.parse("package:" + context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(fallback)
        } catch (t2: Throwable) {
            android.util.Log.e("SettingsScreen", "openPipSystemSettings failed", t2)
        }
    }
}
