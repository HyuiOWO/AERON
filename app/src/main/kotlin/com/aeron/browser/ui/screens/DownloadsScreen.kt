package com.aeron.browser.ui.screens

import android.app.DownloadManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun DownloadsScreen() {
    val context = LocalContext.current

    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Tải xuống", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        androidx.compose.foundation.layout.Spacer(Modifier.padding(12.dp))
        Text(
            "AERON sử dụng trình quản lý tải xuống của hệ thống Android. " +
                "Các tệp được lưu vào thư mục Tải xuống và hiển thị trong thông báo.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.padding(16.dp))
        Button(onClick = {
            runCatching {
                context.startActivity(
                    Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        }) {
            Text("Mở thư mục Tải xuống")
        }
    }
}
