package com.aeron.browser

import uniffi.aeron_core.Storage
import uniffi.aeron_core.StorageException

/**
 * Android-side façade over the Rust [Storage] object. Acts as a singleton
 * object factory, mirroring the pattern the old `storage` global used.
 *
 * The Rust [Storage] is built once from the app's databases directory — the
 * same `aeron.db` path Room used, so an existing database migrates in place with
 * no data loss (a corrupt DB is recovered from `aeron.db.bak` inside [Storage]).
 *
 * If the Rust core cannot open the database (and even its in-memory fallback
 * fails) it raises [StorageError]; we convert that into a clear, descriptive
 * exception instead of letting it surface as an opaque FFI/panic.
 */
object StorageManager {

    @Volatile private var _storage: Storage? = null

    /** Lazily build (once) the [Storage] backed by `db_dir/aeron.db`. */
    fun get(dbDir: String): Storage {
        return _storage ?: synchronized(this) {
            _storage ?: run {
                try {
                    Storage(dbDir).also { _storage = it }
                } catch (e: StorageException) {
                    throw IllegalStateException(
                        "AERON: could not open the database at '$dbDir' " +
                            "(the Rust storage layer reported StorageError: $e). " +
                            "History, bookmarks and settings are unavailable.",
                        e,
                    )
                }
            }
        }
    }

    /** The already-initialized instance, or null before [get] is first called. */
    fun current(): Storage? = _storage
}
