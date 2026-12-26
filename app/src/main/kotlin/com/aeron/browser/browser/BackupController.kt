package com.aeron.browser.browser

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.aeron_core.ApplyReport
import uniffi.aeron_core.BackupException
import uniffi.aeron_core.BackupMode
import uniffi.aeron_core.BackupPreview
import uniffi.aeron_core.BookmarkImportReport
import uniffi.aeron_core.Storage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Kinds of backup failure the UI can explain. Rust renders no localized
 * text: every Rust [BackupException] variant maps to one of these kinds
 * (by class-name marker, since UniFFI's generated subclass names vary with
 * nesting) and Kotlin picks the EN/VI string.
 */
enum class BackupErrorKind(private val marker: String) {
    NOT_AN_AERON_BACKUP("NotAnAeronBackup"),
    CORRUPT("Corrupt"),
    NEWER_VERSION("NewerVersion"),
    EMPTY("Empty"),
    TOO_LARGE("TooLarge"),
    INTERNAL("Internal"),
    READ_FAILED(""),
    WRITE_FAILED(""),
    ;

    companion object {
        fun fromException(e: BackupException): BackupErrorKind {
            val name = e.javaClass.simpleName
            return entries.firstOrNull {
                it.marker.isNotEmpty() && name.contains(it.marker, ignoreCase = true)
            } ?: INTERNAL
        }
    }
}

/** A backup failure already translated to a UI-presentable [kind]. */
class BackupFailure(val kind: BackupErrorKind, cause: Throwable? = null) : Exception(kind.name, cause)

/** Counts written by a backup export (for the confirmation message). */
data class BackupExportSummary(val bookmarks: Long, val history: Long)

/**
 * Backup/restore + bookmark HTML import/export (v0.7.4 PR2).
 *
 * This class owns ALL file IO (SAF [ContentResolver] streams) and the calls
 * into the Rust two-step restore ([Storage.previewBackup] /
 * [Storage.applyBackup]); the composables only launch the SAF pickers and
 * render results. Everything runs on [ioDispatcher] — never the main
 * thread — and reads are size-capped before a single byte reaches Rust.
 * Keeping it separate from Compose lets the instrumented test drive the
 * full backup, wipe and restore cycle with plain cache files.
 */
class BackupController(
    private val storage: Storage,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    companion object {
        /** Mirrors the Rust-side ceiling (50 MB); files larger than this
         * are refused while reading, before any parse is attempted. */
        const val MAX_BACKUP_BYTES = 50 * 1024 * 1024

        /** Chrome bookmark exports stay far below this; a sane guard
         * against feeding an arbitrary huge file to the HTML parser. */
        const val MAX_BOOKMARKS_HTML_BYTES = 20 * 1024 * 1024

        /** Suggested SAF file name, e.g. `aeron-backup-2026-12-26.json`. */
        fun suggestedBackupFileName(): String {
            val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            return "aeron-backup-$stamp.json"
        }
    }

    /** Serialize the whole profile (Rust) and write it to [uri]. */
    suspend fun exportBackupTo(resolver: ContentResolver, uri: Uri): BackupExportSummary =
        withContext(ioDispatcher) {
            val json = storage.exportJson()
            writeText(resolver, uri, json)
            BackupExportSummary(
                bookmarks = storage.bookmarkCount(),
                history = storage.historyCount(),
            )
        }

    /** Read a restore file with a hard size cap; strips a UTF-8 BOM. */
    suspend fun readBackupJson(resolver: ContentResolver, uri: Uri): String =
        withContext(ioDispatcher) {
            readTextCapped(resolver, uri, MAX_BACKUP_BYTES)
        }

    /** Step 1 of restore: validation only, writes nothing. */
    suspend fun previewBackup(json: String): BackupPreview =
        withContext(ioDispatcher) {
            try {
                storage.previewBackup(json)
            } catch (e: BackupException) {
                throw BackupFailure(BackupErrorKind.fromException(e), e)
            }
        }

    /** Step 2 of restore: the only write path. */
    suspend fun applyBackup(json: String, mode: BackupMode): ApplyReport =
        withContext(ioDispatcher) {
            try {
                storage.applyBackup(json, mode)
            } catch (e: BackupException) {
                throw BackupFailure(BackupErrorKind.fromException(e), e)
            }
        }

    /** Import a Chrome/Netscape bookmark HTML file from [uri]. */
    suspend fun importBookmarksHtml(resolver: ContentResolver, uri: Uri): BookmarkImportReport =
        withContext(ioDispatcher) {
            val html = readTextCapped(resolver, uri, MAX_BOOKMARKS_HTML_BYTES)
            storage.importBookmarksHtml(html)
        }

    /** Write all bookmarks as Netscape HTML to [uri]; returns the count. */
    suspend fun exportBookmarksHtmlTo(resolver: ContentResolver, uri: Uri): Long =
        withContext(ioDispatcher) {
            val html = storage.exportBookmarksHtml()
            writeText(resolver, uri, html)
            storage.bookmarkCount()
        }

    private fun writeText(resolver: ContentResolver, uri: Uri, text: String) {
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("no output stream for $uri")
            out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            throw BackupFailure(BackupErrorKind.WRITE_FAILED, e)
        }
    }

    private fun readTextCapped(resolver: ContentResolver, uri: Uri, maxBytes: Int): String {
        val bytes =
            try {
                val input = resolver.openInputStream(uri) ?: throw IOException("no input stream for $uri")
                input.use { stream ->
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val read = stream.read(chunk)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) throw BackupFailure(BackupErrorKind.TOO_LARGE)
                        buffer.write(chunk, 0, read)
                    }
                    buffer.toByteArray()
                }
            } catch (e: BackupFailure) {
                throw e
            } catch (e: IOException) {
                throw BackupFailure(BackupErrorKind.READ_FAILED, e)
            }
        val text = String(bytes, Charsets.UTF_8)
        return if (text.startsWith("\uFEFF")) text.substring(1) else text
    }
}
