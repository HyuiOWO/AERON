package com.aeron.browser

import android.app.Application
import com.aeron.browser.browser.AdblockManager
import com.aeron.browser.browser.DownloadCoordinator
import com.aeron.browser.browser.TabWebViewManager
import com.aeron.browser.data.session.SessionDataStore
import com.aeron.browser.data.session.SessionMigration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import uniffi.aeron_core.Storage
import java.io.File

/**
 * Holds process-wide singletons the rest of the app shares:
 *  * [tabManager] — owns the per-tab [android.webkit.WebView]s.
 *  * [storage]  — the Rust-backed [Storage] (history / bookmarks / settings /
 *    adblock whitelist), replacing Room + DataStore.
 *  * [session]  — file-based persistence of the open (non-incognito) tab set,
 *    restored via `BrowserSession.restore()` (see v0.5.5).
 *
 * The Rust [Storage] is opened from `getDatabasePath("")` so it lands next to
 * where Room kept `aeron.db`, making the migration seamless. We no longer touch
 * DataStore, gson, or Room anywhere.
 */
class AERONApplication : Application() {

    lateinit var tabManager: TabWebViewManager
        private set

    lateinit var storage: Storage
        private set

    lateinit var session: SessionDataStore
        private set

    override fun onCreate() {
        super.onCreate()
        tabManager = TabWebViewManager(this)
        // Same directory Room used for `aeron.db`; the Rust side recovers from a
        // `aeron.db.bak` if the existing file is corrupt. The constructor raises
        // `StorageError` on a fatal open failure, which StorageManager converts
        // into a clear exception (never a silent FFI/panic).
        storage = StorageManager.get(getDatabasePath("").absolutePath)
        session = SessionDataStore(this)

        // --- one-time v0.5.3 → v0.5.5 data migrations (no data loss) ---
        // Settings: read the old Jetpack DataStore preferences blob and copy the
        // exact v0.5.3 keys into the Rust `settings` table + whitelist.
        val oldSettingsPb =
            File(filesDir, "datastore/aeron_settings.preferences_pb").absolutePath
        GlobalScope.launch(Dispatchers.IO) {
            storage.migrateSettingsFromV0_5_3(oldSettingsPb)
        }
        // Session: copy the old DataStore session blob into the new session file
        // so the Rust-backed restore() picks it up. Runs synchronously because it
        // MUST complete before BrowserViewModel restores tabs on first launch.
        SessionMigration.run(this)

        // Build the ad-block engine (downloads the default list on first run).
        AdblockManager.initFilterList(this)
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
