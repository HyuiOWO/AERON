package com.aeron.browser.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import com.aeron.browser.StorageManager
import com.aeron.browser.browser.CacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Human-readable byte size (B/KB/MB/GB). Display-only formatting. */
private fun fmtSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var v = bytes.toDouble()
    var i = -1
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024; i++
    }
    return String.format(Locale.US, "%.1f %s", v, units[i])
}

private data class CacheSizes(
    val previews: Long = 0,
    val favicons: Long = 0,
    val filterLists: Long = 0,
    val engineCache: Long = 0,
    val database: Long = 0,
) {
    val total: Long get() = previews + favicons + filterLists + engineCache + database
}

/**
 * Settings -> Cache (v0.6.2 PR3). Sizes come from the Rust core
 * (cache_total_size over the entries CacheManager reports); clearing only
 * ever touches caches — history, bookmarks, settings and cookies are
 * preserved by construction (nothing here calls into storage writes).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CacheScreen(nav: NavHostController) {
    val context = LocalContext.current
    val app = context.applicationContext as AERONApplication
    var allowSaved by remember { mutableStateOf(CacheManager.allowSavedPages) }
    var maxMb by remember { mutableStateOf(CacheManager.maxCacheMb) }
    var refreshTick by remember { mutableStateOf(0) }

    val sizes by produceState(initialValue = CacheSizes(), refreshTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                CacheSizes(
                    previews = CacheManager.totalSize(CacheManager.thumbsDir(context)),
                    favicons = CacheManager.totalSize(CacheManager.faviconsDir(context)),
                    filterLists = CacheManager.dirSize(File(context.filesDir, "filterlists")),
                    engineCache = CacheManager.dirSize(File(context.cacheDir, "engine.cache")),
                    database = CacheManager.dirSize(StorageManager.databaseDir(context)),
                )
            }.getOrDefault(CacheSizes())
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bộ nhớ đệm (Cache)") },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "Dung lượng: ${fmtSize(sizes.total)} " +
                        "(ảnh xem trước ${fmtSize(sizes.previews)}, favicon ${fmtSize(sizes.favicons)}, " +
                        "danh sách lọc ${fmtSize(sizes.filterLists)}, bộ lọc đã biên dịch ${fmtSize(sizes.engineCache)}, " +
                        "cơ sở dữ liệu ${fmtSize(sizes.database)})",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Xóa bộ nhớ đệm không xóa lịch sử, dấu trang, cài đặt hay cookie.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Cho phép mở trang đã lưu khi offline", Modifier.weight(1f))
                    Switch(
                        checked = allowSaved,
                        onCheckedChange = {
                            allowSaved = it
                            CacheManager.setAllowSavedPages(app.storage, it)
                            app.tabManager.refreshCacheModes()
                        },
                    )
                }
            }
            item {
                Text("Giới hạn bộ nhớ đệm", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(100L, 250L, 500L).forEach { mb ->
                        FilterChip(
                            selected = maxMb == mb,
                            onClick = {
                                maxMb = mb
                                CacheManager.setMaxCacheMb(app.storage, mb)
                                refreshTick++
                            },
                            label = { Text("$mb MB") },
                        )
                    }
                }
                Text(
                    "Áp dụng cho ảnh xem trước tab (tối đa 30 MB); bộ nhớ đệm web do hệ thống quản lý.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Button(onClick = {
                    app.tabManager.allWebViews().forEach { runCatching { it.clearCache(true) } }
                    refreshTick++
                }) { Text("Xóa cache web") }
            }
            item {
                Button(onClick = {
                    Thread {
                        CacheManager.clearDir(CacheManager.thumbsDir(context))
                        CacheManager.clearDir(CacheManager.faviconsDir(context))
                        refreshTick++
                    }.start()
                }) { Text("Xóa ảnh xem trước & favicon") }
            }
            item {
                Button(onClick = {
                    app.tabManager.allWebViews().forEach { runCatching { it.clearCache(true) } }
                    Thread {
                        CacheManager.clearDir(CacheManager.thumbsDir(context))
                        CacheManager.clearDir(CacheManager.faviconsDir(context))
                        runCatching { File(context.cacheDir, "engine.cache").delete() }
                        refreshTick++
                    }.start()
                }) { Text("Xóa tất cả cache") }
            }
        }
    }
}
