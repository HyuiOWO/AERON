package com.aeron.browser

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.aeron.browser.browser.DownloadCoordinator
import com.aeron.browser.ui.AERONApp

class MainActivity : ComponentActivity() {
    // Storage permission is only needed on API < 29; the result resumes a
    // pending download via the DownloadCoordinator.
    private val storagePermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted -> DownloadCoordinator.onStoragePermissionResult(granted) }

    private val postNotificationsLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { /* notification permission is best-effort; ignore the outcome */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Install the splash screen before Compose takes over; it swaps to
        // Theme.AERON automatically once the first frame is ready.
        installSplashScreen()
        // A URL/text opened from another app is handled by AERONApp's
        // collector (cold start here, warm start in onNewIntent).
        intentText(intent)?.let { DeepLinkHandler.pendingUrl.value = it }

        DownloadCoordinator.activity = this
        DownloadCoordinator.storageLauncher = storagePermissionLauncher

        // Window-level features (video fullscreen, PiP) need the Activity.
        (applicationContext as? AERONApplication)?.tabManager?.activityRef = this

        // On Android 13+ the download-completion notification needs permission.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            postNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent { AERONApp() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Warm start (v0.7.2): the collector in AERONApp dispatches this
        // into Rust the moment it lands, even while the app is running.
        intentText(intent)?.let { DeepLinkHandler.pendingUrl.value = it }
    }

    // VIEW carries the URL as data; SEND carries URL-or-search text.
    private fun intentText(intent: android.content.Intent?): String? {
        intent ?: return null
        if (intent.action == android.content.Intent.ACTION_SEND) {
            return intent
                .getStringExtra(android.content.Intent.EXTRA_TEXT)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }
        return intent.data?.toString()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // File chooser (v0.7.2 PR4): the picker result lands here; the
        // tab manager owns the pending WebView callback.
        (applicationContext as? AERONApplication)?.tabManager?.onFileChooserResult(
            requestCode,
            resultCode,
            data,
        )
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Home / recents while a fullscreen video plays: the manager asks
        // Rust whether PiP may start (v0.7.1 PR2).
        (applicationContext as? AERONApplication)?.tabManager?.onUserLeaveHint()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        (applicationContext as? AERONApplication)?.tabManager?.onPipModeChanged(
            isInPictureInPictureMode,
        )
    }

    override fun onStart() {
        super.onStart()
        // A PiP exit that reaches onStart was an expand back into the app
        // (a PiP close stops the Activity instead): settle it as such.
        (applicationContext as? AERONApplication)?.tabManager?.onActivityStart()
    }

    override fun onStop() {
        super.onStop()
        // PiP dismissed (its close button stops the Activity): the manager
        // ends the source video there (v0.7.1 PR2).
        (applicationContext as? AERONApplication)?.tabManager?.onActivityStop()
    }

    override fun onPause() {
        super.onPause()
        // Pause every WebView so timers / media stop while the app is hidden.
        (applicationContext as? AERONApplication)?.tabManager?.pauseAll()
    }

    override fun onDestroy() {
        val manager = (applicationContext as? AERONApplication)?.tabManager
        if (manager?.activityRef === this) manager.activityRef = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // Resume the WebViews when the app returns to the foreground.
        (applicationContext as? AERONApplication)?.tabManager?.resumeAll()
    }
}
