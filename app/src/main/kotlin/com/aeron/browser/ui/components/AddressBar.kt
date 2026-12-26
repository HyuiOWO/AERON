package com.aeron.browser.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aeron.browser.R
import com.aeron.browser.ui.rememberReducedMotion
import com.aeron.browser.ui.theme.AERONMotion
import com.aeron.browser.ui.theme.AERONRadius
import uniffi.aeron_core.SuggestionRow

/**
 * Bottom omnibox (~44dp pill). The `expanded` flag is the single source of
 * truth for the bar's mode and is owned by the caller (BrowserScreen) so the
 * system Back press can collapse it before doing anything else.
 *
 * Collapsed, the bar shows the Rust-built bare host ([displayHost] — scheme,
 * www. and path already stripped) with a favicon-style hint on blank tabs;
 * the leading icon is a shield with the per-page blocked-ad count, or the
 * HTTPS lock. Tapping expands an editable [BasicTextField] seeded with the
 * full URL and fully selected, plus Copy / Clear / Paste actions and Rust
 * omnibox suggestions (bookmarks + history, accent-insensitive) listed above
 * the pill. The field is created fresh on each expand and auto-focuses
 * exactly once, so it never overwrites characters the user is typing and
 * Vietnamese Telex composition stays intact.
 */
