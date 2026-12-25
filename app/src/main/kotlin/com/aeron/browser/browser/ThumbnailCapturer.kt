package com.aeron.browser.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.webkit.WebView
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

// Tab thumbnail capture (v0.6.2 thread split, extracted in v0.7.2 PR2):
// all WebView/View reads happen on the MAIN thread (WebView methods throw
// CalledFromWrongThreadException elsewhere); PixelCopy and the WebP encode
// run on dedicated background threads. Failures skip silently, never crash.
class ThumbnailCapturer(
    private val context: android.content.Context,
    private val mainHandler: Handler,
    private val webViewFor: (String) -> WebView?,
    private val pageUrlFor: (String) -> String?,
    private val onReady: (String) -> Unit,
) {
    val ioExecutor = Executors.newSingleThreadExecutor()

    private fun thumbsDir(): File = File(context.cacheDir, "thumbs")

    // Preview file for a Rust-issued thumbnail key (tab grid). The file may
    // not exist yet — callers fall back to a placeholder.
    fun thumbnailFile(thumbKey: String): File =
        File(thumbsDir(), thumbKey.replace("/", "_") + ".webp")

    // Drop a pending debounced capture for [id] (pause/destroy paths).
    fun cancelPending(id: String) {
        pendingCaptures.remove(id)?.let { mainHandler.removeCallbacks(it) }
    }

    // Cancel pending capture and delete the tab's preview files (tab gone).
    fun destroyTab(tabId: String) {
        cancelPending(tabId)
        ioExecutor.execute {
            try {
                thumbsDir().listFiles()?.forEach { if (it.name.startsWith("$tabId-")) it.delete() }
            } catch (t: Throwable) {
                android.util.Log.e("ThumbnailCapturer", "thumb cleanup failed", t)
            }
        }
    }

    private val captureThread = android.os.HandlerThread("aeron-thumb").apply { start() }
    private val captureHandler = android.os.Handler(captureThread.looper)

    private data class CaptureSnap(
        val window: android.view.Window,
        val decorW: Int,
        val decorH: Int,
        val viewW: Int,
        val locX: Int,
        val locY: Int,
        val id: String,
        val key: String,
    )

    private val pendingCaptures = ConcurrentHashMap<String, Runnable>()
    private val bitmapPool = ArrayDeque<Bitmap>()


    private fun obtainBitmap(w: Int, h: Int): Bitmap = synchronized(bitmapPool) {
        bitmapPool.firstOrNull { it.width == w && it.height == h }?.also { bitmapPool.remove(it) }
    } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

    private fun recycleBitmap(b: Bitmap) {
        synchronized(bitmapPool) {
            if (bitmapPool.size <
                3
            ) {
                bitmapPool.add(b)
            } else {
                b.recycle()
            }
        }
    }

    /** Debounced idle-time capture (600ms after the request, per tab). */
    fun scheduleCapture(id: String, thumbKey: String) {
        try {
            pendingCaptures.remove(id)?.let { mainHandler.removeCallbacks(it) }
            val r =
                Runnable {
                    pendingCaptures.remove(id)
                    captureThumbnail(id, thumbKey)
                }
            pendingCaptures[id] =
                r
            mainHandler.postDelayed(r, 600)
        } catch (
            t: Throwable,
        ) {
            android.util.Log.e("ThumbnailCapturer", "scheduleCapture failed", t)
        }
    }

    /** Capture now: WebView state snapshotted on main, PixelCopy on the capture thread; failures skip, never crash. */
    fun captureThumbnail(id: String, thumbKey: String) {
        try {
            mainHandler.post { captureOnMain(id, thumbKey) }
        } catch (
            t: Throwable,
        ) {
            android.util.Log.e("ThumbnailCapturer", "captureThumbnail failed", t)
        }
    }

    private fun captureOnMain(id: String, thumbKey: String) {
        try {
            val wv =
                webViewFor(id) ?: return
            if (thumbKey.isEmpty() ||
                wv.width <= 0 ||
                wv.height <= 0 ||
                (pageUrlFor(id) ?: "").let { it.isBlank() || it == "about:blank" } ||
                wv.progress < 100 ||
                !wv.isAttachedToWindow
            ) {
                return
            }
            val window =
                generateSequence(wv.context) {
                    (it as? android.content.ContextWrapper)?.baseContext
                }.filterIsInstance<android.app.Activity>().firstOrNull()?.window
                    ?: return
            val decor = window.decorView
            if (decor.width <= 0 || decor.height <= 0) return
            val loc = IntArray(2)
            wv.getLocationOnScreen(loc)
            captureHandler.post {
                captureInBackground(
                    CaptureSnap(window, decor.width, decor.height, wv.width, loc[0], loc[1], id, thumbKey),
                )
            }
        } catch (t: Throwable) {
            android.util.Log.e("ThumbnailCapturer", "captureOnMain failed", t)
        }
    }

    private fun captureInBackground(s: CaptureSnap) {
        try {
            val src = Bitmap.createBitmap(s.decorW, s.decorH, Bitmap.Config.ARGB_8888)
            try {
                android.view.PixelCopy.request(
                    s.window,
                    src,
                    object : android.view.PixelCopy.OnPixelCopyFinishedListener {
                        override fun onPixelCopyFinished(result: Int) {
                            try {
                                if (result !=
                                    android.view.PixelCopy.SUCCESS
                                ) {
                                    src.recycle()
                                    return
                                }
                                val out = obtainBitmap(360, 270)
                                val canvas = Canvas(out)
                                val sc =
                                    360f / s.viewW
                                canvas.drawColor(Color.WHITE)
                                canvas.scale(sc, sc)
                                canvas.translate(-s.locX.toFloat(), -s.locY.toFloat())
                                canvas.drawBitmap(src, 0f, 0f, null)
                                src.recycle()
                                val file = thumbnailFile(s.key)
                                ioExecutor.execute {
                                    try {
                                        thumbsDir().mkdirs()
                                        FileOutputStream(file).use { out.compress(Bitmap.CompressFormat.WEBP, 80, it) }
                                        thumbsDir().listFiles()?.forEach {
                                            if (it.name.startsWith("${s.id}-") &&
                                                it != file
                                            ) {
                                                it.delete()
                                            }
                                        }
                                    } catch (
                                        t: Throwable,
                                    ) {
                                        android.util.Log.e("ThumbnailCapturer", "thumbnail write failed", t)
                                    }
                                    recycleBitmap(out)
                                    ioExecutor.execute { runCatching { CacheManager.evictThumbs(context) } }
                                    mainHandler.post {
                                        try {
                                            onReady(s.id)
                                        } catch (
                                            t: Throwable,
                                        ) {
                                            android.util.Log.e("ThumbnailCapturer", "onThumbnailReady failed", t)
                                        }
                                    }
                                }
                            } catch (
                                t: Throwable,
                            ) {
                                android.util.Log.e("ThumbnailCapturer", "PixelCopy callback failed", t)
                                runCatching { src.recycle() }
                            }
                        }
                    },
                    captureHandler,
                )
            } catch (
                t: Throwable,
            ) {
                android.util.Log.e("ThumbnailCapturer", "PixelCopy.request failed", t)
                src.recycle()
            }
        } catch (t: Throwable) {
            android.util.Log.e("ThumbnailCapturer", "captureInBackground failed", t)
        }
    }
}
