package com.aeron.browser.util

import android.app.Application
import android.os.Build
import com.aeron.browser.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Installs a global [Thread.getDefaultUncaughtExceptionHandler] that writes the
 * stack trace to [FILE] in the app's private files dir. On the NEXT launch the
 * UI reads that file and offers to copy/share it (see Settings / crash dialog).
 */
object CrashReporter {

    private const val FILE = "aeron_crash.log"
    private var cached: String? = null

    fun install(app: Application) {
        cached = read(app)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            write(app, thread, throwable)
            previous?.uncaughtException(thread, throwable)
        }
    }

    /**
     * Append a non-fatal error (e.g. a failed startup step in
     * AERONApplication.onCreate) to the crash log so it is visible on the next
     * launch next to real crashes. Never throws.
     */
    fun record(app: Application, where: String, throwable: Throwable) {
        runCatching {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            val body = "\n--- non-fatal [$where] $ts ---\n$sw"
            File(app.filesDir, FILE).appendText(body)
            cached = (cached ?: "") + body
        }
    }

    private fun read(app: Application): String? =
        runCatching { File(app.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()

    private fun write(app: Application, thread: Thread, throwable: Throwable) {
        runCatching {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            val body = buildString {
                append("AERON crash report\n")
                append("Time: $ts\n")
                append("Thread: ${thread.name}\n")
                append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})\n")
                append("App version: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})\n")
                append("-----\n")
                append(sw.toString())
            }
            File(app.filesDir, FILE).writeText(body)
        }
    }

    /** The most recent crash log, or null if none was captured. */
    fun getLastCrash(app: Application): String? = cached ?: read(app).also { cached = it }

    fun hasCrash(app: Application): Boolean = getLastCrash(app) != null

    fun clear(app: Application) {
        runCatching { File(app.filesDir, FILE).delete() }
        cached = null
    }
}
