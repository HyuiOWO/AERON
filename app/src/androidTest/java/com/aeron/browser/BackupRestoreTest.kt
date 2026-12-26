package com.aeron.browser

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aeron.browser.browser.BackupController
import com.aeron.browser.browser.BackupErrorKind
import com.aeron.browser.browser.BackupFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.BackupMode
import uniffi.aeron_core.Storage
import java.io.File

/**
 * v0.7.4 PR2: drive [BackupController] end-to-end with real cache files
 * exposed through FileProvider — backup, wipe, restore (Replace + Merge),
 * corrupt-file rejection without data loss, and Chrome HTML import counts.
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun testDir(name: String): File {
        val dir = File(context.cacheDir, "backup-test/$name-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    private fun uriFor(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    @Test
    fun backupWipeRestoreReplaceAndMerge() {
        runBlocking {
            val dir = testDir("roundtrip")
            val storage = Storage(dir.absolutePath)
            storage.addBookmark("https://example.com/a", "Example A")
            storage.addVisit("https://example.com/a", "Example A", 1111L)
            storage.setSetting("theme_mode", "DARK")
            storage.addToWhitelist("ads.example")
            val controller = BackupController(storage)
            val backupFile = File(dir, "backup.json").apply { createNewFile() }
            val uri = uriFor(backupFile)

            val summary = controller.exportBackupTo(context.contentResolver, uri)
            assertEquals(1L, summary.bookmarks)
            assertEquals(1L, summary.history)
            assertTrue(backupFile.readText().contains("\"format\":\"aeron-backup\""))

            // Simulate total loss of the profile.
            storage.clearHistory(0)
            storage.removeBookmark("https://example.com/a")
            storage.setSetting("theme_mode", "LIGHT")
            assertEquals(0L, storage.bookmarkCount())
            assertEquals(0L, storage.historyCount())

            val json = controller.readBackupJson(context.contentResolver, uri)
            val preview = controller.previewBackup(json)
            assertEquals(1L, preview.bookmarks)
            assertEquals(1L, preview.history)
            assertTrue(!preview.newerVersion)

            val report = controller.applyBackup(json, BackupMode.REPLACE)
            assertEquals(1L, report.bookmarksImported)
            assertEquals(1L, report.historyImported)
            assertEquals(1L, storage.bookmarkCount())
            assertEquals(1L, storage.historyCount())
            assertEquals("DARK", storage.getSetting("theme_mode"))

            // Merging the same file twice must never duplicate rows.
            controller.applyBackup(json, BackupMode.MERGE)
            val again = controller.applyBackup(json, BackupMode.MERGE)
            assertEquals(0L, again.historyImported)
            assertEquals(0L, again.bookmarksImported)
            assertEquals(1L, storage.historyCount())
            assertEquals(1L, storage.bookmarkCount())
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptFileRejectedWithoutDataLoss() {
        runBlocking {
            val dir = testDir("corrupt")
            val storage = Storage(dir.absolutePath)
            storage.addBookmark("https://keep.example/", "Keep")
            val controller = BackupController(storage)
            val bad = File(dir, "bad.json").apply { writeText("{}") }
            try {
                val json = controller.readBackupJson(context.contentResolver, uriFor(bad))
                controller.previewBackup(json)
                fail("expected BackupFailure for a {} file")
            } catch (e: BackupFailure) {
                assertEquals(BackupErrorKind.NOT_AN_AERON_BACKUP, e.kind)
            }
            assertEquals(1L, storage.bookmarkCount())
            assertTrue(storage.isBookmarked("https://keep.example/"))
            dir.deleteRecursively()
        }
    }

    @Test
    fun chromeHtmlImportCounts() {
        runBlocking {
            val dir = testDir("html")
            val storage = Storage(dir.absolutePath)
            val controller = BackupController(storage)
            val htmlText =
                listOf(
                    "<!DOCTYPE NETSCAPE-Bookmark-file-1>",
                    "<DL><p>",
                    "    <DT><H3>Bookmarks Bar</H3>",
                    "    <DL><p>",
                    "        <DT><A HREF=\"https://example.com/one\" ADD_DATE=\"1700000000\">One &amp; Two</A>",
                    "        <DT><A HREF=\"https://example.com/two\" ADD_DATE=\"1700000001\">Two</A>",
                    "        <DT><A HREF=\"https://example.com/one\" ADD_DATE=\"1700000000\">Dup</A>",
                    "        <DT><A HREF=\"javascript:alert(1)\">Evil</A>",
                    "    </DL><p>",
                    "</DL><p>",
                ).joinToString("\n")
            val html = File(dir, "bookmarks.html")
            html.writeText(htmlText)
            val report = controller.importBookmarksHtml(context.contentResolver, uriFor(html))
            assertEquals(2L, report.imported)
            assertEquals(1L, report.duplicates)
            assertEquals(1L, report.skipped)
            val rows = storage.listBookmarks()
            assertEquals(2, rows.size)
            val one = rows.first { it.url == "https://example.com/one" }
            assertEquals("One & Two", one.title)
            assertEquals("Bookmarks Bar", one.folder)
            dir.deleteRecursively()
        }
    }
}
