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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.ui.safeNavigate
import com.aeron.browser.viewmodel.StorageViewModel
import java.text.SimpleDateFormat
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
    Column(Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState()).padding(16.dp)) {
        ToggleRow("Bật chặn quảng cáo", adblockEnabled, onToggleAdblock)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
        InfoRow("Trạng thái", if (isReady) "Đang hoạt động" else "Chưa sẵn sàng")
        InfoRow("Yêu cầu đã chặn", blocked.toString())
        TextButton(onClick = adblockVm::resetStats) { Text("Đặt lại thống kê") }
        Spacer(Modifier.height(8.dp))
        Text("Chẩn đoán", style = MaterialTheme.typography.titleMedium)
        InfoRow("Yêu cầu đã kiểm tra", engineStats.inspected.toString())
        InfoRow("Nguồn engine", engineDiag.ifEmpty { "—" })
        Button(onClick = adblockVm::runFilterTest) { Text("Kiểm tra bộ lọc") }
        for ((sampleUrl, sampleBlocked) in filterTest) {
            Text(if (sampleBlocked) "Chặn: $sampleUrl" else "Không chặn: $sampleUrl", style = MaterialTheme.typography.bodySmall, color = if (sampleBlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(8.dp))
        Text("Mức độ chặn", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PresetButton("Cân bằng", preset == "balanced") { adblockVm.setFilterPreset("balanced") }
            PresetButton("Mạnh", preset == "strong") { adblockVm.setFilterPreset("strong") }
            PresetButton("Tùy chỉnh", preset == "custom") { adblockVm.setFilterPreset("custom") }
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
        ToggleRow("Ẩn khung quảng cáo (cosmetic)", cosmetic, adblockVm::setCosmeticOn)
        ToggleRow("Chặn trình theo dõi", trackers, adblockVm::setTrackersOn)
        ToggleRow("Chặn cửa sổ bật lên", popups, adblockVm::setPopupsOn)

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Danh sách lọc", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = adblockVm::updateAllFilterLists) { Text("Cập nhật tất cả") }
        }
        for (l in lists) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.name, style = MaterialTheme.typography.bodyMedium)
                    val meta = buildString { append("${l.rules} quy tắc"); if (l.updatedMs > 0) append(" · " + fmtDate(l.updatedMs)); if (l.busy) append(" · Đang tải…") }
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (l.error.isNotEmpty()) Text("Lỗi: ${l.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Text(l.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                }
                IconButton(onClick = { adblockVm.updateFilterList(l.id) }) { Icon(Icons.Filled.Refresh, contentDescription = "Cập nhật ${l.name}") }
                Switch(checked = l.enabled, onCheckedChange = { adblockVm.setFilterEnabled(l.id, it) })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
        }

        Spacer(Modifier.height(16.dp))
        Text("Danh sách tùy chỉnh", style = MaterialTheme.typography.titleMedium)
        Text("URL của danh sách lọc riêng (định dạng EasyList/uBlock hoặc hosts).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = urlText, onValueChange = { urlText = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("URL danh sách tùy chỉnh") }, singleLine = true,
            trailingIcon = {
                IconButton(onClick = { adblockVm.setFilterListUrl(urlText); adblockVm.setFilterEnabled("custom", true); adblockVm.updateFilterList("custom") }) { Icon(Icons.Filled.Refresh, contentDescription = "Tải danh sách tùy chỉnh") }
            },
        )

        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Danh sách trắng", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { nav.safeNavigate(Screen.Whitelist.route) }) { Text("Quản lý") }
        }
    }
    }
}

private fun fmtDate(ms: Long): String = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(ms))

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PresetButton(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}
