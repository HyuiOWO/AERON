package com.aeron.browser.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.aeron.browser.R
import com.aeron.browser.util.UrlUtils

/**
 * Bottom address bar: a single-line [BasicTextField] pill ~48dp tall with an 8dp
 * horizontal margin. When not focused it shows only the registrable host
 * (domain); tapping it reveals the full URL with the text selected.
 */
@Composable
fun AddressBar(
    url: String,
    isLoading: Boolean,
    isSecure: Boolean,
    onNavigate: (String) -> Unit,
    onReload: () -> Unit,
    blockedCount: Long = 0,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var text by remember(url) { mutableStateOf(url) }
    var selStart by remember { mutableStateOf(0) }
    var selEnd by remember { mutableStateOf(0) }

    // Idle => show the domain only; focused => show (and edit) the full URL.
    val display = if (focused) text else (UrlUtils.hostOf(url) ?: url)
    val selection = if (focused) TextRange(selStart, selEnd) else TextRange.Zero

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp,
        shape = RoundedCornerShape(50),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(48.dp),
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
            BasicTextField(
                value = TextFieldValue(display, selection = selection),
                onValueChange = { nv ->
                    text = nv.text
                    selStart = nv.selection.start
                    selEnd = nv.selection.end
                },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { fs ->
                        if (fs.isFocused) {
                            // Tapping the bar reveals the full URL and selects it all.
                            text = url
                            selStart = 0
                            selEnd = url.length
                        } else if (text != url) {
                            onNavigate(text)
                        }
                    },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onNavigate(text) }),
                textStyle = MaterialTheme.typography.bodyMedium
                    .copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth()) {
                        if (display.isEmpty()) {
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
}
