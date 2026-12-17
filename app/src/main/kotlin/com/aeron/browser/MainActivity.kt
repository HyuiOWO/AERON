package com.aeron.browser

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.aeron.browser.ui.AERONApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A URL opened from another app is handled by AERONApp on first composition.
        intent?.data?.toString()?.let { DeepLinkHandler.pendingUrl = it }
        setContent { AERONApp() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.data?.toString()?.let { DeepLinkHandler.pendingUrl = it }
    }
}
