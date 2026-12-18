package com.aeron.browser.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.util.UrlUtils
import com.aeron.browser.viewmodel.BrowserViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabsScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
) {
    val tabs = browserVm.tabs

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tabs)) },
                navigationIcon = {
                    IconButton(onClick = { nav.performSafePop() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { browserVm.newTab() },
                containerColor = MaterialTheme.colorScheme.primary,
            ) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_tab))
            }
        },
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            items(tabs, key = { it.id }) { tab ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            browserVm.selectTab(tab.id)
                            nav.performSafePop()
                        },
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = tab.title.ifBlank { UrlUtils.prettyHost(tab.url).ifBlank { stringResource(R.string.new_tab) } },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (tab.url.isNotBlank()) {
                                Text(
                                    text = tab.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            if (tab.isIncognito) {
                                Text(
                                    text = "Ẩn danh",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        IconButton(onClick = {
                            browserVm.closeTab(tab.id)
                            if (browserVm.tabs.isEmpty()) nav.performSafePop()
                        }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close_tab))
                        }
                    }
                }
            }
        }
    }
}
