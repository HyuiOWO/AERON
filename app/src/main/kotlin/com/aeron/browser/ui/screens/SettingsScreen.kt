package com.aeron.browser.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import com.aeron.browser.browser.BackupController
import com.aeron.browser.browser.BackupErrorKind
import com.aeron.browser.browser.BackupFailure
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.components.CrashReportDialog
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.ui.safeNavigate
import com.aeron.browser.ui.theme.AERONRadius
import com.aeron.browser.util.CrashReporter
import com.aeron.browser.viewmodel.StorageViewModel
import kotlinx.coroutines.launch
import uniffi.aeron_core.BackupMode
import uniffi.aeron_core.BackupPreview
import uniffi.aeron_core.searchEngines

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavHostController, settingsVm: StorageViewModel) {
    val adblockEnabled by settingsVm.adblockEnabled.collectAsStateWithLifecycle()
    val themeMode by settingsVm.themeMode.collectAsStateWithLifecycle()
    val searchEngineId by settingsVm.searchEngineId.collectAsStateWithLifecycle()
    val allowAutoplay by settingsVm.allowAutoplay.collectAsStateWithLifecycle()
    val fullscreenGestures by settingsVm.fullscreenGestures.collectAsStateWithLifecycle()
    val videoOrientation by settingsVm.videoOrientation.collectAsStateWithLifecycle()

    var showTheme by remember { mutableStateOf(false) }
    var showEngine by remember { mutableStateOf(false) }
    var showOrientation by remember { mutableStateOf(false) }
    var showCrash by remember { mutableStateOf(false) }
    var crashShown by remember { mutableStateOf(false) }

    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as AERONApplication
    val crashLog = remember(app) { CrashReporter.getLastCrash(app) }

    // --- backup & restore (v0.7.4 PR2): SAF pickers + BackupController ---
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val backupController = remember(app.storage) { BackupController(app.storage) }
    var backupBusy by remember { mutableStateOf(false) }
    var backupError by remember { mutableStateOf<BackupErrorKind?>(null) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var pendingRestoreJson by remember { mutableStateOf<String?>(null) }
    var pendingPreview by remember { mutableStateOf<BackupPreview?>(null) }
    var restoreReplace by remember { mutableStateOf(false) }

    val backupExportLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json"),
        ) { uri ->
            if (uri != null) {
                backupBusy = true
                scope.launch {
                    try {
                        val summary = backupController.exportBackupTo(resolver, uri)
                        backupMessage =
                            context.getString(R.string.backup_export_done, summary.bookmarks, summary.history)
                    } catch (e: BackupFailure) {
                        backupError = e.kind
                    }
                    backupBusy = false
                }
            }
        }
    val restoreLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                backupBusy = true
                scope.launch {
                    try {
                        val json = backupController.readBackupJson(resolver, uri)
                        val preview = backupController.previewBackup(json)
                        if (preview.newerVersion) {
                            backupError = BackupErrorKind.NEWER_VERSION
                        } else {
                            pendingRestoreJson = json
                            pendingPreview = preview
                            restoreReplace = false
                        }
                    } catch (e: BackupFailure) {
                        backupError = e.kind
                    }
                    backupBusy = false
                }
            }
        }
    val bookmarksImportLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                backupBusy = true
                scope.launch {
                    try {
                        val report = backupController.importBookmarksHtml(resolver, uri)
                        settingsVm.reloadAllFromStorage()
                        backupMessage =
                            context.getString(
                                R.string.backup_import_done,
                                report.imported,
                                report.duplicates,
                                report.skipped,
                            )
                    } catch (e: BackupFailure) {
                        backupError = e.kind
                    }
                    backupBusy = false
                }
            }
        }
    val bookmarksExportLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("text/html"),
        ) { uri ->
            if (uri != null) {
                backupBusy = true
                scope.launch {
                    try {
                        val count = backupController.exportBookmarksHtmlTo(resolver, uri)
                        backupMessage = context.getString(R.string.backup_export_bookmarks_done, count)
                    } catch (e: BackupFailure) {
                        backupError = e.kind
                    }
                    backupBusy = false
                }
            }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = { nav.performSafePop() }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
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
            SettingsGroup(stringResource(R.string.settings_adblock_section)) {
                SwitchRow(
                    label = stringResource(R.string.enable_adblock),
                    checked = adblockEnabled,
                    onChecked = settingsVm::setAdblockEnabled,
                )
                ClickableRow(stringResource(R.string.adblock_settings)) { nav.safeNavigate(Screen.Adblock.route) }
                ClickableRow(stringResource(R.string.whitelist)) { nav.safeNavigate(Screen.Whitelist.route) }
            }

            SettingsGroup(stringResource(R.string.appearance_search)) {
                ClickableRow(themeRowLabel(themeMode)) { showTheme = true }
                ClickableRow(
                    stringResource(
                        R.string.settings_search_engine_row,
                        searchEngines().firstOrNull { it.id == searchEngineId }?.name ?: searchEngineId,
                    ),
                ) { showEngine = true }
            }

            SettingsGroup(stringResource(R.string.video)) {
                SwitchRow(
                    label = stringResource(R.string.allow_autoplay),
                    checked = allowAutoplay,
                    onChecked = settingsVm::setAllowAutoplay,
                )
                Text(
                    stringResource(R.string.allow_autoplay_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 2.dp),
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
                    modifier = Modifier.padding(vertical = 2.dp),
                )
                ClickableRow(orientationRowLabel(videoOrientation)) { showOrientation = true }
            }

            SettingsGroup(stringResource(R.string.backup_section)) {
                ClickableRow(stringResource(R.string.history)) { nav.safeNavigate(Screen.History.route) }
                ClickableRow(stringResource(R.string.bookmarks)) { nav.safeNavigate(Screen.Bookmarks.route) }
                ClickableRow(stringResource(R.string.downloads)) { nav.safeNavigate(Screen.Downloads.route) }
                ClickableRow(stringResource(R.string.cache_title)) { nav.safeNavigate(Screen.Cache.route) }
                Text(
                    stringResource(R.string.backup_contains_history_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                )
                ClickableRow(stringResource(R.string.backup_export)) {
                    if (!backupBusy) backupExportLauncher.launch(BackupController.suggestedBackupFileName())
                }
                Text(
                    stringResource(R.string.backup_export_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
                ClickableRow(stringResource(R.string.backup_restore)) {
                    if (!backupBusy) {
                        restoreLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                }
                Text(
                    stringResource(R.string.backup_restore_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
                ClickableRow(stringResource(R.string.backup_import_bookmarks)) {
                    if (!backupBusy) bookmarksImportLauncher.launch(arrayOf("text/html", "*/*"))
                }
                ClickableRow(stringResource(R.string.backup_export_bookmarks)) {
                    if (!backupBusy) bookmarksExportLauncher.launch("aeron-bookmarks.html")
                }
                if (backupBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                    Text(
                        stringResource(R.string.backup_working),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }

            SettingsGroup(stringResource(R.string.about_aeron)) {
                ClickableRow(stringResource(R.string.about)) { nav.safeNavigate(Screen.About.route) }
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
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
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

    // --- restore preview dialog: counts first, mode choice, then apply ---
    val preview = pendingPreview
    if (preview != null) {
        AlertDialog(
            onDismissRequest = {
                pendingPreview = null
                pendingRestoreJson = null
            },
            title = { Text(stringResource(R.string.backup_preview_title)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.backup_preview_counts,
                            preview.bookmarks,
                            preview.history,
                            preview.settings,
                            preview.whitelist,
                        ),
                    )
                    if (preview.skipped > 0) {
                        Text(
                            stringResource(R.string.backup_skipped_count, preview.skipped),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Text(
                        stringResource(R.string.backup_contains_history_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Spacer(Modifier.padding(4.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { restoreReplace = false }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = !restoreReplace, onClick = { restoreReplace = false })
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(stringResource(R.string.backup_mode_merge))
                            Text(
                                stringResource(R.string.backup_mode_merge_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { restoreReplace = true }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = restoreReplace, onClick = { restoreReplace = true })
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(stringResource(R.string.backup_mode_replace))
                            Text(
                                stringResource(R.string.backup_mode_replace_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val json = pendingRestoreJson
                        val replace = restoreReplace
                        pendingPreview = null
                        pendingRestoreJson = null
                        if (json != null) {
                            backupBusy = true
                            scope.launch {
                                try {
                                    val report =
                                        backupController.applyBackup(
                                            json,
                                            if (replace) BackupMode.REPLACE else BackupMode.MERGE,
                                        )
                                    settingsVm.reloadAllFromStorage()
                                    val resultText =
                                        context.getString(
                                            R.string.backup_result_counts,
                                            report.bookmarksImported,
                                            report.historyImported,
                                            report.settingsWritten,
                                        )
                                    backupMessage =
                                        resultText + "\n" + context.getString(R.string.backup_restart_note)
                                } catch (e: BackupFailure) {
                                    backupError = e.kind
                                }
                                backupBusy = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.backup_apply)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingPreview = null
                        pendingRestoreJson = null
                    },
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    backupError?.let { kind ->
        AlertDialog(
            onDismissRequest = { backupError = null },
            title = { Text(stringResource(R.string.backup_error_title)) },
            text = { Text(backupErrorText(kind)) },
            confirmButton = {
                TextButton(onClick = { backupError = null }) { Text(stringResource(R.string.close)) }
            },
        )
    }

    backupMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { backupMessage = null },
            title = { Text(stringResource(R.string.backup_result_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { backupMessage = null }) { Text(stringResource(R.string.close)) }
            },
        )
    }
}

/**
 * One grouped settings card (v0.7.4 PR4): a titled, rounded surface holding
 * related rows. Replaces the old flat section-title list so Settings reads
 * as a handful of groups instead of one long scroll of everything.
 */
@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(AERONRadius.Large),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 4.dp, horizontal = 16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            content()
        }
    }
    Spacer(Modifier.height(16.dp))
}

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
        Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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

@Composable
private fun backupErrorText(kind: BackupErrorKind): String = stringResource(
    when (kind) {
        BackupErrorKind.NOT_AN_AERON_BACKUP -> R.string.backup_err_not_aeron
        BackupErrorKind.CORRUPT -> R.string.backup_err_corrupt
        BackupErrorKind.NEWER_VERSION -> R.string.backup_err_newer
        BackupErrorKind.EMPTY -> R.string.backup_err_empty
        BackupErrorKind.TOO_LARGE -> R.string.backup_err_too_large
        BackupErrorKind.READ_FAILED -> R.string.backup_err_read
        BackupErrorKind.WRITE_FAILED -> R.string.backup_err_write
        BackupErrorKind.INTERNAL -> R.string.backup_err_internal
    },
)
