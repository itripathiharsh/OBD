package com.autopilot.obd.coaching

import com.autopilot.obd.database.entities.TripEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class DriverScoresTest {
    private fun trip(day: LocalDate, km: Double = 10.0, eco: Int = 90, brakes: Int = 0, starts: Int = 0, skills: SkillSummary? = null) = TripEntity(
        vehicleId = 1, vehicleName = "Car", startedAtMs = day.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
        endedAtMs = day.atTime(9, 30).toInstant(ZoneOffset.UTC).toEpochMilli(), distanceKm = km, fuelUsed = null, fuelUnit = "L",
        cost = null, economy = null, efficiencyPct = null, ecoScore = eco, healthScore = null, idleSeconds = 0, idleWaste = null,
        maxSpeedKph = null, harshAccelerations = starts, harshBrakes = brakes, events = "", highlight = "", tip = "", source = "LIVE",
        skills = skills?.toJson().orEmpty(),
    )

    @Test fun safetyCountsPerTenKilometres() {
        assertEquals(100, DriverScores.safety(0, 0, 0, 25.0))
        assertEquals("a short trip counts each stop in full", 84, DriverScores.safety(2, 0, 0, 3.0))
        assertEquals("the same two stops over 40 km weigh a quarter", 96, DriverScores.safety(2, 0, 0, 40.0))
        assertEquals(0, DriverScores.safety(20, 0, 0, 5.0))
    }

    @Test fun overallLeavesOutWhatWasNotMeasured() {
        assertEquals(80, DriverScores(80, 80, null, null, null).overall)
        // Eco 3, safety 3, gears 1.5, smoothness 1.5, anticipation 1: (270 + 300 + 75 + 120 + 60) / 10
        assertEquals(83, DriverScores(90, 100, 50, 80, 60).overall)
    }

    @Test fun oldTripsWithoutSkillsStillScore() {
        val s = DriverScores.of(trip(LocalDate.of(2026, 12, 1), brakes = 1))
        assertEquals(90, s.eco)
        assertEquals(92, s.safety)
        assertNull(s.gears)
    }

    @Test fun weeksAreWeightedByDistance() {
        val monday = LocalDate.of(2026, 12, 7)
        val trips = listOf(
            trip(monday, km = 2.0, eco = 50),
            trip(monday.plusDays(2), km = 18.0, eco = 100),
            trip(monday.plusDays(7), km = 10.0, eco = 70),
        )
        val weeks = DriverTrends.weeks(trips, ZoneOffset.UTC)
        assertEquals(2, weeks.size)
        assertEquals(2, weeks[0].trips)
        assertEquals(95, weeks[0].eco)
        assertEquals(70, weeks[1].eco)
    }

    @Test fun badgesNeedARunOfGoodTrips() {
        val start = LocalDate.of(2026, 11, 2)
        val calm = (0 until 5).map { trip(start.plusDays(it.toLong())) }
        assertTrue(DriverTrends.badges(calm).first { it.title == "Calm driver" }.earned)
        val broken = calm.take(4) + trip(start.plusDays(4), brakes = 1)
        assertFalse(DriverTrends.badges(broken).first { it.title == "Calm driver" }.earned)
        val gears = (0 until 5).map {
            trip(start.plusDays(it.toLong()), skills = SkillSummary(manual = true, shifts = mapOf(ShiftVerdict.GOOD to 9, ShiftVerdict.LATE to 1), judgedUpshifts = 10))
        }
        assertTrue(DriverTrends.badges(gears).first { it.title == "Gear master" }.earned)
    }
}
