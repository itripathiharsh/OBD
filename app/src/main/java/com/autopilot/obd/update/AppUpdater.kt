package com.autopilot.obd.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.autopilot.obd.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A newer build published as a GitHub release with an APK attached. */
data class UpdateInfo(
    val version: String,
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val pageUrl: String,
    /** SHA-256 GitHub publishes for the file, lower-case hex. Null on old releases. */
    val sha256: String? = null,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    data class ReadyToInstall(val info: UpdateInfo, val file: File) : UpdateState
    data class Failed(val message: String, val info: UpdateInfo? = null) : UpdateState
}

/**
 * Self-update from GitHub releases of [REPO].
 *
 * To ship an update: raise versionName in app/build.gradle.kts, build the APK with the same signing
 * key, and publish a GitHub release tagged `v<versionName>` with the APK attached. Every installed
 * copy sees it when the app is opened, brought back to the front, or while it stays open (GitHub is asked at most every
 * [CHECK_INTERVAL_MS]) and offers to update.
 *
 * Android never lets a side-loaded app replace itself silently: the app downloads the APK in the
 * background, then the system installer asks the user to confirm with one tap.
 */
object AppUpdater {
    const val REPO = "itripathiharsh/OBD"
    private const val CHECK_INTERVAL_MS = 60 * 60 * 1000L
    private const val PREFS = "app_update"

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** Version the user answered with "Later". Not offered again until the app is started anew. */
    @Volatile private var postponed: String? = null

    /** Automatic check: rate-limited and silent unless something newer (not skipped or postponed) exists. */
    suspend fun checkAutomatically(context: Context) {
        // Never replace a dialog that is already showing, such as a finished download.
        if (_state.value != UpdateState.Idle) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong("lastCheck", 0)
        // A clock that was set back must not silence the check.
        if (System.currentTimeMillis() - last in 0 until CHECK_INTERVAL_MS) {
            // Still offer a version already found earlier.
            prefs.getString("pendingTag", null)?.takeIf { it != postponed && it != prefs.getString("skipped", null) }?.let { return check(context, manual = false) }
            return
        }
        check(context, manual = false)
    }

    /** [manual] checks ignore "skip this version" and report "up to date". */
    suspend fun check(context: Context, manual: Boolean) {
        if (_state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val result = runCatching { withContext(Dispatchers.IO) { fetch() } }
        result.onFailure {
            _state.value = if (manual) UpdateState.Failed("Could not reach GitHub: ${it.message ?: it.javaClass.simpleName}") else UpdateState.Idle
        }
        result.onSuccess { info ->
            // Only a check that reached GitHub counts. Otherwise one offline launch would delay the next check for hours.
            prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
            val newer = info != null && VersionCompare.isNewer(info.version, currentVersion)
            val skipped = info != null && (prefs.getString("skipped", null) == info.tag || postponed == info.tag)
            prefs.edit().putString("pendingTag", if (newer) info?.tag else null).apply()
            _state.value = when {
                newer && (manual || !skipped) -> UpdateState.Available(info!!)
                manual -> UpdateState.UpToDate
                else -> UpdateState.Idle
            }
        }
    }

    fun skip(context: Context, info: UpdateInfo) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("skipped", info.tag).apply()
        _state.value = UpdateState.Idle
    }

    fun dismiss() {
        val s = _state.value
        if (s is UpdateState.Available) postponed = s.info.tag
        if (s !is UpdateState.Downloading) _state.value = UpdateState.Idle
    }

    /** For tests: what a fresh start of the app looks like. */
    internal fun forgetPostponed() { postponed = null }

    /** Replaced in tests, which must not use the network. */
    internal var fetch: () -> UpdateInfo? = ::fetchLatest

