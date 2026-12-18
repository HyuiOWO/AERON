package com.aeron.browser.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.safeNavigate
import com.aeron.browser.viewmodel.AdblockViewModel

@Composable
fun AdblockSettingsScreen(
    nav: NavHostController,
    adblockVm: AdblockViewModel,
    adblockEnabled: Boolean,
    onToggleAdblock: (Boolean) -> Unit,
) {
    val blocked by adblockVm.blockedCount.collectAsStateWithLifecycle()
    val isReady by adblockVm.isReady.collectAsStateWithLifecycle()
    val error by adblockVm.lastError.collectAsStateWithLifecycle()
    val filterUrl by adblockVm.filterListUrl.collectAsStateWithLifecycle()

    var urlText by remember(filterUrl) { mutableStateOf(filterUrl) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text("Chặn quảng cáo", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))

        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Bật chặn quảng cáo", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = adblockEnabled, onCheckedChange = onToggleAdblock)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

        InfoRow("Trạng thái", if (isReady) "Đang hoạt động" else "Chưa sẵn sàng")
        InfoRow("Yêu cầu đã chặn", blocked.toString())

        TextButton(onClick = adblockVm::resetStats) { Text("Đặt lại thống kê") }

        androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
        Text("Cập nhật danh sách lọc", style = MaterialTheme.typography.titleMedium)
        Text(
            "Nhập URL của một danh sách lọc (EasyList / uBlock Origin). AERON sẽ tải và xây dựng lại bộ lọc.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = urlText,
            onValueChange = { urlText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("URL danh sách lọc") },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = {
                    adblockVm.setFilterListUrl(urlText)
                    adblockVm.updateLists()
                }) { Icon(Icons.Filled.Refresh, contentDescription = "Cập nhật") }
            },
        )

        if (error != null) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            Text("Lỗi: $error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Danh sách trắng", style = MaterialTheme.typography.titleMedium)
            androidx.compose.material3.TextButton(onClick = { nav.safeNavigate(Screen.Whitelist.route) }) {
                Text("Quản lý")
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}
