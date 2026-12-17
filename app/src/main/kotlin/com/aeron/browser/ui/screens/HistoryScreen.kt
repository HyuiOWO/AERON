package com.aeron.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.util.UrlUtils
import com.aeron.browser.viewmodel.BrowserViewModel
import com.aeron.browser.viewmodel.HistoryViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    nav: NavHostController,
    historyVm: HistoryViewModel,
    browserVm: BrowserViewModel,
) {
    val items by historyVm.filtered.collectAsStateWithLifecycle()
    val query by historyVm.query.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = historyVm::setQuery,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Tìm kiếm lịch sử") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
            )
            IconButton(onClick = historyVm::clear) {
                Icon(Icons.Filled.DeleteSweep, contentDescription = "Xóa toàn bộ")
            }
        }

        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.empty_history), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(items, key = { it.id }) { h ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                browserVm.navigate(h.url)
                                nav.popBackStack()
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(h.title.ifBlank { UrlUtils.prettyHost(h.url) }, style = MaterialTheme.typography.bodyLarge)
                            Text(h.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Text(formatTime(h.visitTime), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { historyVm.delete(h.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Xóa mục")
                        }
                    }
                }
            }
        }
    }
}

private fun formatTime(ts: Long): String =
    SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(ts))
