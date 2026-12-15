package com.autopilot.obd.coaching

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.Sample
import com.autopilot.obd.vehicle.specs.Transmission
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A simulated 5-speed manual petrol car. Gears in km/h per 1,000 rpm, like a small hatchback:
 * 1st 7.5, 2nd 13.5, 3rd 20, 4th 27, 5th 34.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class DriverSkillsTest {
    private val ratios = listOf(7.5, 13.5, 20.0, 27.0, 34.0)
    private val manualPetrol = VehicleSpecs(fuel = FuelKind.PETROL, transmission = Transmission.MANUAL, redlineRpm = 6_500)

    private fun coach(specs: VehicleSpecs = manualPetrol): DrivingCoach = DrivingCoach().apply {
        configure(specs)
        setGears(GearProfile(ratios.map { Gear(it, 120.0, 0.01) }))
    }

    private var t = 0L

    /** One moment: rpm, then speed, then pedal, read together (as a fast adapter would). */
    private fun DrivingCoach.at(kmh: Double, rpm: Double, pedal: Double = 25.0) {
        onSample(Sample(0x0C, t, rpm))
        onSample(Sample(0x0D, t, kmh))
        onSample(Sample(0x49, t, pedal))
        t += 250
    }

    private fun DrivingCoach.inGear(gear: Int, kmh: Double, seconds: Double, pedal: Double = 25.0) {
        repeat((seconds * 4).toInt()) { at(kmh, kmh / ratios[gear - 1] * 1000, pedal) }
    }

    /** Clutch down for a moment: the engine sits between the two gears' speeds. */
    private fun DrivingCoach.clutch(kmh: Double, rpm: Double, steps: Int = 3) = repeat(steps) { at(kmh, rpm, 0.0) }

    private fun DrivingCoach.primePedal() {
        // The coach measures pedal from the lowest reading seen (closed throttle).
        repeat(4) { at(0.0, 850.0, 0.0) }
    }

    private fun DrivingCoach.count(type: CoachEventType) = state().counts[type] ?: 0

    @Test fun learnerFindsEveryGearFromOrdinaryDriving() {
        val learner = GearLearner()
        var ms = 0L
        // Drive through each gear for a while at varying speeds, with shifts and some neutral rolling in between.
        for ((i, r) in ratios.withIndex()) {
            val speeds = (0 until 160).map { 14.0 + i * 12 + (it % 40) * 0.25 }
            speeds.forEach { v -> learner.add(ms, v, v / r * 1000 * (1 + ((ms / 250) % 3 - 1) * 0.004)); ms += 250 }
            repeat(4) { learner.add(ms, 30.0, 900.0 + it * 300); ms += 250 }
        }
        val profile = learner.profile()
        assertEquals(5, profile.count)
        profile.gears.zip(ratios).forEach { (g, r) -> assertEquals(r, g.kmhPer1000, r * 0.02) }
        assertEquals(3, profile.gearOf(40.0, 2_000.0))
        assertNull("between gears", profile.gearOf(40.0, 2_500.0))

        // Stored and read back, the same gears come out.
        val again = GearLearner(GearLearner.decode(GearLearner.encode(learner.export()))).profile()
        assertEquals(profile.count, again.count)
        assertEquals(profile.gears[2].kmhPer1000, again.gears[2].kmhPer1000, 0.01)
    }

    @Test fun clutchSlipAndShiftingAreNotLearnedAsGears() {
        val learner = GearLearner()
        var ms = 0L
        // Readings that never hold steady (rpm rising while speed stays put) teach nothing.
        repeat(400) { learner.add(ms, 30.0, 1_200.0 + (it % 6) * 250); ms += 250 }
        assertEquals(0, learner.profile().count)
    }

    @Test fun gearsAreNotNumberedWhileOneIsMissing() {
        fun profile(vararg r: Double) = GearProfile(r.map { Gear(it, 100.0, 0.01) })
        assertTrue(profile(7.5, 13.5, 20.0, 27.0, 34.0).usable)
        // 1st is used only briefly; without it every gear would be numbered one too low.
        val no1st = profile(13.5, 20.0, 27.0, 34.0)
        assertFalse(no1st.usable)
        assertTrue(no1st.missing!!.startsWith("1st gear"))
        assertNull(no1st.gearOf(40.0, 2_000.0))
        // 3rd never held long enough: 2nd to 4th is a 2× jump.
        assertFalse(profile(7.5, 13.5, 27.0, 34.0).usable)
        assertFalse(profile(7.5, 13.5).usable)
    }

    @Test fun firstGearIsLearnedFromPullingAway() {
        val learner = GearLearner()
        var ms = 0L
        // Twelve pull-aways in 1st from 6 to 18 km/h, speed read in whole km/h.
        repeat(12) {
            var v = 6.0
            while (v < 18) { learner.add(ms, kotlin.math.floor(v), v / 7.5 * 1000); v += 0.8; ms += 250 }
            repeat(8) { learner.add(ms, 0.0, 800.0); ms += 250 }
        }
        val gears = learner.profile().gears
        assertEquals(1, gears.size)
        assertEquals(7.5, gears[0].kmhPer1000, 0.4)
    }

    @Test fun goodEarlyLateAndPowerShiftsAreTold() {
        val c = coach()
        c.primePedal()
        // Good: 2nd to 3rd at about 3,000 rpm, landing at 2,000.
        c.inGear(2, 40.0, 3.0); c.clutch(40.0, 2_400.0); c.inGear(3, 40.0, 2.0)
        assertEquals(ShiftVerdict.GOOD, c.state().skills.lastShift!!.verdict)
        // Early: 2nd to 3rd at 22 km/h lands the engine at 1,100 rpm while still on the pedal.
        c.inGear(2, 22.0, 3.0); c.clutch(22.0, 1_400.0); c.inGear(3, 22.0, 2.0, pedal = 30.0)
        assertEquals(ShiftVerdict.EARLY, c.state().skills.lastShift!!.verdict)
        assertEquals(1, c.count(CoachEventType.EARLY_SHIFT))
        // Late: held 2nd to 3,500 rpm on a light pedal.
        c.inGear(2, 47.0, 3.0, pedal = 40.0); c.clutch(47.0, 2_800.0); c.inGear(3, 47.0, 2.0)
        assertEquals(ShiftVerdict.LATE, c.state().skills.lastShift!!.verdict)
        assertEquals(1, c.count(CoachEventType.LATE_SHIFT))
        // Flat out: high revs were wanted, so it is not judged.
        c.inGear(2, 47.0, 3.0, pedal = 85.0); c.clutch(47.0, 2_800.0); c.inGear(3, 47.0, 2.0, pedal = 85.0)
        assertEquals(ShiftVerdict.POWER, c.state().skills.lastShift!!.verdict)

        val s = c.skillSummary()
        assertEquals(3, s.judgedUpshifts)
        assertEquals(33, s.shiftAccuracy)
        assertTrue("every change is on the timeline", s.timeline.count { !it.kind.startsWith("E:") } >= 4)
    }

    @Test fun downshiftThatOverRevsIsRisky() {
        val c = coach()
        c.primePedal()
        c.inGear(2, 45.0, 3.0); c.clutch(45.0, 3_000.0); c.inGear(1, 45.0, 1.0)
        assertEquals(ShiftVerdict.RISKY_DOWN, c.state().skills.lastShift!!.verdict)
        assertEquals(1, c.count(CoachEventType.RISKY_DOWNSHIFT))
    }

    @Test fun revMatchIsMeasuredWhenTheEngineIsSeenBetweenGears() {
        val c = coach()
        c.primePedal()
        // 4th to 3rd at 54 km/h: 3rd needs 2,700 rpm. Blipping to 2,450 is a good match; letting it fall to 1,200 is not.
        c.inGear(4, 54.0, 2.0); c.clutch(54.0, 2_450.0, steps = 2); c.inGear(3, 54.0, 1.0)
        assertTrue(c.state().skills.lastShift!!.revMatch!! > 0.85)
        c.inGear(4, 54.0, 2.0); c.clutch(54.0, 1_200.0, steps = 2); c.inGear(3, 54.0, 1.0)
        assertTrue(c.state().skills.lastShift!!.revMatch!! < 0.5)
        assertEquals(2, c.skillSummary().revMatchTotal)
        assertEquals(1, c.skillSummary().revMatchGood)
    }

    @Test fun ridingTheClutchIsCaught() {
        val c = coach()
        c.primePedal()
        c.inGear(3, 30.0, 2.0)
        // 3rd at 30 km/h should be 1,500 rpm; the engine runs at 1,900 with the pedal pressed: slipping.
        repeat(14) { c.at(30.0, 1_900.0, 30.0) }
        assertEquals(1, c.count(CoachEventType.CLUTCH_RIDING))
        assertTrue(c.skillSummary().clutchSlipSeconds >= 1)
    }

    @Test fun rollingInNeutralIsCaught() {
        val c = coach()
        c.primePedal()
        c.inGear(3, 40.0, 2.0)
        var v = 40.0
        repeat(24) { c.at(v, 820.0, 0.0); v -= 0.4 }
        assertEquals(1, c.count(CoachEventType.NEUTRAL_COASTING))
    }

    @Test fun shiftUpAdviceWhenCruisingTooLow() {
        val c = coach()
        c.primePedal()
        // 3rd at 50 km/h is 2,500 rpm on a light pedal; 4th would still be 1,850.
        c.inGear(3, 50.0, 6.0, pedal = 20.0)
        assertEquals(1, c.count(CoachEventType.SHIFT_UP))
        assertEquals("Shift up to 4th", c.state().skills.hint)
        assertTrue(c.state().events.first().spoken.contains("fourth"))
    }

    @Test fun luggingAdviceNamesTheGear() {
        val c = coach()
        c.primePedal()
        // 5th at 40 km/h: 1,176 rpm under heavy load.
        repeat(12) {
            c.onSample(Sample(0x04, t, 90.0))
            c.at(40.0, 40.0 / 34.0 * 1000, 60.0)
        }
        val e = c.state().events.first { it.type == CoachEventType.LUGGING }
        assertTrue(e.message, e.message.contains("Shift down to 3rd"))
    }

    @Test fun automaticGearboxIsShownButNotJudged() {
        val c = coach(manualPetrol.copy(transmission = Transmission.TORQUE_CONVERTER))
        c.primePedal()
        c.inGear(2, 22.0, 3.0); c.clutch(22.0, 1_400.0); c.inGear(3, 22.0, 2.0, pedal = 30.0)
        assertEquals(3, c.state().skills.gear)
        assertEquals(0, c.count(CoachEventType.EARLY_SHIFT))
        assertNull(c.skillSummary().shiftAccuracy)
    }

    @Test fun cvtHasNoGears() {
        val c = coach(manualPetrol.copy(transmission = Transmission.CVT))
        c.inGear(3, 40.0, 2.0)
        assertNull(c.state().skills.gear)
        assertEquals(0, c.state().skills.gearCount)
    }

    @Test fun anticipationRewardsLiftingOffEarly() {
        val c = coach()
        c.primePedal()
        c.inGear(4, 60.0, 2.0, pedal = 30.0)
        // Lifted off, rolled on engine braking for 3 s, then braked firmly to a stop.
        var v = 60.0
        repeat(12) { c.at(v, v / 27 * 1000, 0.0); v -= 0.9 }
        while (v > 5) { c.at(v, 900.0, 0.0); v -= 3.0 }
        repeat(6) { c.at(0.0, 850.0, 0.0) }
        // Then one where the brakes came straight off the pedal.
        c.inGear(4, 60.0, 3.0, pedal = 30.0)
        v = 60.0
        while (v > 5) { c.at(v, 900.0, 0.0); v -= 3.0 }
        repeat(6) { c.at(0.0, 850.0, 0.0) }
        val s = c.skillSummary()
        assertEquals(2, s.anticipationTotal)
        assertEquals(1, s.anticipationGood)
    }

    @Test fun sharpBendFromGyroAndSpeed() {
        val c = coach()
        c.at(50.0, 2_500.0)
        // 50 km/h at 0.3 rad/s is 4.2 m/s² sideways (0.42 g) for a second.
        repeat(6) { c.onYaw(t, 0.3, true); c.at(50.0, 2_500.0) }
        assertEquals(1, c.count(CoachEventType.SHARP_TURN))
        assertEquals(1, c.skillSummary().sharpTurns)
        assertEquals(0.42, c.skillSummary().maxLateralG!!, 0.02)
        assertTrue("safety only: the eco score is untouched", c.state().ecoScore == 100)
        // A phone moving in the hand is ignored.
        repeat(6) { c.onYaw(t, 0.5, false); c.at(50.0, 2_500.0) }
        assertEquals(1, c.count(CoachEventType.SHARP_TURN))
    }

    @Test fun slopeFromAirPressureHeight() {
        val c = coach()
        var h = 100.0
        // 36 km/h (10 m/s) climbing 0.6 m every second: a 6% hill.
        repeat(16) {
            repeat(4) { c.at(36.0, 1_800.0) }
            c.onAltitude(t, h); h += 0.6
        }
        assertEquals(6.0, c.state().skills.gradientPct!!, 1.0)
        assertEquals(9.0, c.skillSummary().climbM!!, 1.5)
    }

    @Test fun pedalSmoothness() {
        val c = coach()
        c.primePedal()
        // A minute of gentle pedal, then stabbing it.
        repeat(250) { c.at(40.0, 2_000.0, 25.0 + (it % 8) * 0.5) }
        assertTrue(c.skillSummary().smoothness!! >= 98)
        repeat(250) { c.at(40.0, 2_000.0, if (it % 2 == 0) 10.0 else 60.0) }
        assertEquals(50.0, c.skillSummary().smoothness!!.toDouble(), 3.0)
    }

    @Test fun summarySurvivesSaving() {
        val c = coach()
        c.primePedal()
        c.inGear(2, 40.0, 3.0); c.clutch(40.0, 2_400.0); c.inGear(3, 40.0, 2.0)
        val s = c.skillSummary()
        val back = SkillSummary.fromJson(s.toJson())!!
        assertEquals(s.copy(), back)
        assertNull(SkillSummary.fromJson(""))
        assertNull(SkillSummary.fromJson("not json"))
    }

    @Test fun shiftGuideFromTheCarsOwnGears() {
        val guide = ShiftGuide.of(manualPetrol)
        val profile = GearProfile(ratios.map { Gear(it, 100.0, 0.01) })
        // 1st to 2nd is a big step (1.8×): change at 2,340 rpm so 2nd lands at 1,300.
        assertEquals(2_340, guide.upshiftRpm(profile, 1))
        // 4th to 5th is a small step: the 2,000 rpm floor applies.
        assertEquals(2_000, guide.upshiftRpm(profile, 4))
        assertNull("no gear above 5th", guide.upshiftRpm(profile, 5))
        assertEquals(17.6, guide.upshiftKmh(profile, 1)!!, 0.1)
        assertEquals(5, guide.bestGear(profile, 60.0))
        assertFalse(GearProfile(ratios.take(2).map { Gear(it, 100.0, 0.01) }).usable)
        val diesel = ShiftGuide.of(manualPetrol.copy(fuel = FuelKind.DIESEL))
        assertTrue(diesel.upshiftHigh < guide.upshiftHigh)
    }

    @Test fun timelinePairsSpeedWithNearestRpm() {
        val profile = GearProfile(ratios.map { Gear(it, 100.0, 0.01) })
        val samples = listOf(
            Triple(0x0C, 0L, 2_000.0), Triple(0x0D, 100L, 40.0),
            Triple(0x0C, 1_000L, 1_500.0), Triple(0x0D, 1_100L, 40.5),
            Triple(0x0D, 5_000L, 30.0),
        )
        val points = TripTimeline.build(samples, profile)
        assertEquals(3, points.size)
        assertEquals(3, points[0].gear)
        assertEquals(4, points[1].gear)
        assertNull("no rpm read near it", points[2].rpm)
        assertNotNull(points[1].rpm)
    }
}
