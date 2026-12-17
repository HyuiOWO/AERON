package com.aeron.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.model.SearchEngines
import com.aeron.browser.ui.Screen
import com.aeron.browser.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
    nav: NavHostController,
    settingsVm: SettingsViewModel,
) {
    val adblockEnabled by settingsVm.adblockEnabled.collectAsStateWithLifecycle()
    val themeMode by settingsVm.themeMode.collectAsStateWithLifecycle()
    val searchEngineId by settingsVm.searchEngineId.collectAsStateWithLifecycle()

    var showTheme by remember { mutableStateOf(false) }
    var showEngine by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text("Cài đặt", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Spacer8()

        SectionTitle("Chặn quảng cáo")
        SwitchRow(
            label = "Bật chặn quảng cáo",
            checked = adblockEnabled,
            onChecked = settingsVm::setAdblockEnabled,
        )
        ClickableRow("Cài đặt chặn quảng cáo") { nav.navigate(Screen.Adblock.route) }
        ClickableRow("Danh sách trắng (whitelist)") { nav.navigate(Screen.Whitelist.route) }
        Spacer8()

        SectionTitle("Giao diện & Tìm kiếm")
        ClickableRow("Giao diện: ${themeLabel(themeMode)}") { showTheme = true }
        ClickableRow("Công cụ tìm kiếm: ${SearchEngines.byId(searchEngineId).name}") { showEngine = true }
        Spacer8()

        SectionTitle("Dữ liệu")
        ClickableRow("Lịch sử") { nav.navigate(Screen.History.route) }
        ClickableRow("Dấu trang") { nav.navigate(Screen.Bookmarks.route) }
        ClickableRow("Tải xuống") { nav.navigate(Screen.Downloads.route) }
        Spacer8()

        SectionTitle("Về AERON")
        ClickableRow("Thông tin về AERON") { nav.navigate(Screen.About.route) }
    }

    if (showTheme) {
        SingleChoiceDialog(
            title = "Giao diện",
            options = listOf("SYSTEM" to "Hệ thống", "LIGHT" to "Sáng", "DARK" to "Tối (AMOLED)"),
            current = themeMode,
            onChoose = { settingsVm.setThemeMode(it); showTheme = false },
            onDismiss = { showTheme = false },
        )
    }
    if (showEngine) {
        SingleChoiceDialog(
            title = "Công cụ tìm kiếm",
            options = SearchEngines.ALL.map { it.id to it.name },
            current = searchEngineId,
            onChoose = { settingsVm.setSearchEngine(it); showEngine = false },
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
private fun Spacer8() = androidx.compose.foundation.layout.Spacer(Modifier.padding(4.dp))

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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}

private fun themeLabel(mode: String): String = when (mode) {
    "LIGHT" -> "Sáng"
    "DARK" -> "Tối (AMOLED)"
    else -> "Hệ thống"
}