    /** Newest release (pre-releases included) that has an APK asset. */
    private fun fetchLatest(): UpdateInfo? {
        val conn = (URL("https://api.github.com/repos/$REPO/releases?per_page=15").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "CarReadout-Android-Updater")
        }
        try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val releases = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            var best: UpdateInfo? = null
            for (i in 0 until releases.length()) {
                val r = releases.getJSONObject(i)
                if (r.optBoolean("draft")) continue
                val assets = r.optJSONArray("assets") ?: continue
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) } ?: continue
                val tag = r.optString("tag_name")
                val info = UpdateInfo(
                    version = VersionCompare.versionOf(tag),
                    tag = tag,
                    notes = r.optString("body").trim(),
                    apkUrl = apk.optString("browser_download_url"),
                    apkSizeBytes = apk.optLong("size"),
                    pageUrl = r.optString("html_url"),
                    sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
                )
                if (best == null || VersionCompare.isNewer(info.version, best.version)) best = info
            }
            return best
        } finally {
            conn.disconnect()
        }
    }

    suspend fun download(context: Context, info: UpdateInfo) {
        _state.value = UpdateState.Downloading(info, 0f)
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "CarReadout-${info.version}.apk")
        val result = runCatching {
            withContext(Dispatchers.IO) {
                var url = URL(info.apkUrl)
                var conn: HttpURLConnection
                // GitHub asset links redirect to a CDN on another host, which HttpURLConnection won't follow itself.
                var hops = 0
                while (true) {
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15_000
                        readTimeout = 30_000
                        setRequestProperty("User-Agent", "CarReadout-Android-Updater")
                    }
                    val code = conn.responseCode
                    if (code in 300..399 && hops++ < 5) {
                        url = URL(url, conn.getHeaderField("Location")); conn.disconnect(); continue
                    }
                    if (code != 200) error("HTTP $code")
                    break
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.apkSizeBytes
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0 && done - lastReport > 256 * 1024) {
                                lastReport = done
                                _state.value = UpdateState.Downloading(info, (done.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                conn.disconnect()
                ApkCheck.problem(info, inspect(context, file), inspectSelf(context))?.let { error(it) }
            }
        }
        _state.value = result.fold(
            onSuccess = { UpdateState.ReadyToInstall(info, file) },
            onFailure = { file.delete(); UpdateState.Failed("Update not installed: ${it.message ?: it.javaClass.simpleName}", info) },
        )
        if (result.isSuccess) install(context, info, file)
    }

    private fun inspect(context: Context, file: File): ApkFacts {
        val info = context.packageManager.getPackageArchiveInfo(file.path, signatureFlag)
        // Some Android versions leave these unset for a file, and then return no certificates.
        info?.applicationInfo?.let { it.sourceDir = file.path; it.publicSourceDir = file.path }
        return ApkFacts(file.length(), sha256(file), info?.packageName, info?.let { versionCode(it) }, info?.let { signers(it) }.orEmpty())
    }

    private fun inspectSelf(context: Context): ApkFacts {
        val info = context.packageManager.getPackageInfo(context.packageName, signatureFlag)
        return ApkFacts(0, "", info.packageName, versionCode(info), signers(info))
    }

    @Suppress("DEPRECATION")
    private val signatureFlag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun versionCode(i: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(i: PackageInfo): Set<String> {
        val certs = if (Build.VERSION.SDK_INT >= 28) i.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } else i.signatures
        return certs.orEmpty().filterNotNull().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Opens the system installer, or the "install unknown apps" setting if that is still off. */
    fun install(context: Context, info: UpdateInfo, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.ReadyToInstall(info, file)
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** What is known about an APK file or the installed app. */
data class ApkFacts(val sizeBytes: Long, val sha256: String, val packageName: String?, val versionCode: Long?, val signers: Set<String>)

/** Decides whether a downloaded file may be handed to the installer. */
object ApkCheck {
    /** The reason to refuse [file], or null when it is the genuine next version of [installed]. */
    fun problem(info: UpdateInfo, file: ApkFacts, installed: ApkFacts): String? = when {
        info.apkSizeBytes > 0 && file.sizeBytes != info.apkSizeBytes -> "the download is incomplete. Please try again."
        info.sha256 != null && file.sha256 != info.sha256 -> "the file does not match the one published on GitHub."
        file.packageName == null -> "the file is not a valid Android app."
        file.packageName != installed.packageName -> "the file is a different app (${file.packageName})."
        (file.versionCode ?: 0) < (installed.versionCode ?: 0) -> "the file is older than the installed version."
        file.signers.isEmpty() || installed.signers.none { it in file.signers } -> "the file is signed with a different key than this app, so Android would reject it."
        else -> null
    }
}

/** Compares dotted versions such as "1.2.0", ignoring a leading "v" and suffixes like "-debug". */
object VersionCompare {
    fun versionOf(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    private fun parts(v: String): List<Int> =
        versionOf(v).substringBefore('-').substringBefore('+').split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
