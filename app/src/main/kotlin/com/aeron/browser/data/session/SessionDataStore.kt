package com.aeron.browser.data.session

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "aeron_session")

/**
 * Persists the open (non-incognito) tab set as a JSON blob produced by the Rust
 * core (`BrowserSession.save()`), so the browser can restore the exact pages the
 * user had open across a process death.
 *
 * The (de)serialization itself lives in Rust (`core/src/session.rs`, serde_json,
 * Gson-compatible format); this class is only the Android DataStore IO boundary.
 * Incognito tabs are never written because the Rust core already drops them from
 * the payload.
 */
class SessionDataStore(private val context: Context) {

    private val sessionKey = stringPreferencesKey("session_v1")

    /** Persist the raw JSON produced by `BrowserSession.save()`. */
    suspend fun save(json: String) {
        context.dataStore.edit { it[sessionKey] = json }
    }

    /** Returns the raw JSON blob, or null when nothing has been saved yet. */
    suspend fun load(): String? =
        context.dataStore.data.map { it[sessionKey] }.first()

    /** Removes any persisted session (e.g. when every tab is closed). */
    suspend fun clear() {
        context.dataStore.edit { it.remove(sessionKey) }
    }
}
