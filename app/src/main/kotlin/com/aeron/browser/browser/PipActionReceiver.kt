package com.aeron.browser.browser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aeron.browser.AERONApplication

/**
 * Receives PiP RemoteAction taps (play/pause, seek ±10s, v0.7.2).
 * Registered dynamically (RECEIVER_NOT_EXPORTED) by TabWebViewManager for
 * the PiP phase only; forwards to the manager on the main thread.
 */
class PipActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            val action = intent.action ?: return
            val app = context.applicationContext as? AERONApplication ?: return
            app.tabManager.handlePipAction(action)
        } catch (t: Throwable) {
            android.util.Log.e("PipActionReceiver", "onReceive failed", t)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.aeron.browser.pip.TOGGLE"
        const val ACTION_SEEK_BACK = "com.aeron.browser.pip.SEEK_BACK"
        const val ACTION_SEEK_FORWARD = "com.aeron.browser.pip.SEEK_FORWARD"
    }
}
