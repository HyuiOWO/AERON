package com.aeron.browser.browser

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.util.Rational
import android.view.View
import android.webkit.WebView
import com.aeron.browser.R

// PictureInPictureParams construction (v0.7.2, split out of the PiP
// controller in PR2): clamped aspect, sourceRectHint from the live video
// surface, play/pause +-10s RemoteActions over immutable broadcast
// PendingIntents, and the S+ auto-enter/seamless flags. Pure platform
// plumbing — every input comes through [Host], nothing is decided here.
class PipParamsFactory(
    private val context: android.content.Context,
    private val host: Host,
) {
    interface Host {
        fun probeState(): VideoProbeLoop.State

        fun pipModeNow(fullscreen: Boolean): String

        fun isFullscreen(): Boolean

        fun fsView(): View?

        fun pipVideoOnlyTab(): String?

        fun webViewFor(tabId: String): WebView?
    }

    // Re-apply params with the current play state (icon + aspect).
    fun refresh(act: Activity?) {
        try {
            act?.setPictureInPictureParams(build(false))
        } catch (t: Throwable) {
            android.util.Log.e("PipParamsFactory", "refresh failed", t)
        }
    }

    private fun pipActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, PipActionReceiver::class.java).apply { this.action = action }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun pipRemoteActions(): MutableList<RemoteAction> {
        val playing = host.probeState().playing
        fun act(iconRes: Int, title: String, action: String, requestCode: Int) =
            RemoteAction(
                Icon.createWithResource(context, iconRes),
                title,
                title,
                pipActionIntent(action, requestCode),
            )
        val toggleTitle =
            context.getString(if (playing) R.string.pip_pause else R.string.pip_play)
        return mutableListOf(
            act(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                toggleTitle,
                PipActionReceiver.ACTION_TOGGLE,
                1,
            ),
            act(
                android.R.drawable.ic_media_rew,
                context.getString(R.string.pip_seek_back_10),
                PipActionReceiver.ACTION_SEEK_BACK,
                2,
            ),
            act(
                android.R.drawable.ic_media_ff,
                context.getString(R.string.pip_seek_forward_10),
                PipActionReceiver.ACTION_SEEK_FORWARD,
                3,
            ),
        )
    }

    fun build(autoEnter: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        builder.setAspectRatio(aspectRatio())
        // Animation starts from the actual video surface (v0.7.2).
        sourceRect()?.let { builder.setSourceRectHint(it) }
        builder.setActions(pipRemoteActions())
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun sourceRect(): Rect? {
        return try {
            val view = host.fsView() ?: host.pipVideoOnlyTab()?.let { host.webViewFor(it) } ?: return null
            val rect = Rect()
            view.getGlobalVisibleRect(rect)
            if (rect.isEmpty) null else rect
        } catch (t: Throwable) {
            android.util.Log.e("PipParamsFactory", "pipSourceRect failed", t)
            null
        }
    }

    // PiP aspect must stay inside the platform bounds [0.418410, 2.390000].
    private fun aspectRatio(): Rational {
        val w = host.probeState().width
        val h = host.probeState().height
        if (w <= 0 || h <= 0) return Rational(16, 9)
        val ratio = w.toFloat() / h.toFloat()
        return when {
            ratio > 2.39f -> Rational(239, 100)
            ratio < 0.41841f -> Rational(41841, 100000)
            else -> Rational(w, h)
        }
    }

    fun updateAutoEnter(act: Activity) {
        try {
            // Auto-enter stays a fullscreen-custom-view feature: the
            // inline fallback needs JS applied before the window shrinks,
            // which the leave-time probe path handles instead (v0.7.2).
            val enable = host.isFullscreen() && host.pipModeNow(true) != "none"
            act.setPictureInPictureParams(build(autoEnter = enable))
        } catch (t: Throwable) {
            android.util.Log.e("PipParamsFactory", "updatePipAutoEnter failed", t)
        }
    }
}
