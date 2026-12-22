package com.aeron.browser.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.aeron.browser.R
import uniffi.aeron_core.hostOf

/**
 * Bottom address bar (~48dp). The `expanded` flag is the single source of truth
 * for the bar's mode and is owned by the caller (BrowserScreen) so the system
 * Back press can collapse it before doing anything else.
 *
 * When collapsed the bar shows only the registrable host (domain); tapping it
 * expands an editable [BasicTextField] with the full URL pre-selected. The field
 * is created fresh on each expand and auto-focuses exactly once, so it never
 * overwrites characters the user is typing. Navigation only happens when the
 * user presses Go — collapsing or losing focus does not navigate. This keeps
 * Vietnamese Telex input stable.
 */
@Composable
fun AddressBar(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    url: String,
    isLoading: Boolean,
    isSecure: Boolean,
    onNavigate: (String) -> Unit,
    onReload: () -> Unit,
    blockedCount: Long = 0,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val host = hostOf(url) ?: url
    // Smooth shrink while scrolling a long page (Rust decides `compact` via
    // PageScrolled; expanded/editing always shows the full height).
    val barHeight by animateDpAsState(
        targetValue = if (compact && !expanded) 38.dp else 48.dp,
        animationSpec = tween(durationMillis = 220),
        label = "addressBarHeight",
    )

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp,
        shape = RoundedCornerShape(50),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(barHeight),
    ) {
        if (expanded) {
            ExpandedAddressBar(
                url = url,
                isLoading = isLoading,
                isSecure = isSecure,
                blockedCount = blockedCount,
                onNavigate = {
                    onNavigate(it)
                    onExpandedChange(false)
                },
                onCollapse = { onExpandedChange(false) },
                onReload = onReload,
            )
        } else {
            CollapsedAddressBar(
                host = host,
                isLoading = isLoading,
                isSecure = isSecure,
                blockedCount = blockedCount,
                onExpand = { onExpandedChange(true) },
                onReload = onReload,
            )
        }
    }
}

@Composable
private fun CollapsedAddressBar(
    host: String,
    isLoading: Boolean,
    isSecure: Boolean,
    blockedCount: Long,
    onExpand: () -> Unit,
    onReload: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (isSecure) Icons.Filled.Lock else Icons.Filled.LockOpen,
            contentDescription = if (isSecure) stringResource(R.string.secure) else stringResource(R.string.insecure),
            tint = if (isSecure) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        // Tap the domain to reveal the editable field.
        Text(
            host,
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onExpand),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        if (blockedCount > 0) {
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.blocked_count, blockedCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        IconButton(onClick = onReload) {
            Icon(
                if (isLoading) Icons.Filled.Stop else Icons.Filled.Refresh,
                contentDescription = if (isLoading) stringResource(R.string.stop) else stringResource(R.string.reload),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExpandedAddressBar(
    url: String,
    isLoading: Boolean,
    isSecure: Boolean,
    blockedCount: Long,
    onNavigate: (String) -> Unit,
    onCollapse: () -> Unit,
    onReload: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val focusRequester = remember { FocusRequester() }

    // The field is created fresh on each expand, seeded with the current URL and
    // fully selected. Because it is recomposed only while expanded, it never
    // overwrites text the user is typing. onValueChange keeps the field's own
    // selection/cursor, so Telex composition stays intact.
    var field by remember(url) { mutableStateOf(TextFieldValue(url, TextRange(0, url.length))) }

    // Focus exactly once when the field appears.
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Minimize: collapse back to the domain-only view.
        IconButton(onClick = onCollapse) {
            Icon(
                Icons.Filled.Close,
                contentDescription = stringResource(R.string.collapse),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BasicTextField(
            value = field,
            onValueChange = { field = it },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onNavigate(field.text) }),
            textStyle = MaterialTheme.typography.bodyMedium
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
        IconButton(onClick = { field = TextFieldValue("", TextRange(0, 0)) }) {
            Icon(
                Icons.Filled.Close,
                contentDescription = stringResource(R.string.clear),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Copy the current text (or the loaded URL when empty).
        IconButton(onClick = { clipboard.setText(AnnotatedString(field.text.ifEmpty { url })) }) {
            Icon(
                Icons.Filled.ContentCopy,
                contentDescription = stringResource(R.string.copy),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (blockedCount > 0) {
            Text(
                stringResource(R.string.blocked_count, blockedCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        IconButton(onClick = onReload) {
            Icon(
                if (isLoading) Icons.Filled.Stop else Icons.Filled.Refresh,
                contentDescription = if (isLoading) stringResource(R.string.stop) else stringResource(R.string.reload),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
