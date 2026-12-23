package com.aeron.browser.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import android.util.LruCache
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.aeron.browser.AERONApplication
import com.aeron.browser.R
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.ui.rememberReducedMotion
import com.aeron.browser.viewmodel.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.aeron_core.TabState
import uniffi.aeron_core.prettyHost

// Tab grid (v0.6.0): cards in Rust's order (pinned segment first, then groups,
// then ungrouped). All decisions (order, pins, groups, restore stack) live in
// Rust; this screen only draws UiState and forwards gestures as Actions.
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TabsScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
) {
    // Enter-cost probe (v0.6.2): first composition -> effect == content-ready
    // time. The click path itself does no heavy work (captures run in the
    // background; sections arrive pre-segmented from Rust).
    Trace.beginSection("AERON_tabsEnter")
    val enterStart = remember { SystemClock.uptimeMillis() }
    LaunchedEffect(Unit) {
        Trace.endSection()
        Log.i("AERON_PERF", "tabsEnterMs=" + (SystemClock.uptimeMillis() - enterStart))
    }
    val thumbCache = remember { LruCache<String, Bitmap>(32) }
    val thumbTick by browserVm.thumbTick
    val app = LocalContext.current.applicationContext as AERONApplication
    val tabs = browserVm.tabs
    val groups = browserVm.tabGroups
    val closedCount by browserVm.closedCount
    val sortMode by browserVm.sortMode
    val selectedId = browserVm.currentTabId.value
    val reduceMotion = rememberReducedMotion()
    val placeSpec: FiniteAnimationSpec<IntOffset> =
        if (reduceMotion) {
            snap<IntOffset>()
        } else {
            spring<IntOffset>(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )
        }

    var showSortDialog by remember { mutableStateOf(false) }
    var groupTargetId by remember { mutableStateOf<String?>(null) }
    var overflowExpanded by remember { mutableStateOf(false) }

    fun closeAndMaybePop(tab: TabState) {
        val wasLast = tabs.size == 1
        browserVm.closeTab(tab.id)
        if (wasLast) nav.performSafePop()
    }

    val onMoveStep: (TabState, Int) -> Unit = { tab, delta ->
        val idx = tabs.indexOfFirst { it.id == tab.id }
        if (idx >= 0) browserVm.moveTab(tab.id, idx + delta)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${stringResource(R.string.tabs)} · ${tabs.size}") },
                navigationIcon = {
                    IconButton(onClick = { nav.performSafePop() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (closedCount > 0) {
                                browserVm.restoreClosedTab()
                                nav.performSafePop()
                            }
                        },
                        enabled = closedCount > 0,
                    ) {
                        BadgedBox(
                            badge = {
                                if (closedCount > 0) {
                                    Badge { Text(closedCount.toString()) }
                                }
                            },
                        ) {
                            Icon(Icons.Filled.Restore, contentDescription = stringResource(R.string.restore_closed_tab))
                        }
                    }
                    IconButton(onClick = { showSortDialog = true }) {
                        Icon(Icons.Filled.Sort, contentDescription = stringResource(R.string.sort_tabs))
                    }
                    IconButton(
                        onClick = {
                            browserVm.newTab()
                            nav.performSafePop()
                        },
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_tab))
                    }
                    Box {
                        IconButton(onClick = { overflowExpanded = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.menu))
                        }
                        DropdownMenu(expanded = overflowExpanded, onDismissRequest = { overflowExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.new_incognito_tab)) },
                                onClick = {
                                    overflowExpanded = false
                                    browserVm.newTab(incognito = true)
                                    nav.performSafePop()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.restore_closed_tab)) },
                                onClick = {
                                    overflowExpanded = false
                                    if (closedCount > 0) {
                                        browserVm.restoreClosedTab()
                                        nav.performSafePop()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.close_all_tabs)) },
                                onClick = {
                                    overflowExpanded = false
                                    browserVm.closeAllTabs()
                                    nav.performSafePop()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.close_blank_tabs)) },
                                onClick = {
                                    overflowExpanded = false
                                    browserVm.closeBlankTabs()
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
        ) {
            // Sections arrive pre-segmented from Rust (pinned / groups /
            // ungrouped, display order); this screen only draws them.
            val hasGroupSection = browserVm.tabSections.any { it.kind == "group" }
            browserVm.tabSections.forEach { section ->
                if (section.kind != "ungrouped" || hasGroupSection) {
                    item(span = { GridItemSpan(2) }, key = "hdr-" + section.kind + "-" + section.groupId) {
                        // Resolved inside item{}: stringResource needs a
                        // @Composable context (the grid DSL lambda has none).
                        val header =
                            when (section.kind) {
                                "pinned" -> stringResource(R.string.pinned_tabs)
                                "group" -> section.title
                                else -> stringResource(R.string.ungrouped_tabs)
                            }
                        SectionHeader(
                            title = header,
                            onDelete =
                                if (section.kind ==
                                    "group"
                                ) {
                                    ({ browserVm.deleteTabGroup(section.groupId) })
                                } else {
                                    null
                                },
                        )
                    }
                }
                items(section.tabs, key = { "t-" + it.id }, contentType = { "tab" }) { tab ->
                    TabCard(
                        tab = tab,
                        groupName = if (section.kind == "group") section.title else null,
                        isSelected = tab.id == selectedId,
                        thumbnailFile = app.tabManager.thumbnailFile(tab.thumbKey),
                        thumbCache = thumbCache,
                        thumbTick = thumbTick,
                        modifier = Modifier.animateItemPlacement(placeSpec),
                        onSelect = {
                            browserVm.selectTab(tab.id)
                            nav.performSafePop()
                        },
                        onClose = { closeAndMaybePop(tab) },
                        onTogglePin = { browserVm.togglePin(tab.id) },
                        onCloseOthers = { browserVm.closeOthers(tab.id) },
                        onAssignGroup = { groupTargetId = tab.id },
                        onMoveStep = { delta -> onMoveStep(tab, delta) },
                    )
                }
            }
        }
    }

    if (showSortDialog) {
        AlertDialog(
            onDismissRequest = { showSortDialog = false },
            title = { Text(stringResource(R.string.sort_tabs)) },
            text = {
                Column {
                    val modes =
                        listOf(
                            "recent" to R.string.sort_recent,
                            "title" to R.string.sort_title,
                            "url" to R.string.sort_url,
                        )
                    modes.forEach { (mode, labelRes) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    browserVm.sortTabs(mode)
                                    showSortDialog = false
                                }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = sortMode == mode,
                                onClick = {
                                    browserVm.sortTabs(mode)
                                    showSortDialog = false
                                },
                            )
                            Text(stringResource(labelRes))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSortDialog = false }) { Text(stringResource(R.string.close)) }
            },
        )
    }

    groupTargetId?.let { targetId ->
        var newName by remember(targetId) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { groupTargetId = null },
            title = { Text(stringResource(R.string.assign_group)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    groups.forEach { g ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    browserVm.assignTabGroup(targetId, g.id)
                                    groupTargetId = null
                                }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(g.name)
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                browserVm.assignTabGroup(targetId, "")
                                groupTargetId = null
                            }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.no_group))
                    }
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text(stringResource(R.string.new_group_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        onClick = {
                            val gid = browserVm.newTabGroup(newName)
                            if (gid.isNotEmpty()) browserVm.assignTabGroup(targetId, gid)
                            groupTargetId = null
                        },
                        enabled = newName.isNotBlank(),
                    ) {
                        Text(stringResource(R.string.create_group))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { groupTargetId = null }) { Text(stringResource(R.string.close)) }
            },
        )
    }
}

