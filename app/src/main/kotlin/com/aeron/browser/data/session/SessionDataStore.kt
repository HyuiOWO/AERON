package com.aeron.browser.data.session

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Persists the open (non-incognito) tab set as a JSON blob produced by the Rust
 * core (`BrowserSession.save()`), so the browser can restore the exact pages the
 * user had open across a process death.
 *
 * Replaces the old DataStore-backed store: the (de)serialization lives in Rust
 * (`core/src/session.rs`, serde_json, Gson-compatible format); this class is
 * only the Android *file* IO boundary — no DataStore, no extra dependency.
 * Incognito tabs are never written because the Rust core already drops them
 * from the payload.
 */
class SessionDataStore(private val context: Context) {

    private val file = File(context.filesDir, "aeron_session.json")

    /** Persist the raw JSON produced by `BrowserSession.save()`. */
    suspend fun save(json: String) = withContext(Dispatchers.IO) {
        file.writeText(json)
    }

    /** Returns the raw JSON blob, or null when nothing has been saved yet. */
    suspend fun load(): String? = withContext(Dispatchers.IO) {
        if (file.exists()) file.readText() else null
    }

    /** Removes any persisted session (e.g. when every tab is closed). */
    suspend fun clear() = withContext(Dispatchers.IO) {
        file.delete()
    }
}
