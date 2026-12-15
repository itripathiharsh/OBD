package com.autopilot.obd.core.logging

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.autopilot.obd.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash reports that stay on the phone until the user chooses to share one.
 *
 * Nothing is sent anywhere: a crash is written to a file at the moment it happens, and on the next start the
 * app offers to share it (email, WhatsApp…) or dismiss it. On Android 11 and later the system also records
 * why the app last stopped; a freeze (ANR) or a native crash, which the Java handler cannot catch, is turned into
 * a report from there.
 *
 * Raw adapter traffic is left out of the attached log lines: it can contain the car's VIN.
 */
object CrashReports {
    private const val DIR = "reports/crashes"
    private const val PREFS = "crash_reports"
    private const val KEY_EXIT_SEEN = "exit_seen_ms"
    private const val KEEP = 5

    fun dir(context: Context) = File(context.filesDir, DIR)

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(app, "Crash", "Thread: ${thread.name}\n\n" + stack(error)) }
            previous?.uncaughtException(thread, error)
        }
        runCatching { recordExitReasons(app) }
    }

    private const val KEY_HANDLED = "handled"

    /** Newest report the user has not shared or dismissed yet. */
    fun pending(context: Context): File? {
        val handled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_HANDLED, emptySet()).orEmpty()
        return dir(context).listFiles { f -> f.name.endsWith(".txt") && f.name !in handled }?.maxByOrNull { it.lastModified() }
    }

    /**
     * Not offered again. The file itself stays (the app it was shared to reads it after the share sheet closes)
     * until newer reports push it out.
     */
    fun markHandled(context: Context, file: File) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = dir(context).list()?.toSet().orEmpty()
        val next = (prefs.getStringSet(KEY_HANDLED, emptySet()).orEmpty() + file.name).filter { it in existing }.toSet()
        prefs.edit().putStringSet(KEY_HANDLED, next).apply()
    }

    internal fun write(context: Context, kind: String, body: String, atMs: Long = System.currentTimeMillis()): File {
        val d = dir(context).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(atMs))
        val file = File(d, "autopilot-${kind.lowercase()}-$stamp.txt")
        val log = runCatching {
            DiagnosticLog.snapshot().filter { it.tag != "RAW" }.takeLast(80).joinToString("\n") { e ->
                "${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(e.timestamp))} ${e.level.name.first()} ${e.tag}: ${e.message}"
            }
        }.getOrDefault("")
        file.writeText(
            buildString {
                appendLine("AutoPilot Intelligence $kind report")
                appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(atMs))}")
                appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE}")
                appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine()
                appendLine(body.take(60_000))
                if (log.isNotBlank()) {
                    appendLine()
                    appendLine("Last log lines (adapter traffic left out):")
                    appendLine(log)
                }
            },
        )
        // Keep only the newest few.
        d.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() }
        return file
    }

    private fun stack(t: Throwable): String = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    /** Freezes and native crashes from the system's record of why the app stopped (Android 11+). */
    private fun recordExitReasons(context: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getLong(KEY_EXIT_SEEN, 0L)
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
        var newest = seen
        for (e in exits) {
            if (e.timestamp <= seen) continue
            newest = maxOf(newest, e.timestamp)
            // First run after install: remember where we are, do not report older history.
            if (seen == 0L) continue
            val kind = when (e.reason) {
                ApplicationExitInfo.REASON_ANR -> "Freeze"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native-crash"
                else -> continue // Java crashes are written by the handler; other exits are normal.
            }
            val trace = runCatching { e.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
            write(context, kind, "Reason: ${e.description ?: kind}\nImportance: ${e.importance}\n\n${trace?.take(40_000) ?: "No trace recorded."}", e.timestamp)
        }
        if (newest != seen || seen == 0L) prefs.edit().putLong(KEY_EXIT_SEEN, maxOf(newest, 1L)).apply()
    }
}