@Composable
private fun SectionHeader(
    title: String,
    onDelete: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (onDelete != null) {
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete_group))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun TabCard(
    tab: TabState,
    groupName: String?,
    isSelected: Boolean,
    thumbnailFile: java.io.File,
    thumbCache: LruCache<String, Bitmap>,
    thumbTick: Int,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onTogglePin: () -> Unit,
    onCloseOthers: () -> Unit,
    onAssignGroup: () -> Unit,
    onMoveStep: (Int) -> Unit,
) {
    var menuExpanded by remember(tab.id) { mutableStateOf(false) }
    var dragY by remember(tab.id) { mutableFloatStateOf(0f) }
    val dismissState =
        rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
                if (value == SwipeToDismissBoxValue.EndToStart) {
                    onClose()
                    true
                } else {
                    false
                }
            },
        )

    // Memory cache first (keyed by thumbKey); decode on IO on a miss. A new
    // thumbTick (background capture finished) re-checks the file in place.
    val bitmap by produceState<Bitmap?>(initialValue = thumbCache.get(tab.thumbKey), tab.thumbKey, thumbTick) {
        if (value == null && tab.thumbKey.isNotEmpty()) {
            value =
                withContext(Dispatchers.IO) {
                    if (thumbnailFile.exists()) BitmapFactory.decodeFile(thumbnailFile.absolutePath) else null
                }?.also { thumbCache.put(tab.thumbKey, it) }
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.close_tab),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
        },
        modifier = modifier,
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationY = dragY }
                    .pointerInput(tab.id) {
                        // Long-press drag: step the card by whole rows; Rust
                        // re-orders (and keeps pinned tabs first) per step.
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragY = 0f },
                            onDragEnd = { dragY = 0f },
                            onDragCancel = { dragY = 0f },
                            onDrag = { change, amount ->
                                change.consume()
                                dragY += amount.y
                                val stepPx = 110.dp.toPx()
                                while (dragY > stepPx) {
                                    onMoveStep(2)
                                    dragY -= stepPx
                                }
                                while (dragY < -stepPx) {
                                    onMoveStep(-2)
                                    dragY += stepPx
                                }
                            },
                        )
                    }.clickable { onSelect() },
        ) {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f),
                ) {
                    val bmp = bitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (tab.isIncognito || tab.onHome || tab.url.isBlank()) {
                                // Blank / incognito tabs never have previews.
                                Icon(
                                    if (tab.isIncognito) Icons.Filled.VisibilityOff else Icons.Filled.Dashboard,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(40.dp),
                                )
                            } else {
                                // Page not captured/rendered yet: host initial.
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            prettyHost(
                                                tab.url,
                                            ).trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                            style = MaterialTheme.typography.titleLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (tab.pinned) {
                        Surface(
                            shape = RoundedCornerShape(bottomEnd = 10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.align(Alignment.TopStart),
                        ) {
                            Icon(
                                Icons.Filled.PushPin,
                                contentDescription = stringResource(R.string.pinned_tabs),
                                modifier = Modifier.padding(6.dp).size(16.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = onClose,
                        colors =
                            IconButtonDefaults.iconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                            ),
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(32.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.close_tab),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(
                        text = tab.title.ifBlank { prettyHost(tab.url).ifBlank { stringResource(R.string.new_tab) } },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text =
                                when {
                                    tab.isIncognito -> stringResource(R.string.incognito_label)
                                    tab.url.isNotBlank() -> prettyHost(tab.url).ifBlank { tab.url }
                                    else -> ""
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isSelected) {
                            Text(
                                text = stringResource(R.string.currently_open),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (groupName != null) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.padding(start = 6.dp),
                            ) {
                                Text(
                                    text = groupName,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.menu))
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(if (tab.pinned) R.string.unpin_tab else R.string.pin_tab),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onTogglePin()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.assign_group)) },
                                    onClick = {
                                        menuExpanded = false
                                        onAssignGroup()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.close_others)) },
                                    onClick = {
                                        menuExpanded = false
                                        onCloseOthers()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.close_tab)) },
                                    onClick = {
                                        menuExpanded = false
                                        onClose()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
