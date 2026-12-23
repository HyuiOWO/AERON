package com.aeron.browser.browser

import android.content.Context
import android.util.Log
import uniffi.aeron_core.Storage
import uniffi.aeron_core.filterLists
import uniffi.aeron_core.presetListIds
import java.io.File

data class FilterListUi(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val rules: Long,
    val updatedMs: Long,
    val error: String,
    val busy: Boolean = false,
)

// Filter-list registry access (split from AdblockManager in v0.6.3 PR4):
// the Rust core owns the registry data and presets; this object only reads
// per-list settings/flags and resolves on-disk list file paths. The
// displayed list names come from list_name_<id> string resources in the UI
// layer (Rust supplies ids; its names are an ASCII fallback only).
object FilterListRegistry {
    private const val TAG = "FilterListRegistry"
    private val TRACKER_LISTS = setOf("easyprivacy", "ublock-privacy")

    internal var storage: Storage? = null

    fun file(
        app: Context,
        id: String,
    ) = File(File(app.filesDir, "filterlists").apply { mkdirs() }, "$id.txt")

    fun registry() =
        try {
            filterLists(storage?.getSetting("filter_list_url") ?: "")
        } catch (e: Throwable) {
            Log.e(TAG, "registry", e)
            emptyList()
        }

    fun presetIds(preset: String): Set<String> =
        try {
            presetListIds(
                preset,
                java.util.Locale
                    .getDefault()
                    .language,
            ).toSet()
        } catch (t: Throwable) {
            emptySet()
        }

    private fun balancedIds(): Set<String> =
        try {
            presetListIds(
                "balanced",
                java.util.Locale
                    .getDefault()
                    .language,
            ).toSet()
        } catch (e: Throwable) {
            if (java.util.Locale.getDefault().language.startsWith(
                    "vi",
                )
            ) {
                setOf(
                    "easylist",
                    "easyprivacy",
                    "ublock-ads",
                    "abpvn",
                )
            } else {
                setOf("easylist", "easyprivacy", "ublock-ads")
            }
        }

    fun listEnabled(id: String): Boolean {
        var on =
            storage?.getSetting("filter_${id}_enabled")?.let { it == "1" } ?: balancedIds().contains(id)
        if (on &&
            id in TRACKER_LISTS &&
            !(storage?.getSetting("trackers_enabled")?.toBooleanStrictOrNull() ?: true)
        ) {
            on = false
        }
        return on
    }

    fun listStates(): List<FilterListUi> {
        val st = storage
        return registry().map {
            FilterListUi(
                it.id,
                it.name,
                it.url,
                listEnabled(it.id),
                st?.getSetting("filter_${it.id}_rules")?.toLongOrNull() ?: 0L,
                st?.getSetting("filter_${it.id}_updated")?.toLongOrNull() ?: 0L,
                st?.getSetting("filter_${it.id}_error") ?: "",
            )
        }
    }
}
