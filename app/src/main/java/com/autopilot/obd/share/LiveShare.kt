package com.autopilot.obd.share

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.analysis.HealthReport
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.di.ServiceLocator
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.obd.services.DriveService
import com.autopilot.obd.obd.services.ObdSessionController
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What Dashscape may know about the car. Plain values only: no VIN, no location, no trips.
 * A value the car did not give, or gave too long ago, is left out instead of being sent as zero.
 */
object LiveShare {
    const val VERSION = 1
    private const val FRESH_MS = 90_000L
    private const val LIVE_MS = 6_000L

    fun of(
        session: ObdSessionController.SessionState,
        readings: Map<Int, SensorReading>,
        derived: DerivedMetrics,
        health: HealthReport,
        redline: Int?,
        hasAdapter: Boolean,
        now: Long,
    ): Map<String, Any> = buildMap {
        put("version", VERSION)
        put("hasAdapter", hasAdapter)
        put(
            "state",
            when (session.connectionState) {
                ConnectionState.CONNECTED -> "on"
                ConnectionState.DISCONNECTED -> "off"
                ConnectionState.ERROR -> "failed"
                else -> "connecting"
            },
        )
        if (session.connectionState != ConnectionState.CONNECTED) return@buildMap
        put("demo", session.isDemo)
        session.vehicle?.name?.takeIf { it.isNotBlank() }?.let { put("car", it.take(60)) }

        fun value(pid: Int, within: Long): Double? = readings[pid]
            ?.takeIf { it.status.isUsable && now - it.timestampMs in -FRESH_MS..within }?.value?.takeIf { it.isFinite() }
        value(0x0C, LIVE_MS)?.let { put("rpm", it) }
        value(0x0D, LIVE_MS)?.let { put("kmh", it) }
        value(0x04, LIVE_MS)?.let { put("load", it) }
        value(0x05, FRESH_MS)?.let { put("coolant", it) }
        value(0x2F, FRESH_MS)?.let { put("fuel", it) }
        value(0x42, FRESH_MS)?.let { put("volts", it) }
        redline?.let { put("redline", it) }
        derived.fuelRateLph?.let { put("litresPerHour", it) }
        derived.avgKmPerL?.let { put("kmPerLitre", it) }
        derived.fuelUsedL?.let { put("litres", it) }
        put("distanceKm", derived.distanceKm)
        // A score from a partial check is not the car's score.
        health.score?.takeIf { health.complete }?.let { put("score", it) }
        // The newest read counts: the user's own scan, or the quiet one of the background fault watch.
        listOfNotNull(session.lastScan, session.watched).filter { !it.nothingRead }.maxByOrNull { it.scanTimeMs }?.let { scan ->
            scan.milOn?.let { put("engineLight", it) }
            // A failed read of the stored codes must not look like "no codes".
            if (scan.storedRead != CodeRead.OK && scan.codeCount == 0) return@let
            put("scannedAt", scan.scanTimeMs)
            put("codes", (scan.stored + scan.permanent).distinctBy { it.displayCode }.map { it.displayCode })
            put("codeWords", (scan.stored + scan.permanent).distinctBy { it.displayCode }.map { it.standardDescription.orEmpty() })
            put("pending", scan.pending.map { it.displayCode }.distinct())
        }
    }

    fun bundle(values: Map<String, Any>) = Bundle().apply {
        for ((k, v) in values) when (v) {
            is Int -> putInt(k, v)
            is Long -> putLong(k, v)
            is Double -> putDouble(k, v)
            is Boolean -> putBoolean(k, v)
            is String -> putString(k, v)
            is List<*> -> putStringArrayList(k, ArrayList(v.map { it.toString() }))
        }
    }
}

/**
 * Lets Dashscape, the sister launcher, show the car's values without CarReadout being on the screen.
 *
 * - `read`: the values of [LiveShare].
 * - `connect`: one attempt with the adapter the user already chose in this app.
 *
 * Read-only for the car, and answers nobody but a Dashscape signed with its own key.
 */
class LiveShareProvider : ContentProvider() {
    private val connecting = AtomicBoolean(false)

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context ?: return null
        if (!isDashscape()) throw SecurityException("Only Dashscape may read this")
        val container = ServiceLocator.container(context)
        val controller = container.sessionController
        return when (method) {
            "read" -> LiveShare.bundle(
                LiveShare.of(
                    controller.session.value, controller.readings.value, controller.analysis.value.derived, controller.health.value,
                    controller.specs.value?.redlineRpm, runBlocking { withTimeoutOrNull(1_000) { container.autoConnector.saved() } } != null, System.currentTimeMillis(),
                ),
            )
            "connect" -> {
                val idle = controller.session.value.connectionState.let { it == ConnectionState.DISCONNECTED || it == ConnectionState.ERROR }
                if (idle && connecting.compareAndSet(false, true)) container.applicationScope.launch {
                    try {
                        // With the service the trip is logged and the link survives; without it (newer Android, app in the
                        // background) the link lives as long as Dashscape looks at it.
                        if (container.autoConnector.connectSaved().isSuccess) DriveService.start(context, DriveService.ACTION_KEEP)
                    } finally {
                        connecting.set(false)
                    }
                }
                Bundle()
            }
            else -> null
        }
    }

    private fun isDashscape(): Boolean {
        val pm = context?.packageManager ?: return false
        val uid = Binder.getCallingUid()
        if (pm.getPackagesForUid(uid).orEmpty().none { it == DASHSCAPE }) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.hasSigningCertificate(DASHSCAPE, DASHSCAPE_KEY.hex(), PackageManager.CERT_INPUT_SHA256)
            } else {
                @Suppress("DEPRECATION", "PackageManagerGetSignatures")
                pm.getPackageInfo(DASHSCAPE, PackageManager.GET_SIGNATURES).signatures.orEmpty()
                    .any { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).contentEquals(DASHSCAPE_KEY.hex()) }
            }
        }.getOrDefault(false)
    }

    private fun String.hex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    private companion object {
        const val DASHSCAPE = "com.helm.launcher"
        const val DASHSCAPE_KEY = "437de9967e403b5f8dd30dc933ebaa95e0472eb6aea0a8fe74576e1f5b1a5710"
    }
}
