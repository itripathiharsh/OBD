package com.autopilot.obd.ownership

import com.autopilot.obd.database.entities.TripPointEntity
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the GPS route of a trip can tell: the distance driven by GPS, and how far the car's own speedometer
 * signal is off.
 *
 * Phone GPS is good to a few metres in the open and much worse between tall buildings or in tunnels, so only
 * fixes with a stated accuracy of 25 m or better are used for distance, and 15 m or better for speed.
 * Speed is compared only at 30 km/h and above, where GPS speed (measured from the Doppler shift, not from
 * position jumps) is steady. A car's speedometer signal normally reads a few percent high by design; tyres of
 * a different size or wear change it further.
 */
object RouteCheck {
    data class Result(
        val gpsKm: Double?,
        /** OBD speed ÷ GPS speed, median. 1.04 means the car's speed reads 4 % high. */
        val speedRatio: Double?,
        val speedSamples: Int,
        val points: Int,
        val usablePoints: Int,
    )

    const val MIN_SPEED_SAMPLES = 20

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0088
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun analyse(points: List<TripPointEntity>): Result {
        val good = points.filter { it.accuracyM <= 25f }.sortedBy { it.timeMs }
        var km = 0.0
        for (i in 1 until good.size) {
            val a = good[i - 1]
            val b = good[i]
            val d = haversineKm(a.lat, a.lon, b.lat, b.lon)
            val hours = (b.timeMs - a.timeMs) / 3_600_000.0
            // A jump faster than any car is a bad fix, not driving.
            if (hours <= 0 || d / hours > 250) continue
            km += d
        }
        val ratios = points
            .filter { it.accuracyM <= 15f && (it.gpsSpeedKph ?: 0f) >= 30f && (it.obdSpeedKph ?: 0f) > 0f }
            .map { it.obdSpeedKph!!.toDouble() / it.gpsSpeedKph!!.toDouble() }
            .filter { it in 0.7..1.3 }
            .sorted()
        return Result(
            gpsKm = km.takeIf { good.size >= 2 && it > 0.05 },
            speedRatio = ratios.takeIf { it.size >= MIN_SPEED_SAMPLES }?.let { it[it.size / 2] },
            speedSamples = ratios.size,
            points = points.size,
            usablePoints = good.size,
        )
    }

    /** Plain sentence about the speedometer, or null when there was not enough fast, clear-sky driving. */
    fun speedText(r: Result): String? {
        val ratio = r.speedRatio ?: return null
        val pct = (ratio - 1) * 100
        return when {
            kotlin.math.abs(pct) < 1.5 -> "The car's speed matches GPS within 1.5 %."
            pct > 0 -> "The car's speed reads %.1f %% higher than GPS. Most speedometers read a little high by design.".format(pct)
            else -> "The car's speed reads %.1f %% lower than GPS. Larger or new tyres can cause this; trip distances then read low too.".format(-pct)
        }
    }
}
