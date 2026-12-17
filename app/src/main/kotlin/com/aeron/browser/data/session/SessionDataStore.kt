package com.aeron.browser.data.session

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aeron.browser.model.Tab
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "aeron_session")

/** Tabs worth persisting: never include incognito tabs. */
fun persistableTabs(tabs: List<Tab>): List<Tab> = tabs.filter { !it.isIncognito }

/**
 * Pure (Android-free) (de)serialization of a tab session. Kept separate from the
 * DataStore-backed [SessionDataStore] so it can be unit-tested on the JVM.
 */
object SessionSerializer {
    private val gson = Gson()

    fun encode(tabs: List<Tab>, selectedId: String?): String {
        val arr = JsonArray()
        tabs.forEach { t ->
            arr.add(JsonObject().apply {
                addProperty("id", t.id)
                addProperty("url", t.url)
                addProperty("title", t.title)
            })
        }
        val root = JsonObject().apply {
            addProperty("selectedTabId", selectedId ?: tabs.firstOrNull()?.id ?: "")
            add("tabs", arr)
        }
        return gson.toJson(root)
    }

    fun decode(raw: String): SavedSession? {
        return try {
            val root = gson.fromJson(raw, JsonObject::class.java) ?: return null
            val arr = root.getAsJsonArray("tabs") ?: return null
            val tabs = mutableListOf<Tab>()
            for (el in arr) {
                val t = el.asJsonObject
                tabs.add(
                    Tab(
                        id = t.get("id")?.takeIf { !it.isJsonNull }?.asString ?: "",
                        url = t.get("url")?.takeIf { !it.isJsonNull }?.asString ?: "",
                        title = t.get("title")?.takeIf { !it.isJsonNull }?.asString ?: "",
                        isIncognito = false
                    )
                )
            }
            if (tabs.isEmpty()) return null
            val sel = root.get("selectedTabId")?.takeIf { !it.isJsonNull }?.asString ?: ""
            SavedSession(tabs, sel.takeIf { it.isNotEmpty() })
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
