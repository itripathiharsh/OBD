package com.autopilot.obd.coaching

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.vehicle.specs.Aspiration
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachScoringTest {
    @Test
    fun breakdownAddsUp() {
        val b = CoachScoring.breakdown(mapOf(CoachEventType.HARSH_BRAKE to 2, CoachEventType.THROTTLE_SPIKE to 1), idleWaste = 0.25, coastingSeconds = 180)
        // 100 − 8 − 2 − 5 (0.25 L × 20) + 3 (3 min coasting) = 88
        assertEquals(88, b.total)
        assertEquals("Good", b.grade)
        assertEquals(b.total.toDouble(), b.lines.sumOf { it.points }, 0.5)
    }

    @Test
    fun capsAndClamp() {
        assertEquals(85, CoachScoring.breakdown(emptyMap(), idleWaste = 5.0, coastingSeconds = 0).total) // idle capped at 15
        assertEquals(100, CoachScoring.breakdown(emptyMap(), 0.0, 3600).total) // bonus cannot exceed 100
        assertEquals(0, CoachScoring.breakdown(mapOf(CoachEventType.COLD_REVS to 40), 0.0, 0).total)
    }

    @Test
    fun rulesUseCarThresholds() {
        val turbo = VehicleSpecs(fuel = FuelKind.PETROL, redlineRpm = 6000, aspiration = Aspiration.TURBO)
        val rules = CoachScoring.rules(turbo).associateBy { it.type }
        assertTrue(rules.getValue(CoachEventType.COLD_REVS).trigger.contains("2700 rpm"))
        assertTrue(rules.getValue(CoachEventType.OVER_REV).trigger.contains("3900 rpm"))
        assertTrue(rules.getValue(CoachEventType.TURBO_COLD).active)
        assertFalse(rules.getValue(CoachEventType.COLD_REVS).active)
    }

    @Test
    fun liveScoreMatchesExplanation() {
        val coach = DrivingCoach(VehicleSpecs(fuel = FuelKind.PETROL))
        var t = 0L
        // Cold engine revved hard: fires a cold-revs tip.
        coach.onSample(com.autopilot.obd.analysis.Sample(0x05, t, 40.0))
        repeat(20) { t += 200; coach.onSample(com.autopilot.obd.analysis.Sample(0x0D, t, 30.0)); coach.onSample(com.autopilot.obd.analysis.Sample(0x0C, t, 4000.0)) }
        val s = coach.state()
        assertTrue(s.counts.isNotEmpty())
        assertEquals(CoachScoring.breakdown(s.counts, s.idleWaste, s.coastingSeconds).total, s.ecoScore)
    }
}
