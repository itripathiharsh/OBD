package com.autopilot.obd.ownership

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.autopilot.obd.database.dao.OwnershipDao
import com.autopilot.obd.database.entities.TripPointEntity
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.vehicle.profiles.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Records the GPS route of each trip, when the user has turned it on and allowed location.
 *
 * Uses the phone's own GPS through Android's LocationManager, so it needs no Google services and sends nothing
 * anywhere. A fix is stored every 2 seconds with the car's speed at that moment, for the speedometer check.
 *
 * Android only gives location to an app in the background when the trip's foreground service was started with
 * location allowed: that is the case when the app was open at the start of the drive, or when the user chose
 * "Allow all the time". A drive started by the car's Bluetooth with the app closed and only "While using the
 * app" allowed records no route until the app is opened.
 */
class RouteRecorder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val session: ObdSessionController,
    private val settings: SettingsRepository,
    private val dao: OwnershipDao,
) {
    private var listener: LocationListener? = null

    fun start() {
        scope.launch {
            combine(
                session.tripStart,
                settings.settings.map { it.recordRoute }.distinctUntilChanged(),
                session.session.map { it.vehicle?.id to it.isDemo }.distinctUntilChanged(),
            ) { start, on, (vehicleId, demo) -> if (on && start != null && vehicleId != null && !demo) vehicleId to start else null }
                .distinctUntilChanged()
                .collect { trip -> withContext(Dispatchers.Main) { if (trip == null) stop() else begin(trip.first, trip.second) } }
        }
    }

    fun permitted(): Boolean = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun begin(vehicleId: Long, tripStartMs: Long) {
        stop()
        if (!permitted()) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) return
        val l = LocationListener { loc -> save(vehicleId, tripStartMs, loc) }
        listener = l
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, INTERVAL_MS, 0f, l, Looper.getMainLooper()) }
            .onFailure { listener = null }
    }

    private fun save(vehicleId: Long, tripStartMs: Long, loc: Location) {
        val accuracy = if (loc.hasAccuracy()) loc.accuracy else 999f
        // Fixes worse than 100 m say nothing useful about a road.
        if (accuracy > 100f) return
        val obd = session.readings.value[0x0D]?.value?.toFloat()
        val point = TripPointEntity(
            vehicleId = vehicleId,
            tripStartMs = tripStartMs,
            timeMs = loc.time.takeIf { it > 0 } ?: System.currentTimeMillis(),
            lat = loc.latitude,
            lon = loc.longitude,
            accuracyM = accuracy,
            gpsSpeedKph = if (loc.hasSpeed() && (Build.VERSION.SDK_INT < 26 || !loc.hasSpeedAccuracy() || loc.speedAccuracyMetersPerSecond < 2f)) loc.speed * 3.6f else null,
            obdSpeedKph = obd,
        )
        scope.launch { runCatching { dao.insertPoint(point) } }
    }

    fun stop() {
        val l = listener ?: return
        runCatching { context.getSystemService(LocationManager::class.java)?.removeUpdates(l) }
        listener = null
    }

    companion object {
        const val INTERVAL_MS = 2_000L
    }
}
