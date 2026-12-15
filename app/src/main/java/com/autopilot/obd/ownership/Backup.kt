package com.autopilot.obd.ownership

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.autopilot.obd.BuildConfig
import com.autopilot.obd.MainActivity
import com.autopilot.obd.database.AutoPilotDatabase
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup and restore of everything the app keeps on the phone: trips, scans, recordings, fuel log, reminders,
 * inspections with their photos, maker codes and settings.
 *
 * A backup is one ZIP file saved wherever the user picks (Downloads, Google Drive, a USB stick). Nothing is
 * uploaded by the app. The same file restores into this app on a new phone, and into the release build of the
 * app, which installs as a separate app.
 *
 * Restoring replaces all data. The files are checked first (the database must open and pass SQLite's own
 * check, and must not come from a newer app version), staged, and swapped in when the app restarts, so the
 * open database is never overwritten while in use.
 */
object Backup {
    const val FORMAT = 1
    private const val MANIFEST = "manifest.json"
    private const val DB = "database/autopilot.db"
    private const val SETTINGS = "settings/autopilot.preferences_pb"
    private const val MAKER = "files/maker_codes.json"
    private const val INSPECTIONS = "files/inspections/"

    data class Info(val createdAtMs: Long, val appVersion: String, val dbVersion: Int, val sizeBytes: Long)

    private fun dbFile(context: Context) = context.getDatabasePath(AutoPilotDatabase.NAME)
    private fun settingsFile(context: Context) = File(context.filesDir, "datastore/autopilot.preferences_pb")
    private fun stagingDir(context: Context) = File(context.filesDir, "restore_pending")

    /** Writes the backup. The database is checkpointed first so the single file holds every change. */
    fun write(context: Context, db: AutoPilotDatabase, out: OutputStream): Info {
        runCatching { db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() } }
        val now = System.currentTimeMillis()
        val version = db.openHelper.readableDatabase.version
        var size = 0L
        ZipOutputStream(out.buffered()).use { zip ->
            fun put(name: String, file: File) {
                if (!file.isFile) return
                zip.putNextEntry(ZipEntry(name).apply { time = file.lastModified() })
                file.inputStream().use { size += it.copyTo(zip) }
                zip.closeEntry()
            }
            val manifest = JSONObject()
                .put("format", FORMAT)
                .put("app", "AutoPilot Intelligence")
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("dbVersion", version)
                .put("createdAtMs", now)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString(2).toByteArray())
            zip.closeEntry()
            put(DB, dbFile(context))
            put(SETTINGS, settingsFile(context))
            put(MAKER, File(context.filesDir, "maker_codes.json"))
            val photos = File(context.filesDir, "inspections")
            photos.walkTopDown().filter { it.isFile }.forEach { put(INSPECTIONS + it.relativeTo(photos).invariantSeparatorsPath, it) }
        }
        return Info(now, BuildConfig.VERSION_NAME, version, size)
    }

    /**
     * Checks a backup and stages it for the next start. Returns what it holds, or throws with a plain reason.
     * Nothing of the current data is touched here.
     */
    fun stage(context: Context, input: InputStream, currentDbVersion: Int): Info {
        val staging = stagingDir(context)
        staging.deleteRecursively()
        staging.mkdirs()
        var manifest: JSONObject? = null
        var total = 0L
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    // Only the entries a backup can contain; nothing else is written, and no path can climb out.
                    val allowed = name == MANIFEST || name == DB || name == SETTINGS || name == MAKER ||
                        (name.startsWith(INSPECTIONS) && !name.contains("..") && !entry.isDirectory)
                    if (!allowed) continue
                    if (name == MANIFEST) {
                        manifest = JSONObject(zip.readBytes().decodeToString())
                        continue
                    }
                    val target = File(staging, name)
                    if (!target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) continue
                    target.parentFile?.mkdirs()
                    target.outputStream().use { total += zip.copyTo(it) }
                    if (total > MAX_BYTES) throw IllegalArgumentException("This file is larger than any backup of this app could be.")
                }
            }
            val m = manifest ?: throw IllegalArgumentException("This is not an AutoPilot backup (no manifest inside).")
            if (m.optInt("format") != FORMAT) throw IllegalArgumentException("This backup was made by a different app version and cannot be read.")
            val dbVersion = m.optInt("dbVersion")
            if (dbVersion > currentDbVersion) throw IllegalArgumentException("This backup comes from a newer version of the app. Update the app first, then restore.")
            val db = File(staging, DB)
            if (!db.isFile) throw IllegalArgumentException("The backup has no database in it.")
            checkDatabase(db, currentDbVersion)
            return Info(m.optLong("createdAtMs"), m.optString("appVersion"), dbVersion, total)
        } catch (t: Throwable) {
            staging.deleteRecursively()
            throw t
        }
    }

    private fun checkDatabase(file: File, currentDbVersion: Int) {
        val header = ByteArray(16).also { b -> file.inputStream().use { it.read(b) } }
        if (!header.decodeToString().startsWith("SQLite format 3")) throw IllegalArgumentException("The database in the backup is damaged.")
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            if (db.version > currentDbVersion) throw IllegalArgumentException("This backup comes from a newer version of the app. Update the app first, then restore.")
            val ok = db.rawQuery("PRAGMA quick_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" }
            if (!ok) throw IllegalArgumentException("The database in the backup is damaged.")
            val hasVehicles = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='vehicles'", null).use { it.moveToFirst() }
            if (!hasVehicles) throw IllegalArgumentException("This is not an AutoPilot database.")
        } finally {
            db.close()
        }
    }

    fun hasStaged(context: Context): Boolean = File(stagingDir(context), DB).isFile

    fun discardStaged(context: Context) { stagingDir(context).deleteRecursively() }

    /**
     * Swaps a staged backup in. Must run at process start, before anything opens the database or settings.
     * The database's version tells Room which upgrades to run on first open.
     */
    fun applyStaged(context: Context): Boolean {
        val staging = stagingDir(context)
        val db = File(staging, DB)
        if (!db.isFile) return false
        return runCatching {
            val target = dbFile(context)
            target.parentFile?.mkdirs()
            listOf(target, File(target.path + "-wal"), File(target.path + "-shm"), File(target.path + "-journal")).forEach { it.delete() }
            db.copyTo(target, overwrite = true)
            File(staging, SETTINGS).takeIf { it.isFile }?.copyTo(settingsFile(context).also { it.parentFile?.mkdirs() }, overwrite = true)
            val maker = File(context.filesDir, "maker_codes.json")
            File(staging, MAKER).let { if (it.isFile) it.copyTo(maker, overwrite = true) else maker.delete() }
            val photos = File(context.filesDir, "inspections")
            photos.deleteRecursively()
            File(staging, INSPECTIONS).takeIf { it.isDirectory }?.copyRecursively(photos, overwrite = true)
            true
        }.also { staging.deleteRecursively() }.getOrDefault(false)
    }

    /** Restarts the app so the restored data is opened fresh. */
    fun restart(context: Context) {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

    fun suggestedName(): String = "AutoPilot-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".zip"

    fun readFrom(context: Context, uri: Uri, currentDbVersion: Int): Info =
        context.contentResolver.openInputStream(uri)?.use { stage(context, it, currentDbVersion) }
            ?: throw IllegalArgumentException("The file could not be opened.")

    /** 2 GB: far above any real backup, low enough to stop a ZIP bomb from filling the phone. */
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
}
