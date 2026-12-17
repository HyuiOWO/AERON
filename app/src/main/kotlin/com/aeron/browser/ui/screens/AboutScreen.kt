package com.aeron.browser.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.theme.AERONSpace
import com.aeron.browser.viewmodel.BrowserViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about)) },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Theme-aware home logo: white mark on dark backgrounds, dark mark on light.
            val isLightBg = run {
                val bg = MaterialTheme.colorScheme.background
                (0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue) > 0.5f
            }
            val aboutLogo = if (isLightBg) R.drawable.logo_home_light else R.drawable.logo_home
            Image(
                painter = painterResource(aboutLogo),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(120.dp),
                contentScale = ContentScale.Fit,
            )
            Text("AERON Browser", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Text("Phiên bản 0.4.0", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            Text(
                "AERON là trình duyệt Android mã nguồn mở, nhẹ, nhanh và ưu tiên quyền riêng tư. " +
                    "Cốt lõi chặn quảng cáo được viết bằng Rust (adblock-rust của Brave) và kết nối với " +
                    "Android qua UniFFI. Giao diện sử dụng Jetpack Compose và Android System WebView.",
                style = MaterialTheme.typography.bodyMedium,
            )

            Text("Tính năng cốt lõi:", style = MaterialTheme.typography.titleMedium)
            Text("• Chặn quảng cáo & tracker tích hợp sẵn")
            Text("• Nhiều tab, lịch sử và dấu trang (SQLite)")
            Text("• Giao diện Sáng / Tối / Tối (AMOLED)")
            Text("• Không yêu cầu đăng nhập, không thu thập dữ liệu")

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            Text("Giấy phép: MPL-2.0", style = MaterialTheme.typography.bodyMedium)

            Button(onClick = { browserVm.navigate("https://github.com/HyuiOWO/AERON") }) {
                Text(stringResource(R.string.open_source))
            }
        }
    }
}
