package com.aeron.browser

import android.app.Application
import android.util.Log
import android.widget.Toast
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.DownloadCoordinator
import com.aeron.browser.browser.TabWebViewManager
import com.aeron.browser.data.session.SessionDataStore
import com.aeron.browser.data.session.SessionMigration
import com.aeron.browser.util.CrashReporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uniffi.aeron_core.Storage
import java.io.File

/**
 * Process-wide singletons: [tabManager] (per-tab WebViews), [storage]
 * (Rust-backed history/bookmarks/settings/whitelist) and [session] (tab-set
 * persistence restored via `BrowserSession.restore()`).
 *
 * Startup discipline (v0.5.7 hotfix — v0.5.6 crashed on cold start):
 * [CrashReporter.install] runs FIRST; every step is then guarded separately
 * ([runStep]: log + record, never propagate), except the DB open, which
 * retries in a fallback dir ([StorageManager.getOrFallback]). No disk/network
 * IO on the main thread: migrations run on [appScope] (IO), the adblock list
 * load is async in AdblockManager. The DB lives in
 * [StorageManager.databaseDir] — never `getDatabasePath("")` (empty name
 * crashes the framework) — i.e. Room's old dir, so migration is seamless.
 */
class AERONApplication : Application() {

    private val tag = "AERONApplication"
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var tabManager: TabWebViewManager
        private set

    lateinit var storage: Storage
        private set

    lateinit var session: SessionDataStore
        private set

    override fun onCreate() {
        super.onCreate()
        // FIRST, before anything that can fail: arm crash reporting so any
        // startup failure below is captured for the next launch.
        CrashReporter.install(this)

        runStep("TabWebViewManager") { tabManager = TabWebViewManager(this) }
        storage = openStorage()
        runStep("SessionDataStore") { session = SessionDataStore(this) }

        // --- one-time v0.5.3 → v0.5.5 data migrations (no data loss) ---
        // Settings: read the old Jetpack DataStore preferences blob and copy the
        // exact v0.5.3 keys into the Rust `settings` table + whitelist. Async on
        // IO: the file is read by Rust, so this never blocks the main thread.
        migrateSettingsAsync()
        // Session: kick the DataStore→file copy off on IO now. BrowserViewModel
        // awaits the same (idempotent) run before restoring tabs, so ordering
        // is guaranteed without runBlocking on the main thread (v0.5.7).
        appScope.launch {
            runCatching { SessionMigration.run(this@AERONApplication) }
                .onFailure { recordFailure("SessionMigration", it) }
        }

        // Filter-list load/download happens entirely on Dispatchers.IO inside
        // AdblockManager; this call returns immediately (v0.5.7).
        runStep("AdblockManager.initFilterList") { AdblockManager.initFilterList(this) }
    }

    /**
     * Open the Rust database, falling back to a secondary directory (with a
     * user-visible notice + CrashReporter record) when the primary one cannot
     * be opened for any reason. Only rethrows when the fallback also fails —
     * by then CrashReporter is armed and the failure is on record.
     */
    private fun openStorage(): Storage {
        val opened = try {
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
            val msg = "Không mở được cơ sở dữ liệu chính — đang dùng bản dự phòng tạm thời"
            Log.w(tag, msg)
            CrashReporter.record(
                this, "Storage.fallback",
                IllegalStateException("primary DB open failed; using fallback dir"),
            )
            runCatching { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
        return opened
    }

    private fun fallbackDbDir(): String =
        File(filesDir, "db_fallback").apply { mkdirs() }.absolutePath

    private fun migrateSettingsAsync() {
        val oldSettingsPb =
            File(filesDir, "datastore/aeron_settings.preferences_pb").absolutePath
        appScope.launch {
            runCatching { storage.migrateSettingsFromV053(oldSettingsPb) }
                .onFailure { recordFailure("migrateSettingsFromV053", it) }
        }
    }

    /** Run one startup step; a failure is logged + recorded, never propagated. */
    private fun runStep(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            recordFailure(name, t)
        }
    }

    private fun recordFailure(step: String, t: Throwable) {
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
