package com.aeron.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.theme.AERONSpace
import com.aeron.browser.viewmodel.BookmarkViewModel
import com.aeron.browser.viewmodel.BrowserViewModel

private data class Shortcut(val name: String, val url: String, val icon: ImageVector)

private val SHORTCUTS = listOf(
    Shortcut("Google", "google.com", Icons.Filled.Search),
    Shortcut("YouTube", "youtube.com", Icons.Filled.PlayCircle),
    Shortcut("Wikipedia", "wikipedia.org", Icons.Filled.MenuBook),
    Shortcut("GitHub", "github.com", Icons.Filled.Code),
)

@Composable
fun HomeScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
    bookmarkVm: BookmarkViewModel,
) {
    val bookmarks by bookmarkVm.bookmarks.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(AERONSpace.XXL))
        // Theme-aware home logo: white mark on dark backgrounds, dark mark on light.
        // No background box — the mark sits directly on the page background.
        val isLightBg = run {
            val bg = MaterialTheme.colorScheme.background
            (0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue) > 0.5f
        }
        val homeLogo = if (isLightBg) R.drawable.logo_home_light else R.drawable.logo_home
        Image(
            painter = painterResource(homeLogo),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier.size(120.dp),
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.height(AERONSpace.M))
        Text(
            "Nhẹ · Nhanh · Riêng tư · Không quảng cáo",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(AERONSpace.XXL))

        // Square shortcut grid: icon tile + short name, single line (no wrap).
        Text(
            stringResource(R.string.shortcuts),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp),
            userScrollEnabled = false,
        ) {
            gridItems(SHORTCUTS) { s ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { browserVm.navigate(s.url) }
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(52.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                s.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        s.name,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        if (bookmarks.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.bookmarks),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
            LazyRow(Modifier.fillMaxWidth()) {
                items(bookmarks.take(12)) { b ->
                    SuggestionChip(
                        onClick = { browserVm.navigate(b.url) },
                        label = { Text(b.title.ifBlank { b.url }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
        }
    }
}
