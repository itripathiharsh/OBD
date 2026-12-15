package com.autopilot.obd.ownership

import com.autopilot.obd.database.entities.TripPointEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteCheckTest {
    /** Points heading north; 0.009° of latitude is about 1 km. */
    private fun drive(n: Int, stepDeg: Double, everyMs: Long, gps: Float?, obd: Float?, acc: Float = 5f) =
        (0 until n).map { TripPointEntity(vehicleId = 1, tripStartMs = 0, timeMs = it * everyMs, lat = 28.6 + it * stepDeg, lon = 77.2, accuracyM = acc, gpsSpeedKph = gps, obdSpeedKph = obd) }

    @Test fun haversineMatchesAKnownDistance() {
        // Delhi (28.6139, 77.2090) to Mumbai (19.0760, 72.8777) is about 1,150 km in a straight line.
        assertEquals(1150.0, RouteCheck.haversineKm(28.6139, 77.2090, 19.0760, 72.8777), 15.0)
    }

    @Test fun gpsDistanceAddsUpTheRoute() {
        val r = RouteCheck.analyse(drive(11, 0.0009, 6_000, 60f, 62f)) // 10 steps of ~100 m
        assertEquals(1.0, r.gpsKm!!, 0.02)
    }

    @Test fun badFixesAndJumpsAreLeftOut() {
        val pts = drive(11, 0.0009, 6_000, 60f, 62f).toMutableList()
        pts[5] = pts[5].copy(lat = 30.0) // 150 km away in 6 s: a bad fix
        pts[6] = pts[6].copy(accuracyM = 80f)
        assertTrue(RouteCheck.analyse(pts).gpsKm!! < 1.0)
    }

    @Test fun speedometerErrorIsTheMedianRatio() {
        val r = RouteCheck.analyse(drive(30, 0.0009, 6_000, 50f, 52f))
        assertEquals(1.04, r.speedRatio!!, 1e-6)
        assertTrue(RouteCheck.speedText(r)!!.contains("4.0 % higher"))
    }

    @Test fun slowOrFewSamplesGiveNoSpeedVerdict() {
        assertNull(RouteCheck.analyse(drive(30, 0.0002, 6_000, 20f, 21f)).speedRatio) // below 30 km/h
        assertNull(RouteCheck.analyse(drive(10, 0.0009, 6_000, 60f, 62f)).speedRatio) // too few
    }
}
