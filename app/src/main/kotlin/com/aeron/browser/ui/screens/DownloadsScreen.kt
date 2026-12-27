package com.aeron.browser.ui.screens

import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import com.aeron.browser.browser.DownloadTracker
import com.aeron.browser.browser.DownloadUtil
import com.aeron.browser.ui.performSafePop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.aeron_core.DownloadRow
import uniffi.aeron_core.downloadCategory
import uniffi.aeron_core.downloadDayGroup
import uniffi.aeron_core.downloadEtaSeconds
import uniffi.aeron_core.downloadRetryable
import uniffi.aeron_core.formatDownloadSize

/**
 * In-app downloads manager (v0.7.4 PR3): the Rust ledger rows, newest
 * active first, grouped by day; live progress/speed while the tracker
 * polls DownloadManager. Replaces the old "open the system folder"
 * placeholder (that action remains in the overflow menu).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(nav: NavHostController) {
    val context = LocalContext.current
    val storage = remember { (context.applicationContext as AERONApplication).storage }
    var rows by remember { mutableStateOf<List<DownloadRow>>(emptyList()) }
    val speeds by DownloadTracker.speeds.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            rows = withContext(Dispatchers.IO) { storage.listDownloads() }
        }
    }

    LaunchedEffect(storage) {
        while (true) {
            DownloadTracker.syncOnce(context.applicationContext, storage)
            rows = withContext(Dispatchers.IO) { storage.listDownloads() }
            delay(1000L)
        }
    }

    val grouped = remember(rows) { groupRows(rows, System.currentTimeMillis()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.downloads)) },
                navigationIcon = {
                    IconButton(onClick = { nav.performSafePop() }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = null)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.downloads_clear_finished)) },
                                onClick = {
                                    menuOpen = false
                                    scope.launch {
                                        withContext(Dispatchers.IO) { storage.clearFinishedDownloads() }
                                        refresh()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.downloads_open_folder)) },
                                onClick = {
                                    menuOpen = false
                                    openSystemDownloads(context)
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (rows.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.downloads_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.padding(8.dp))
                Text(
                    stringResource(R.string.downloads_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.padding(16.dp))
                Button(onClick = { openSystemDownloads(context) }) {
                    Text(stringResource(R.string.downloads_open_folder))
                }
            }
        } else {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                grouped.forEach { (groupKey, groupRowsList) ->
                    item(key = "group-$groupKey") {
                        Text(
                            stringResource(groupTitleRes(groupKey)),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                    items(groupRowsList, key = { it.id }) { row ->
                        DownloadRowItem(
                            row = row,
                            speedBps = speeds[row.systemId] ?: 0L,
                            onOpen = { openDownload(context, row) },
                            onRetry = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        storage.deleteDownload(row.id)
                                        val plan = storage.planDownload(row.url, row.filename, row.mime)
                                        val newId =
                                            DownloadUtil.enqueue(context, row.url, null, null, plan.mime, plan.filename)
                                        if (newId > 0) {
                                            storage.recordDownload(newId, row.url, plan.filename, plan.mime, -1L)
                                            DownloadTracker.onEnqueued(newId)
                                        }
                                    }
                                    refresh()
                                }
                            },
                            onCancel = {
                                scope.launch {
                                    DownloadTracker.cancel(context.applicationContext, storage, row.systemId)
                                    refresh()
                                }
                            },
                            onDelete = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { storage.deleteDownload(row.id) }
                                    refresh()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun groupRows(rows: List<DownloadRow>, nowMs: Long): List<Pair<String, List<DownloadRow>>> {
    val order = listOf("today", "yesterday", "this_week", "older")
    val byGroup = rows.groupBy { downloadDayGroup(it.createdTime, nowMs) }
    return order.mapNotNull { key -> byGroup[key]?.let { key to it } }
}

private fun groupTitleRes(groupKey: String): Int = when (groupKey) {
    "yesterday" -> R.string.downloads_group_yesterday
    "this_week" -> R.string.downloads_group_this_week
    "older" -> R.string.downloads_group_older
    else -> R.string.downloads_group_today
}

private fun categoryIcon(category: String): ImageVector = when (category) {
    "image" -> Icons.Filled.Image
    "video" -> Icons.Filled.Movie
    "audio" -> Icons.Filled.MusicNote
    "document" -> Icons.Filled.Description
    "archive" -> Icons.Filled.Archive
    "apk" -> Icons.Filled.Android
    else -> Icons.Filled.Description
}

private fun isActive(row: DownloadRow): Boolean =
    row.status == "Pending" || row.status == "Running" || row.status == "Paused"

@Composable
private fun DownloadRowItem(
    row: DownloadRow,
    speedBps: Long,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val category = remember(row.mime, row.filename) { downloadCategory(row.mime, row.filename) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                categoryIcon(category),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.filename,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    downloadMetaText(row, speedBps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isActive(row)) {
                    Spacer(Modifier.padding(4.dp))
                    if (row.totalBytes > 0) {
                        val fraction = (row.downloadedBytes.toFloat() / row.totalBytes.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = null)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (row.status == "Done") {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.downloads_open)) },
                            onClick = {
                                menuOpen = false
                                onOpen()
                            },
                        )
                    }
                    if (downloadRetryable(row.status)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.downloads_retry)) },
                            onClick = {
                                menuOpen = false
                                onRetry()
                            },
                        )
                    }
                    if (isActive(row)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.downloads_cancel_download)) },
                            onClick = {
                                menuOpen = false
                                onCancel()
                            },
                        )
                    }
                    if (!isActive(row)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.downloads_delete_record)) },
                            onClick = {
                                menuOpen = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun downloadMetaText(row: DownloadRow, speedBps: Long): String {
    val downloaded = formatDownloadSize(row.downloadedBytes)
    val total = formatDownloadSize(row.totalBytes)
    return when (row.status) {
        "Done" ->
            if (row.totalBytes > 0) {
                "${total.value} ${total.unit}"
            } else {
                stringResource(R.string.downloads_unknown_size)
            }
        "Running", "Pending" -> {
            val sizeText =
                if (row.totalBytes > 0) {
                    "${downloaded.value} ${downloaded.unit} / ${total.value} ${total.unit}"
                } else {
                    "${downloaded.value} ${downloaded.unit}"
                }
            val speed = formatDownloadSize(speedBps)
            val eta = downloadEtaSeconds(row.downloadedBytes, row.totalBytes, speedBps)
            val etaText =
                when {
                    eta < 0 -> ""
                    eta < 60 -> " · " + stringResource(R.string.downloads_eta_seconds, eta)
                    else -> " · " + stringResource(R.string.downloads_eta_minutes, eta / 60)
                }
            if (speedBps > 0) {
                "$sizeText · ${speed.value} ${speed.unit}/s$etaText"
            } else {
                sizeText
            }
        }
        "Paused" -> stringResource(R.string.downloads_paused)
        "Failed" -> stringResource(R.string.downloads_failed)
        "Cancelled" -> stringResource(R.string.downloads_cancelled)
        else -> row.status
    }
}

private fun openSystemDownloads(context: android.content.Context) {
    runCatching {
        context.startActivity(
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}

private fun openDownload(context: android.content.Context, row: DownloadRow) {
    val uriText = row.localUri.ifEmpty { queryLocalUri(context, row.systemId) }
    val uri = uriText.toUriOrNull() ?: return
    val intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, row.mime.ifEmpty { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    runCatching { context.startActivity(intent) }
}

private fun String.toUriOrNull(): Uri? = runCatching { Uri.parse(this) }.getOrNull()

private fun queryLocalUri(context: android.content.Context, systemId: Long): String {
    val manager = context.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return ""
    val cursor = manager.query(DownloadManager.Query().setFilterById(systemId)) ?: return ""
    return try {
        if (cursor.moveToFirst()) {
            cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)) ?: ""
        } else {
            ""
        }
    } catch (t: Throwable) {
        ""
    } finally {
        cursor.close()
    }
}
