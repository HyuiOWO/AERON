package com.aeron.browser.data.session

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File

// xóa ở v0.6.0 — one-time v0.5.3 → v0.5.4/0.5.5 session migration.
// The ONLY place that still reads the old Jetpack DataStore file. It copies the
// previously-saved session JSON (key "session_v1") into the new session file
// (aeron_session.json) so the Rust-backed BrowserSession.restore() can pick it
// up unchanged. Max ~40 lines by design.
object SessionMigration {

    private val sessionKey = stringPreferencesKey("session_v1")

    private val Context.oldSessionStore: DataStore<Preferences> by preferencesDataStore(
        name = "aeron_session",
    )

    /** Copy the old session blob into the new file if not already present. */
    fun run(context: Context) = runBlocking {
        val newFile = File(context.filesDir, "aeron_session.json")
        if (newFile.exists()) return@runBlocking
        val json = context.oldSessionStore.data.first()[sessionKey] ?: return@runBlocking
        SessionDataStore(context).save(json)
    }
}
