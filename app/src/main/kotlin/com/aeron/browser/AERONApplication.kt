package com.aeron.browser

import android.app.Application
import android.util.Log
import android.widget.Toast
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.DownloadCoordinator
import com.aeron.browser.browser.TabWebViewManager
import com.aeron.browser.util.CrashReporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uniffi.aeron_core.Storage
import java.io.File

// Process-wide singletons: tabManager (per-tab WebViews) and storage
// (Rust-backed history/bookmarks/settings/whitelist). Startup discipline
// (v0.5.7 hotfix): CrashReporter.install runs FIRST; each step is guarded
// separately (runStep: log + record, never propagate), except the DB open,
// which retries in a fallback dir (StorageManager.getOrFallback). No
// disk/network IO on the main thread. The DB lives in
// StorageManager.databaseDir — never `getDatabasePath("")`.
class AERONApplication : Application() {
    private val tag = "AERONApplication"
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var tabManager: TabWebViewManager
        private set

    lateinit var storage: Storage
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy
                    .Builder()
                    .detectAll()
                    .penaltyLog()
                    .build(),
            )
            android.os.StrictMode.setVmPolicy(
                android.os.StrictMode.VmPolicy
                    .Builder()
                    .detectAll()
                    .penaltyLog()
                    .build(),
            )
        }
        // FIRST, before anything that can fail: arm crash reporting so any
        // startup failure below is captured for the next launch.
        CrashReporter.install(this)

        runStep("TabWebViewManager") { tabManager = TabWebViewManager(this) }
        storage = openStorage()

        // --- one-time v0.5.3 → v0.5.5 data migrations (no data loss) ---
        // Settings: read the old Jetpack DataStore preferences blob and copy the
        // exact v0.5.3 keys into the Rust `settings` table + whitelist. Async on
        // IO: the file is read by Rust, so this never blocks the main thread.
        migrateSettingsAsync()
        // NOTE v0.5.8: the one-time v0.5.3 DataStore session migration was
        // removed (ran in 0.5.7); the session file it produced is the source
        // of truth now. Settings migration above stays (Rust reads the pb).

        // Filter-list load/download happens entirely on Dispatchers.IO inside
        // AdblockManager; this call returns immediately (v0.5.7).
        runStep("AdblockManager.initFilterList") {
            AdblockManager.bind(this, storage)
            AdblockManager.initFilterList(this)
        }
        runStep("CacheManager.bind") {
            com.aeron.browser.browser.CacheManager
                .bind(storage)
        }
        // Daily background filter-list refresh (needs network; see worker).
        runCatching {
            val req =
                androidx.work
                    .PeriodicWorkRequestBuilder<com.aeron.browser.browser.FilterUpdateWorker>(
                        1,
                        java.util.concurrent.TimeUnit.DAYS,
                    ).setConstraints(
                        androidx.work.Constraints
                            .Builder()
                            .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                            .build(),
                    ).build()
            androidx.work.WorkManager
                .getInstance(
                    this,
                ).enqueueUniquePeriodicWork("filterlists", androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }

    // Open the Rust database with fallback dir + user notice; rethrows only
    // when even the fallback fails (CrashReporter is already armed by then).
    private fun openStorage(): Storage {
        val opened =
            try {
                StorageManager.getOrFallback(
                    StorageManager.databaseDir(this).absolutePath,
                    fallbackDbDir(),
                )
            } catch (t: Throwable) {
                Log.e(tag, "storage open failed (primary + fallback)", t)
                CrashReporter.record(this, "Storage.open", t)
                throw t
            }
        if (StorageManager.usingFallback) {
            val msg = getString(R.string.db_fallback_notice)
            Log.w(tag, msg)
            CrashReporter.record(
                this,
                "Storage.fallback",
                IllegalStateException("primary DB open failed; using fallback dir"),
            )
            runCatching { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
        return opened
    }

    private fun fallbackDbDir(): String = File(filesDir, "db_fallback").apply { mkdirs() }.absolutePath

    private fun migrateSettingsAsync() {
        val oldSettingsPb =
            File(filesDir, "datastore/aeron_settings.preferences_pb").absolutePath
        appScope.launch {
            runCatching { storage.migrateSettingsFromV053(oldSettingsPb) }
                .onFailure { recordFailure("migrateSettingsFromV053", it) }
        }
    }

    /** Run one startup step; a failure is logged + recorded, never propagated. */
    private fun runStep(
        name: String,
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (t: Throwable) {
            recordFailure(name, t)
        }
    }

    private fun recordFailure(
        step: String,
        t: Throwable,
    ) {
        Log.e(tag, "startup step failed: $step", t)
        CrashReporter.record(this, step, t)
    }

    /** Called by a WebView's DownloadListener. */
    fun onDownloadRequested(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        DownloadCoordinator.onDownloadRequested(this, url, userAgent, contentDisposition, mimeType)
    }
}
