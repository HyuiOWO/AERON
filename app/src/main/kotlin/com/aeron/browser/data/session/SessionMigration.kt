package com.aeron.browser.data.session

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

// xóa ở v0.6.0 — one-time v0.5.3 → v0.5.4/0.5.5 session migration.
// The ONLY place that still reads the old Jetpack DataStore file. It copies the
// previously-saved session JSON (key "session_v1") into the new session file
// (aeron_session.json) so the Rust-backed BrowserSession.restore() can pick it
// up unchanged. Max ~40 lines by design.
//
// v0.5.7: this used to be `runBlocking` on the main thread (Application.onCreate).
// It is now a plain suspend fun doing its IO on Dispatchers.IO with a 5s cap on
// the DataStore read, and it never throws — callers await it before restore
// (BrowserViewModel) or fire-and-forget it (AERONApplication); both are safe
// because the run is idempotent (no-op once the new file exists).
object SessionMigration {

    private const val TAG = "SessionMigration"

    private val sessionKey = stringPreferencesKey("session_v1")

    private val Context.oldSessionStore: DataStore<Preferences> by preferencesDataStore(
        name = "aeron_session",
    )

    /** Copy the old session blob into the new file if not already present. */
    suspend fun run(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val newFile = File(context.filesDir, "aeron_session.json")
            if (newFile.exists()) return@runCatching
            val prefs = withTimeoutOrNull(5_000) { context.oldSessionStore.data.first() }
                ?: return@runCatching
            val json = prefs[sessionKey] ?: return@runCatching
            SessionDataStore(context).save(json)
        }.onFailure { Log.e(TAG, "session migration failed", it) }
    }
}
