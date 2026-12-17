package com.aeron.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.aeron.browser.R
import com.aeron.browser.viewmodel.BookmarkViewModel
import com.aeron.browser.viewmodel.BrowserViewModel

@Composable
fun BookmarksScreen(
    nav: NavHostController,
    bookmarkVm: BookmarkViewModel,
    browserVm: BrowserViewModel,
) {
    val items by bookmarkVm.filtered.collectAsStateWithLifecycle()
    val query by bookmarkVm.query.collectAsStateWithLifecycle()
    var editingUrl by remember { mutableStateOf<String?>(null) }
    var editingTitle by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = bookmarkVm::setQuery,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Tìm kiếm dấu trang") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
            )
        }

        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.empty_bookmarks), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(items, key = { it.url }) { b ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                browserVm.navigate(b.url)
                                nav.popBackStack()
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(b.title.ifBlank { b.url }, style = MaterialTheme.typography.bodyLarge)
                            Text(b.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(onClick = {
                            editingUrl = b.url
                            editingTitle = b.title
                        }) { Icon(Icons.Filled.Edit, contentDescription = "Sửa tên") }
                        IconButton(onClick = { bookmarkVm.remove(b.url) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Xóa dấu trang")
                        }
                    }
                }
            }
        }
    }

    if (editingUrl != null) {
        AlertDialog(
            onDismissRequest = { editingUrl = null },
            title = { Text("Sửa tên dấu trang") },
            text = {
                OutlinedTextField(
                    value = editingTitle,
                    onValueChange = { editingTitle = it },
                    singleLine = true,
                    label = { Text("Tên") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editingUrl?.let { bookmarkVm.updateTitle(it, editingTitle) }
                    editingUrl = null
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { editingUrl = null }) { Text("Hủy") } },
        )
    }
}
