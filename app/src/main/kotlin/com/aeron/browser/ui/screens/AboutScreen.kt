package com.aeron.browser.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.aeron.browser.ui.Screen
import com.aeron.browser.viewmodel.BrowserViewModel

@Composable
fun AboutScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("AERON Browser", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Text("Phiên bản 0.1.0 (MVP)", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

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
        Text("• Giao diện AMOLED, sáng/tối")
        Text("• Không yêu cầu đăng nhập, không thu thập dữ liệu")

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

        Text("Giấy phép: MPL-2.0", style = MaterialTheme.typography.bodyMedium)

        Button(onClick = { browserVm.navigate("https://github.com/HyuiOWO/AERON") }) {
            Text("Mở kho mã nguồn")
        }
        Button(onClick = { nav.navigate(Screen.Settings.route) }) {
            Text("Quay lại cài đặt")
        }
    }
}
