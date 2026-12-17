package com.aeron.browser.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Persistent app settings backed by DataStore (Preferences).
 *
 * Centralised so every screen reads/writes the same source of truth. The ad
 * blocker, theme and search engine all observe these flows.
 */
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "aeron_settings")

object PrefKeys {
    val ADBLOCK_ENABLED = booleanPreferencesKey("adblock_enabled")
    val THEME_MODE = stringPreferencesKey("theme_mode") // SYSTEM | LIGHT | DARK | AMOLED
    val SEARCH_ENGINE = stringPreferencesKey("search_engine") // id from SearchEngines
    val JAVASCRIPT_ENABLED = booleanPreferencesKey("javascript_enabled")
    val WHITELIST = stringSetPreferencesKey("whitelist")
    val FILTER_LIST_URL = stringPreferencesKey("filter_list_url")
}

class SettingsDataStore(private val context: Context) {

    val adblockEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[PrefKeys.ADBLOCK_ENABLED] ?: true }

    val themeMode: Flow<String> =
        context.dataStore.data.map { it[PrefKeys.THEME_MODE] ?: "SYSTEM" }

    val searchEngineId: Flow<String> =
        context.dataStore.data.map { it[PrefKeys.SEARCH_ENGINE] ?: "google" }

    val javascriptEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[PrefKeys.JAVASCRIPT_ENABLED] ?: true }

    val whitelist: Flow<Set<String>> =
        context.dataStore.data.map { it[PrefKeys.WHITELIST] ?: emptySet() }

    val filterListUrl: Flow<String> =
        context.dataStore.data.map { it[PrefKeys.FILTER_LIST_URL] ?: "" }

    suspend fun setAdblockEnabled(value: Boolean) =
        context.dataStore.edit { it[PrefKeys.ADBLOCK_ENABLED] = value }

    suspend fun setThemeMode(value: String) =
        context.dataStore.edit { it[PrefKeys.THEME_MODE] = value }

    suspend fun setSearchEngine(id: String) =
        context.dataStore.edit { it[PrefKeys.SEARCH_ENGINE] = id }

    suspend fun setJavascriptEnabled(value: Boolean) =
        context.dataStore.edit { it[PrefKeys.JAVASCRIPT_ENABLED] = value }

    suspend fun addWhitelist(domain: String) {
        context.dataStore.edit { prefs ->
            val set = prefs[PrefKeys.WHITELIST] ?: emptySet()
            prefs[PrefKeys.WHITELIST] = set + domain
        }
    }

    suspend fun removeWhitelist(domain: String) {
        context.dataStore.edit { prefs ->
            val set = prefs[PrefKeys.WHITELIST] ?: emptySet()
            prefs[PrefKeys.WHITELIST] = set - domain
        }
    }

    suspend fun setFilterListUrl(url: String) =
        context.dataStore.edit { it[PrefKeys.FILTER_LIST_URL] = url }

    /** Blocking read used during synchronous WebView interception checks. */
    suspend fun adblockEnabledNow(): Boolean = adblockEnabled.first()
}
