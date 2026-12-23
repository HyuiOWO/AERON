package com.aeron.browser.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.ui.safeNavigate
import com.aeron.browser.viewmodel.StorageViewModel
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdblockSettingsScreen(
    nav: NavHostController,
    adblockVm: StorageViewModel,
    adblockEnabled: Boolean,
    onToggleAdblock: (Boolean) -> Unit,
) {
    val blocked by adblockVm.blockedCount.collectAsStateWithLifecycle()
    val isReady by adblockVm.isReady.collectAsStateWithLifecycle()
    val lists by adblockVm.filterLists.collectAsStateWithLifecycle()
    val preset by adblockVm.filterPreset.collectAsStateWithLifecycle()
    val cosmetic by adblockVm.cosmeticOn.collectAsStateWithLifecycle()
    val trackers by adblockVm.trackersOn.collectAsStateWithLifecycle()
    val popups by adblockVm.popupsOn.collectAsStateWithLifecycle()
    val filterUrl by adblockVm.filterListUrl.collectAsStateWithLifecycle()
    val engineStats by adblockVm.engineStats.collectAsStateWithLifecycle()
    val engineDiag by adblockVm.engineDiag.collectAsStateWithLifecycle()
    val engineLoadMs by adblockVm.engineLoadMs.collectAsStateWithLifecycle()
    val filterTest by adblockVm.filterTest.collectAsStateWithLifecycle()
    var urlText by remember(filterUrl) { mutableStateOf(filterUrl) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.adblock_settings)) },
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
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            ToggleRow(stringResource(R.string.enable_adblock), adblockEnabled, onToggleAdblock)
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            InfoRow(
                stringResource(R.string.adblock_status),
                stringResource(if (isReady) R.string.adblock_status_active else R.string.adblock_status_not_ready),
            )
            InfoRow(stringResource(R.string.adblock_blocked_requests), fmtNum(blocked))
            TextButton(onClick = adblockVm::resetStats) { Text(stringResource(R.string.adblock_reset_stats)) }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.adblock_diagnostics), style = MaterialTheme.typography.titleMedium)
            InfoRow(stringResource(R.string.adblock_inspected_requests), fmtNum(engineStats.inspected))
            InfoRow(
                stringResource(R.string.adblock_engine_source),
                when (engineDiag) {
                    "cache" -> stringResource(R.string.engine_diag_cache, engineLoadMs)
                    "built" -> stringResource(R.string.engine_diag_built, engineLoadMs)
                    else -> "—"
                },
            )
            Button(onClick = adblockVm::runFilterTest) { Text(stringResource(R.string.adblock_test_filters)) }
            for ((sampleUrl, sampleBlocked) in filterTest) {
                val sampleColor =
                    if (sampleBlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Text(
                    if (sampleBlocked) {
                        stringResource(R.string.adblock_sample_blocked, sampleUrl)
                    } else {
                        stringResource(R.string.adblock_sample_not_blocked, sampleUrl)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = sampleColor,
                )
            }

            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.adblock_level), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PresetButton(
                    stringResource(R.string.preset_balanced),
                    preset == "balanced",
                ) { adblockVm.setFilterPreset("balanced") }
                PresetButton(
                    stringResource(R.string.preset_strong),
                    preset == "strong",
                ) { adblockVm.setFilterPreset("strong") }
                PresetButton(
                    stringResource(R.string.preset_custom),
                    preset == "custom",
                ) { adblockVm.setFilterPreset("custom") }
            }
            Text(
                stringResource(
                    when (preset) {
                        "balanced" -> R.string.preset_balanced_desc
                        "strong" -> R.string.preset_strong_desc
                        else -> R.string.preset_custom_desc
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ToggleRow(stringResource(R.string.adblock_cosmetic), cosmetic, adblockVm::setCosmeticOn)
            ToggleRow(stringResource(R.string.adblock_trackers), trackers, adblockVm::setTrackersOn)
            ToggleRow(stringResource(R.string.adblock_popups), popups, adblockVm::setPopupsOn)

            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.adblock_filter_lists), style = MaterialTheme.typography.titleMedium)
                TextButton(
                    onClick = adblockVm::updateAllFilterLists,
                ) { Text(stringResource(R.string.adblock_update_all)) }
            }
            for (l in lists) {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(filterListName(l.id, l.name), style = MaterialTheme.typography.bodyMedium)
                        val meta =
                            buildString {
                                append(pluralStringResource(R.plurals.rules_count, l.rules.toInt(), l.rules))
                                if (l.updatedMs >
                                    0
                                ) {
                                    append(" · " + fmtDate(l.updatedMs))
                                }
                                if (l.busy) {
                                    append(
                                        " · " + stringResource(R.string.adblock_downloading),
                                    )
                                }
                            }
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (l.error.isNotEmpty()) {
                            Text(
                                stringResource(R.string.adblock_error, filterErrorText(l.error)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            l.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = {
                        adblockVm.updateFilterList(l.id)
                    }) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription =
                                stringResource(
                                    R.string.adblock_update_list_cd,
                                    filterListName(l.id, l.name),
                                ),
                        )
                    }
                    Switch(checked = l.enabled, onCheckedChange = { adblockVm.setFilterEnabled(l.id, it) })
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            }

            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.adblock_custom_lists), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.adblock_custom_lists_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = urlText,
                onValueChange = { urlText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.adblock_custom_list_url)) },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = {
                        adblockVm.setFilterListUrl(urlText)
                        adblockVm.setFilterEnabled("custom", true)
                        adblockVm.updateFilterList("custom")
                    }) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.adblock_download_custom_cd),
                        )
                    }
                },
            )

            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.whitelist), style = MaterialTheme.typography.titleMedium)
                TextButton(
                    onClick = { nav.safeNavigate(Screen.Whitelist.route) },
                ) { Text(stringResource(R.string.adblock_manage)) }
            }
        }
    }
}

private fun fmtDate(ms: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(ms))

private fun fmtNum(n: Long): String =
    java.text.NumberFormat
        .getInstance(Locale.getDefault())
        .format(n)

/** Localized display name for a filter list: Rust supplies the id, the
 *  name itself comes from list_name_<id> resources (fallback: Rust name). */
@Composable
private fun filterListName(
    id: String,
    fallback: String,
): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    val resId =
        remember(
            id,
        ) { context.resources.getIdentifier("list_name_" + id.replace('-', '_'), "string", context.packageName) }
    return if (resId != 0) stringResource(resId) else fallback
}

/** Maps a stored filter-error code (Rust/Kotlin, language-neutral) to text. */
@Composable
private fun filterErrorText(code: String): String =
    when {
        code == "NO_URL" -> stringResource(R.string.filter_error_no_url)
        code == "EMPTY_BODY" -> stringResource(R.string.filter_error_empty_body)
        code == "NETWORK_ERROR" -> stringResource(R.string.filter_error_network)
        code == "missing" -> stringResource(R.string.filter_error_missing)
        code == "empty" -> stringResource(R.string.filter_error_empty)
        code.startsWith(
            "HTTP_",
        ) -> stringResource(R.string.filter_error_http, code.removePrefix("HTTP_").toIntOrNull() ?: 0)
        else -> stringResource(R.string.filter_error_generic)
    }

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PresetButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick) {
        Text(
            label,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}
