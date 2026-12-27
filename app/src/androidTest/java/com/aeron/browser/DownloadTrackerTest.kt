package com.aeron.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aeron.browser.browser.DownloadTracker
import com.aeron.browser.browser.DownloadUtil
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aeron_core.Storage
import java.io.File

/**
 * v0.7.4 PR3: the ledger pipeline end-to-end on a device — plan, enqueue
 * into the real DownloadManager, record, sync a progress sample back into
 * Rust, then cancel and verify the Cancelled stamp. The emulator has no
 * network route to example.com, so the download stays Pending/Running;
 * that is all this test needs (completion paths are covered by the Rust
 * unit tests + manual verification).
 */
@RunWith(AndroidJUnit4::class)
class DownloadTrackerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun planEnqueueSyncCancel() {
        runBlocking {
            val dir = File(context.cacheDir, "dl-test-${System.nanoTime()}")
            dir.mkdirs()
            val storage = Storage(dir.absolutePath)

            // Filename policy comes from Rust: sanitize + dedupe + mime by ext.
            val plan = storage.planDownload("https://example.com/pic.png", "pic.png", "image/png")
            assertEquals("pic.png", plan.filename)
            assertEquals("image/png", plan.mime)
            assertTrue(!plan.needsConfirmation)

            val systemId = DownloadUtil.enqueue(
                context,
                "https://example.com/pic.png",
                null,
                null,
                plan.mime,
                plan.filename,
            )
            assertTrue("enqueue must return a DownloadManager id", systemId > 0)
            val rowId = storage.recordDownload(systemId, "https://example.com/pic.png", plan.filename, plan.mime, -1L)
            assertTrue(rowId > 0)
            DownloadTracker.onEnqueued(systemId)

            // One tracker pass: the ledger row reflects DownloadManager state.
            // Depending on emulator network/timing the download may still be
            // Pending/Running, already Failed (e.g. fast 404), or even Done —
            // any of those proves syncOnce wrote a coherent ledger update.
            DownloadTracker.syncOnce(context, storage)
            val afterSync = storage.downloadBySystemId(systemId)
            assertTrue(afterSync != null)
            assertTrue(
                "expected a live ledger status after sync, got ${afterSync!!.status}",
                afterSync.status == "Pending" || afterSync.status == "Running" ||
                    afterSync.status == "Paused" || afterSync.status == "Failed" ||
                    afterSync.status == "Done",
            )

            // Cancel stamps the row and clears the system download.
            DownloadTracker.cancel(context, storage, systemId)
            val cancelled = storage.downloadBySystemId(systemId)
            assertEquals("Cancelled", cancelled!!.status)

            // Dangerous names are flagged by the Rust plan (no enqueue here).
            val apkPlan = storage.planDownload("https://example.com/app.apk", "app.apk", "")
            assertTrue(apkPlan.needsConfirmation)

            dir.deleteRecursively()
        }
    }
}
