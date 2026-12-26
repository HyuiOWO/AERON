package com.aeron.browser.browser

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.aeron.browser.MainActivity
import com.aeron.browser.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.aeron_core.DownloadMeter
import uniffi.aeron_core.Storage

/**
 * Bridges Android's DownloadManager into the Rust download ledger
 * (v0.7.4 PR3). A single poll loop runs for the process lifetime: it only
 * queries DownloadManager while the ledger has Pending/Running rows,
 * writes every sample back via [Storage.updateDownload], feeds the Rust
 * [DownloadMeter] sliding-window speeds (consumed by DownloadsScreen),
 * and posts exactly one completion notification per finished download
 * (deep-linking into the in-app Downloads screen).
 *
 * DownloadManager has no pause/resume API — "Paused" rows only ever come
 * from the system (e.g. waiting for connectivity); retrying a failed or
 * cancelled download means a brand-new request.
 */
object DownloadTracker {
    private const val POLL_ACTIVE_MS = 1500L
    private const val POLL_IDLE_MS = 5000L
    private const val CHANNEL_ID = "downloads"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val meters = mutableMapOf<Long, DownloadMeter>()
    private val notified = mutableSetOf<Long>()

    /** system_id -> current speed in bytes/second (Running rows only). */
    val speeds = MutableStateFlow<Map<Long, Long>>(emptyMap())

    @Volatile private var started = false

    fun start(context: Context, storage: Storage) {
        if (started) return
        started = true
        ensureChannel(context)
        scope.launch {
            while (isActive) {
                val active = runCatching { syncOnce(context.applicationContext, storage) }.getOrDefault(false)
                delay(if (active) POLL_ACTIVE_MS else POLL_IDLE_MS)
            }
        }
    }

    /** Forget per-download runtime state after (re-)enqueueing [systemId]. */
    fun onEnqueued(systemId: Long) {
        meters.remove(systemId)
        notified.remove(systemId)
    }

    /** Cancel via DownloadManager and stamp the ledger row Cancelled. */
    suspend fun cancel(context: Context, storage: Storage, systemId: Long): Unit = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        manager?.remove(systemId)
        val current = storage.downloadBySystemId(systemId)?.downloadedBytes ?: 0L
        storage.updateDownload(systemId, current, -1L, "Cancelled", 0L, "")
        meters.remove(systemId)
        speeds.value = speeds.value - systemId
    }

    /**
     * One poll pass over every active ledger row. Returns true while any
     * download is still Pending/Running. Safe to call from the screen's
     * own refresh loop too — samples are idempotent writes.
     */
    suspend fun syncOnce(context: Context, storage: Storage): Boolean = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return@withContext false
        val active = storage.listDownloads().filter { it.status == "Pending" || it.status == "Running" }
        if (active.isEmpty()) {
            if (speeds.value.isNotEmpty()) speeds.value = emptyMap()
            return@withContext false
        }
        var stillActive = false
        val newSpeeds = mutableMapOf<Long, Long>()
        for (row in active) {
            val sample = querySample(manager, row.systemId) ?: continue
            storage.updateDownload(
                row.systemId,
                sample.downloaded,
                sample.total,
                sample.status,
                sample.reason.toLong(),
                sample.localUri,
            )
            when (sample.status) {
                "Pending", "Running" -> {
                    stillActive = true
                    val meter = meters.getOrPut(row.systemId) { DownloadMeter() }
                    val speed = meter.pushSample(System.currentTimeMillis(), sample.downloaded)
                    if (speed > 0) newSpeeds[row.systemId] = speed
                }
                "Done" -> {
                    meters.remove(row.systemId)
                    if (notified.add(row.systemId)) notifyDone(context, row.filename, row.systemId)
                }
                else -> meters.remove(row.systemId)
            }
        }
        speeds.value = newSpeeds
        stillActive
    }

    private data class Sample(
        val downloaded: Long,
        val total: Long,
        val status: String,
        val reason: Int,
        val localUri: String,
    )

    private fun querySample(manager: DownloadManager, systemId: Long): Sample? {
        val cursor = manager.query(DownloadManager.Query().setFilterById(systemId)) ?: return null
        return try {
            if (!cursor.moveToFirst()) {
                null
            } else {
                val status = when (cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                    DownloadManager.STATUS_PENDING -> "Pending"
                    DownloadManager.STATUS_RUNNING -> "Running"
                    DownloadManager.STATUS_PAUSED -> "Paused"
                    DownloadManager.STATUS_FAILED -> "Failed"
                    DownloadManager.STATUS_SUCCESSFUL -> "Done"
                    else -> "Pending"
                }
                Sample(
                    downloaded =
                        cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    status = status,
                    reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                    localUri = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)) ?: "",
                )
            }
        } catch (t: Throwable) {
            null
        } finally {
            cursor.close()
        }
    }

    private fun notifyDone(context: Context, filename: String, systemId: Long) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra("open_downloads", true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        val pending =
            PendingIntent.getActivity(
                context,
                systemId.toInt(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(context.applicationInfo.icon)
                .setContentTitle(context.getString(R.string.downloads))
                .setContentText(filename)
                .setSubText(context.getString(R.string.download_complete))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
        runCatching { manager.notify(systemId.toInt(), notification) }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.downloads),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        manager.createNotificationChannel(channel)
    }
}