@Composable
fun AddressBar(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    url: String,
    displayHost: String = "",
    isLoading: Boolean,
    isSecure: Boolean,
    onNavigate: (String) -> Unit,
    onReload: () -> Unit,
    blockedCount: Long = 0,
    suggestions: List<SuggestionRow> = emptyList(),
    onQueryChange: (String) -> Unit = {},
    onSiteInfo: () -> Unit = {},
    onSwipeNext: () -> Unit = {},
    onSwipePrev: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        val reduceMotion = rememberReducedMotion()
        AnimatedVisibility(
            visible = expanded && suggestions.isNotEmpty(),
            enter =
            if (reduceMotion) {
                EnterTransition.None
            } else {
                fadeIn(tween(AERONMotion.DurationMedium)) +
                    expandVertically(tween(AERONMotion.DurationMedium))
            },
            exit =
            if (reduceMotion) {
                ExitTransition.None
            } else {
                fadeOut(tween(AERONMotion.DurationShort)) +
                    shrinkVertically(tween(AERONMotion.DurationShort))
            },
        ) {
            Column {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    tonalElevation = 3.dp,
                    shape = RoundedCornerShape(AERONRadius.Large),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                ) {
                    Column {
                        suggestions.take(5).forEach { row ->
                            Row(
                                modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onNavigate(row.url) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    when {
                                        row.kind == "search" -> Icons.Rounded.Search
                                        row.isBookmark || row.kind == "bookmark" -> Icons.Rounded.Star
                                        else -> Icons.Rounded.History
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        row.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (row.host.isNotEmpty()) {
                                        Text(
                                            row.host,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 3.dp,
            shape = CircleShape,
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .height(44.dp),
        ) {
            if (expanded) {
                ExpandedAddressBar(
                    url = url,
                    isLoading = isLoading,
                    onNavigate = {
                        onNavigate(it)
                        onExpandedChange(false)
                    },
                    onCollapse = { onExpandedChange(false) },
                    onReload = onReload,
                    onQueryChange = onQueryChange,
                )
            } else {
                CollapsedAddressBar(
                    displayHost = displayHost,
                    isLoading = isLoading,
                    isSecure = isSecure,
                    blockedCount = blockedCount,
                    onExpand = { onExpandedChange(true) },
                    onReload = onReload,
                    onSiteInfo = onSiteInfo,
                    onSwipeNext = onSwipeNext,
                    onSwipePrev = onSwipePrev,
                )
            }
        }
    }
}

@Composable
private fun CollapsedAddressBar(
    displayHost: String,
    isLoading: Boolean,
    isSecure: Boolean,
    blockedCount: Long,
    onExpand: () -> Unit,
    onReload: () -> Unit,
    onSiteInfo: () -> Unit,
    onSwipeNext: () -> Unit,
    onSwipePrev: () -> Unit,
) {
    // Swipe sideways on the collapsed bar to switch tabs (v0.7.0 PR3): Rust
    // decides the target tab; this only measures the drag. Left = next.
    var dragTotal by remember { mutableFloatStateOf(0f) }
    val swipeModifier =
        Modifier.pointerInput(onSwipeNext, onSwipePrev) {
            detectHorizontalDragGestures(
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    dragTotal += dragAmount
                },
                onDragEnd = {
                    val threshold = 64.dp.toPx()
                    when {
                        dragTotal < -threshold -> onSwipeNext()
                        dragTotal > threshold -> onSwipePrev()
                    }
                    dragTotal = 0f
                },
                onDragCancel = { dragTotal = 0f },
            )
        }
    Row(
        modifier =
        Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
            .then(swipeModifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .clickable(onClick = onSiteInfo)
                .padding(end = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (blockedCount > 0) {
                    // Shield + count of ads blocked on the page being viewed.
                    Icon(
                        Icons.Rounded.Shield,
                        contentDescription = stringResource(R.string.blocked_count, blockedCount),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        blockedCount.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        if (isSecure) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription =
                        if (isSecure) {
                            stringResource(
                                R.string.secure,
                            )
                        } else {
                            stringResource(R.string.insecure)
                        },
                        tint =
                        if (isSecure) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        // Bare host when a page is loaded; a faint search hint on Home.
        Text(
            displayHost.ifBlank { stringResource(R.string.address_hint) },
            modifier =
            Modifier
                .weight(1f)
                .clickable(onClick = onExpand),
            style = MaterialTheme.typography.bodyMedium,
            color =
            if (displayHost.isBlank()) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onReload, modifier = Modifier.size(40.dp)) {
            Icon(
                if (isLoading) Icons.Rounded.Stop else Icons.Rounded.Refresh,
                contentDescription =
                if (isLoading) stringResource(R.string.stop) else stringResource(R.string.reload),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExpandedAddressBar(
    url: String,
    isLoading: Boolean,
    onNavigate: (String) -> Unit,
    onCollapse: () -> Unit,
    onReload: () -> Unit,
    onQueryChange: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val focusRequester = remember { FocusRequester() }

    // The field is created fresh on each expand, seeded with the current URL and
    // fully selected. Because it is recomposed only while expanded, it never
    // overwrites text the user is typing. onValueChange keeps the field's own
    // selection/cursor, so Telex composition stays intact.
    var field by remember(url) { mutableStateOf(TextFieldValue(url, TextRange(0, url.length))) }

    // Focus exactly once when the field appears; report edits so the caller
    // can fetch Rust suggestions (debounced there).
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    LaunchedEffect(field.text) { onQueryChange(field.text) }

    Row(
        modifier =
        Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Minimize: collapse back to the domain-only view.
        IconButton(onClick = onCollapse, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.collapse),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BasicTextField(
            value = field,
            onValueChange = { field = it },
            modifier =
            Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onNavigate(field.text) }),
            textStyle =
            MaterialTheme.typography.bodyMedium
                .copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth()) {
                    if (field.text.isEmpty()) {
                        Text(
                            stringResource(R.string.address_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    inner()
                }
            },
        )
        // Clear the text but keep the cursor in the field.
        IconButton(onClick = { field = TextFieldValue("", TextRange(0, 0)) }, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = stringResource(R.string.clear),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Copy the current text (or the loaded URL when empty).
        IconButton(
            onClick = { clipboard.setText(AnnotatedString(field.text.ifEmpty { url })) },
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                Icons.Rounded.ContentCopy,
                contentDescription = stringResource(R.string.copy),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Paste the clipboard into the field (cursor lands at the end).
        IconButton(
            onClick = {
                clipboard.getText()?.text?.let { field = TextFieldValue(it, TextRange(it.length)) }
            },
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                Icons.Rounded.ContentPaste,
                contentDescription = stringResource(R.string.paste),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onReload, modifier = Modifier.size(40.dp)) {
            Icon(
                if (isLoading) Icons.Rounded.Stop else Icons.Rounded.Refresh,
                contentDescription =
                if (isLoading) stringResource(R.string.stop) else stringResource(R.string.reload),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
