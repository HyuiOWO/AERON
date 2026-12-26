package com.aeron.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.unit.IntOffset
import com.aeron.browser.ui.rememberReducedMotion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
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
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.viewmodel.BrowserViewModel
import com.aeron.browser.viewmodel.StorageViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookmarksScreen(nav: NavHostController, bookmarkVm: StorageViewModel, browserVm: BrowserViewModel) {
    val items by bookmarkVm.filtered.collectAsStateWithLifecycle()
    val query by bookmarkVm.query.collectAsStateWithLifecycle()
    var editingUrl by remember { mutableStateOf<String?>(null) }
    var editingTitle by remember { mutableStateOf("") }

    val reduceMotion = rememberReducedMotion()
    val itemSpec: FiniteAnimationSpec<IntOffset> =
        if (reduceMotion) {
            snap<IntOffset>()
        } else {
            spring<IntOffset>(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.bookmarks)) },
                navigationIcon = {
                    IconButton(onClick = { nav.performSafePop() }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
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
                    placeholder = { Text(stringResource(R.string.search_bookmarks)) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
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
                                .animateItemPlacement(itemSpec)
                                .fillMaxWidth()
                                .clickable {
                                    browserVm.navigate(b.url)
                                    nav.performSafePop()
                                }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(b.title.ifBlank { b.url }, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    b.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            IconButton(onClick = {
                                editingUrl = b.url
                                editingTitle = b.title
                            }) { Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.edit)) }
                            IconButton(onClick = { bookmarkVm.remove(b.url) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete))
                            }
                        }
                    }
                }
            }
        }
    }

    if (editingUrl != null) {
        AlertDialog(
            onDismissRequest = { editingUrl = null },
            title = { Text(stringResource(R.string.edit_bookmark)) },
            text = {
                OutlinedTextField(
                    value = editingTitle,
                    onValueChange = { editingTitle = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.name)) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editingUrl?.let { bookmarkVm.updateTitle(it, editingTitle) }
                    editingUrl = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { editingUrl = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
