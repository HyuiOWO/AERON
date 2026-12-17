package com.aeron.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.aeron.browser.R
import com.aeron.browser.ui.utils.UrlUtils

/**
 * Address bar + toolbar, merged into a single bottom block.
 *
 * Normal state: [back] · address (weight) · [tab count] · [menu].
 * Tapping the address expands it to full width (hides the tool buttons) and lets
 * the user edit the full URL with select-all. The Forward / Home / Reload actions
 * move into the [menu] dropdown.
 *
 * Expand controls: [minimize] (collapse, no navigation) · [clear X] (clear text,
 * keep cursor) · [copy] (copy URL, parent shows a "copied" snackbar).
 *
 * Navigation happens ONLY on ImeAction.Go — never on focus loss.
 */
@Composable
fun AddressBar(
    modifier: Modifier = Modifier,
    url: String,
    title: String? = null,
    isSecure: Boolean = false,
    isLoading: Boolean = false,
    canGoBack: Boolean = false,
    canGoForward: Boolean = false,
    blockedCount: Int = 0,
    tabCount: Int = 0,
    isBookmarked: Boolean = false,
    expanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    onNavigate: (String) -> Unit = {},
    onCopy: () -> Unit = {},
    onMinimize: () -> Unit = {},
    onBack: () -> Unit = {},
    onForward: () -> Unit = {},
    onHome: () -> Unit = {},
    onReload: () -> Unit = {},
    onStop: () -> Unit = {},
    onMenu: () -> Unit = {},
    onTabCount: () -> Unit = {},
    onNewTab: () -> Unit = {},
    onCloseTab: () -> Unit = {},
    onHistory: () -> Unit = {},
    onBookmarks: () -> Unit = {},
    onSettings: () -> Unit = {},
    onAbout: () -> Unit = {},
    onBookmarkToggle: () -> Unit = {},
) {
    // Single TextFieldValue kept across recompositions so Vietnamese (and any)
    // text composition is never broken by a state reset. We never recreate it via
    // remember(url); updates go through the effects below.
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(UrlUtils.hostOf(url) ?: url, TextRange.Zero))
    }
    var focused by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    // Keep the shown text in sync with navigation while NOT being edited.
    LaunchedEffect(url) {
        if (!focused) {
            textFieldValue = textFieldValue.copy(
                text = UrlUtils.hostOf(url) ?: url,
                selection = TextRange.Zero
            )
        }
    }

    // Expand / collapse drives focus + keyboard.
    LaunchedEffect(expanded) {
        if (expanded) {
            textFieldValue = TextFieldValue(text = url, selection = TextRange(0, url.length))
            focusRequester.requestFocus()
            keyboardController?.show()
        } else {
            textFieldValue = textFieldValue.copy(
                text = UrlUtils.hostOf(url) ?: url,
                selection = TextRange.Zero
            )
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (!expanded) {
            IconButton(
                onClick = onBack,
                enabled = canGoBack,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
        }

        TextField(
            value = textFieldValue,
            onValueChange = { textFieldValue = it },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { fs ->
                    // FIX: previously `focused` was never assigned, so the bar always
                    // showed the domain. Mirror the real focus state here.
                    focused = fs.isFocused
                    if (fs.isFocused) onExpandedChange(true)
                },
            placeholder = { Text(stringResource(R.string.address_hint)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            leadingIcon = if (!expanded) {
                {
                    if (isLoading) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (isSecure) Icons.Filled.Lock else Icons.Filled.LockOpen,
                            contentDescription = stringResource(
                                if (isSecure) R.string.secure else R.string.insecure
                            ),
                            tint = if (isSecure) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else null,
            trailingIcon = if (!expanded && blockedCount > 0) {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Block,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = blockedCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(start = 2.dp)
                        )
                    }
                }
            } else null,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go
            ),
            keyboardActions = KeyboardActions(
                onGo = {
                    // Navigate on Go only. The special handling lets the user re-submit
                    // the current URL (e.g. to retry a failed load) even if unchanged.
                    onNavigate(textFieldValue.text.trim())
                    onExpandedChange(false)
                }
            ),
            colors = TextFieldDefaults.colors(
                unfocusedContainerColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            )
        )

        if (expanded) {
            // Edit controls: minimize (collapse, no navigate) · clear · copy.
            IconButton(onClick = onMinimize) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.minimize_address)
                )
            }
            IconButton(onClick = {
                textFieldValue = TextFieldValue(text = "", selection = TextRange.Zero)
            }) {
                Icon(
                    imageVector = Icons.Filled.Clear,
                    contentDescription = stringResource(R.string.clear_address)
                )
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(R.string.copy_url)
                )
            }
        } else {
            IconButton(onClick = onTabCount) {
                Icon(
                    imageVector = Icons.Filled.Tab,
                    contentDescription = stringResource(R.string.tabs)
                )
            }
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    imageVector = Icons.Filled.Menu,
                    contentDescription = stringResource(R.string.menu)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home)) },
                    onClick = { menuExpanded = false; onHome() },
                    leadingIcon = { Icon(Icons.Filled.Home, contentDescription = null) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.forward)) },
                    onClick = { menuExpanded = false; onForward() },
                    leadingIcon = {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    },
                    enabled = canGoForward
                )
                DropdownMenuItem(
                    text = { Text(stringResource(if (isLoading) R.string.stop else R.string.reload)) },
                    onClick = { menuExpanded = false; if (isLoading) onStop() else onReload() },
                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) }
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.add_bookmark)) },
                    onClick = { menuExpanded = false; onBookmarkToggle() },
                    leadingIcon = {
                        Icon(
                            if (isBookmarked) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = null
                        )
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.new_tab)) },
                    onClick = { menuExpanded = false; onNewTab() },
                    leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.close_tab)) },
                    onClick = { menuExpanded = false; onCloseTab() },
                    leadingIcon = { Icon(Icons.Filled.Clear, contentDescription = null) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history)) },
                    onClick = { menuExpanded = false; onHistory() },
                    leadingIcon = { Icon(Icons.Filled.History, contentDescription = null) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.bookmarks)) },
                    onClick = { menuExpanded = false; onBookmarks() },
                    leadingIcon = { Icon(Icons.Filled.BookmarkBorder, contentDescription = null) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.settings)) },
                    onClick = { menuExpanded = false; onSettings() },
                    leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.about)) },
                    onClick = { menuExpanded = false; onAbout() },
                    leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) }
                )
            }
        }
    }
}
