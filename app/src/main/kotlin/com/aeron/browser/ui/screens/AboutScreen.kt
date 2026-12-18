package com.aeron.browser.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.ui.theme.AERONBackground
import com.aeron.browser.ui.theme.AERONRadius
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
                    IconButton(onClick = { nav.performSafePop() }) {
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
            Surface(
                shape = RoundedCornerShape(AERONRadius.XL),
                color = AERONBackground,
                modifier = Modifier.size(88.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.logo),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(56.dp),
                    )
                }
            }
            Text("AERON Browser", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Text("Phiên bản 0.2.0", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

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
