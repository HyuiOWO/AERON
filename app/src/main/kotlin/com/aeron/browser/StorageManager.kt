package com.aeron.browser

import uniffi.aeron_core.Storage

/**
 * Android-side façade over the Rust [Storage] object. Acts as a singleton
 * object factory, mirroring the pattern the old `storage` global used.
 *
 * The Rust [Storage] is built once from the app's databases directory — the
 * same `aeron.db` path Room used, so an existing database migrates in place with
 * no data loss (a corrupt DB is recovered from `aeron.db.bak` inside [Storage]).
 */
object StorageManager {

    @Volatile private var _storage: Storage? = null

    /** Lazily build (once) the [Storage] backed by `db_dir/aeron.db`. */
    fun get(dbDir: String): Storage {
        return _storage ?: synchronized(this) {
            _storage ?: Storage(dbDir).also { _storage = it }
        }
    }

    /** The already-initialized instance, or null before [get] is first called. */
    fun current(): Storage? = _storage
}
