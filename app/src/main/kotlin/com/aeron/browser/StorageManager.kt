package com.aeron.browser

import android.content.Context
import android.util.Log
import uniffi.aeron_core.Storage
import uniffi.aeron_core.StorageException
import java.io.File

/**
 * Android-side facade over the Rust [Storage] object. Acts as a singleton
 * object factory, mirroring the pattern the old `storage` global used.
 *
 * The Rust [Storage] is built once from the app's databases directory — the
 * same `aeron.db` path Room used, so an existing database migrates in place with
 * no data loss (a corrupt DB is recovered from `aeron.db.bak` inside [Storage]).
 *
 * If the Rust core cannot open the database (and even its in-memory fallback
 * fails) it raises [StorageError]; we convert that into a clear, descriptive
 * exception instead of letting it surface as an opaque FFI/panic. Callers that
 * must survive a broken primary DB (cold start) use [getOrFallback], which
 * retries in a fallback directory so the app can still open.
 */
object StorageManager {
    private const val TAG = "StorageManager"

    @Volatile private var instance: Storage? = null

    /**
     * True when the primary database could not be opened and the instance in
     * use came from [getOrFallback]'s fallback directory. The Application reads
     * this once after opening to warn the user.
     */
    @Volatile var usingFallback: Boolean = false
        private set

    /**
     * Directory holding `aeron.db` — the same directory Room used.
     *
     * The name passed to [Context.getDatabasePath] MUST be non-empty:
     * `getDatabasePath("")` throws StringIndexOutOfBoundsException inside the
     * framework (`charAt(0)` on an empty string) — that was the v0.5.6
     * cold-start crash. The name only derives the parent directory; the Rust
     * side appends `aeron.db` itself and creates the dir if missing, and we
     * create it here too so the path is guaranteed usable.
     */
    fun databaseDir(context: Context): File {
        val dir =
            context.getDatabasePath("aeron.db").parentFile
                ?: File(context.filesDir, "databases")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** Lazily build (once) the [Storage] backed by `dbDir/aeron.db`. */
    fun get(dbDir: String): Storage =
        instance ?: synchronized(this) {
            instance ?: try {
                Storage(dbDir).also { instance = it }
            } catch (e: StorageException) {
                throw IllegalStateException(
                    "AERON: could not open the database at '$dbDir' " +
                        "(the Rust storage layer reported StorageError: $e). " +
                        "History, bookmarks and settings are unavailable.",
                    e,
                )
            }
        }

    /**
     * Open the primary database at [dbDir]; if that fails for ANY reason
     * ([StorageException], native load failure, IO error, ...) retry with
     * [fallbackDir] so the app can still start with a working (secondary)
     * database instead of crashing. Sets [usingFallback] when the fallback
     * path is taken. Throws only when the fallback also fails.
     */
    fun getOrFallback(
        dbDir: String,
        fallbackDir: String,
    ): Storage {
        instance?.let { return it }
        try {
            return get(dbDir)
        } catch (t: Throwable) {
            Log.e(TAG, "primary database open failed; trying fallback dir", t)
        }
        return synchronized(this) {
            instance ?: Storage(fallbackDir).also {
                instance = it
                usingFallback = true
            }
        }
    }

    /** The already-initialized instance, or null before [get] is first called. */
    fun current(): Storage? = instance
}
