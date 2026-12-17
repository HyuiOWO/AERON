package com.aeron.browser.data.session

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aeron.browser.model.Tab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore(name = "aeron_session")

/** Tabs worth persisting: never include incognito tabs. */
fun persistableTabs(tabs: List<Tab>): List<Tab> = tabs.filter { !it.isIncognito }

/**
 * Pure (Android-free) (de)serialization of a tab session. Kept separate from the
 * DataStore-backed [SessionDataStore] so it can be unit-tested on the JVM.
 */
object SessionSerializer {
    fun encode(tabs: List<Tab>, selectedId: String?): String {
        val arr = JSONArray()
        tabs.forEach { t ->
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("url", t.url)
                put("title", t.title)
            })
        }
        return JSONObject().apply {
            put("selectedTabId", selectedId ?: tabs.firstOrNull()?.id ?: "")
            put("tabs", arr)
        }.toString()
    }

    fun decode(raw: String): SavedSession? {
        return try {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("tabs") ?: return null
            val tabs = mutableListOf<Tab>()
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                tabs.add(
                    Tab(
                        id = t.optString("id"),
                        url = t.optString("url"),
                        title = t.optString("title"),
                        isIncognito = false
                    )
                )
            }
            if (tabs.isEmpty()) return null
            SavedSession(tabs, obj.optString("selectedTabId").takeIf { it.isNotEmpty() })
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Persists the open (non-incognito) tab set so the browser can restore the exact
 * pages the user had open across a process death (e.g. swipe-to-kill).
 *
 * Persisted on every change; incognito tabs are never written.
 */
class SessionDataStore(private val context: Context) {

    private val sessionKey = stringPreferencesKey("session_v1")

    /**
     * @param tabs        Full tab list (incognito entries are dropped before saving).
     * @param selectedId  Id of the currently selected tab.
     */
    suspend fun save(tabs: List<Tab>, selectedId: String?) {
        val persistable = persistableTabs(tabs)
        if (persistable.isEmpty()) {
            // Nothing worth restoring — clear any stale blob.
            context.dataStore.edit { it.remove(sessionKey) }
            return
        }
        val payload = SessionSerializer.encode(persistable, selectedId)
        context.dataStore.edit { it[sessionKey] = payload }
    }

    /** Returns null when there is no saved session (first launch / after clear). */
    suspend fun load(): SavedSession? {
        val raw = context.dataStore.data.map { it[sessionKey] }.first() ?: return null
        return SessionSerializer.decode(raw)
    }

    /** Removes any persisted session (e.g. when every tab is closed). */
    suspend fun clear() {
        context.dataStore.edit { it.remove(sessionKey) }
    }
}

data class SavedSession(
    val tabs: List<Tab>,
    val selectedTabId: String?
)
