package com.autopilot.obd.analysis

import com.autopilot.obd.coaching.CoachEventType
import com.autopilot.obd.coaching.DrivingCoach
import com.autopilot.obd.coaching.TripLogger
import com.autopilot.obd.coaching.TripReport
import com.autopilot.obd.diagnostics.dtc.DtcInterpreter
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.diagnostics.dtc.Urgency
import com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService
import com.autopilot.obd.diagnostics.readiness.UsedCarInspection
import com.autopilot.obd.obd.services.AdapterBenchmark
import com.autopilot.obd.telemetry.scheduler.PollTiers
import com.autopilot.obd.vehicle.specs.Aspiration
import com.autopilot.obd.vehicle.specs.Transmission
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnaAnalysisTest {

    // ------------------------------------------------------------------ fuel maths

    @Test
    fun mafFuelFlowPetrol() {
        // 10 g/s air ÷ 14.7 = 0.680 g/s fuel = 2449 g/h ÷ 745 g/L = 3.29 L/h
        assertEquals(3.29, FuelMath.fromAir(10.0, FuelKind.PETROL), 0.01)
        // +10% trim means the ECU is adding 10% fuel.
        assertEquals(3.62, FuelMath.fromAir(10.0, FuelKind.PETROL, 10.0), 0.01)
    }

    @Test
    fun dieselNeverUsesAirflow() {
        assertNull(FuelMath.method(FuelKind.DIESEL, has5E = false, hasMaf = true, hasMap = true, displacementCc = 1500))
        assertEquals(FuelMath.Method.ECU_RATE, FuelMath.method(FuelKind.DIESEL, has5E = true, hasMaf = true, hasMap = true, displacementCc = 1500))
        assertEquals(FuelMath.Method.SPEED_DENSITY, FuelMath.method(FuelKind.PETROL, has5E = false, hasMaf = false, hasMap = true, displacementCc = 1197))
        assertNull(FuelMath.method(FuelKind.PETROL, has5E = false, hasMaf = false, hasMap = true, displacementCc = null))
    }

    @Test
    fun speedDensityIsPlausibleAtIdle() {
        // 1.2 L at 800 rpm, 30 kPa, 30 °C: a real engine idles at about 2–3 g/s.
        val air = FuelMath.speedDensityAirGs(30.0, 30.0, 800.0, 1197)
        assertTrue("air $air", air in 1.5..4.0)
    }

    @Test
    fun wheelPowerPhysics() {
        // 1200 kg at 20 m/s accelerating 1 m/s²: 1200·1 + 0.015·1200·9.81 + 0.5·1.2·0.75·400 = 1556.6 N → 31.1 kW
        assertEquals(31.1, FuelMath.wheelPowerKw(1200.0, 20.0, 1.0), 0.2)
    }

    // ------------------------------------------------------------------ health score

    private fun scan(stored: Int = 0, mil: Boolean = false) = DtcScan(
        stored = List(stored) { com.autopilot.obd.diagnostics.dtc.DtcParser.decodePair(0x03, 0x00 + it) },
        pending = emptyList(), permanent = emptyList(), milOn = mil, dtcCountFromStatus = null, scanTimeMs = 0, notes = emptyList(),
    )

    @Test
    fun healthSkipsPillarsWithoutData() {
        val r = HealthScore.evaluate(AnalysisSnapshot(), scan(), Readiness.Unavailable, null)
        assertEquals(1, r.judged)
        assertNull("one area is not a verdict on the car", r.score)
    }

    @Test
    fun healthPenalisesWeakBatteryAndCodes() {
        val snap = AnalysisSnapshot(derived = DerivedMetrics(crankingMinV = 9.2, chargingAvgV = 14.1))
        val r = HealthScore.evaluate(snap, scan(stored = 1, mil = true), Readiness.Unavailable, null)
        val battery = r.pillars.first { it.pillar == HealthPillar.ELECTRICAL }
        val faults = r.pillars.first { it.pillar == HealthPillar.FAULTS }
        assertEquals(55, battery.score)
        assertEquals(45, faults.score)
        assertTrue(r.score!! < 60)
    }

    @Test
    fun healthFlagsTrimDrift() {
        val snap = AnalysisSnapshot(derived = DerivedMetrics(trimIdleB1 = 14.0))
        val mix = HealthScore.evaluate(snap, null, Readiness.Unavailable, null).pillars.first { it.pillar == HealthPillar.MIXTURE }
        assertEquals(75, mix.score)
        assertTrue(mix.notes.first().contains("lean"))
    }

    // ------------------------------------------------------------------ DTC interpreter

    private fun frame(dtc: String, vararg values: Pair<Int, Double>) = FreezeFrameService.Frame(
        0, dtc, values.map { (pid, v) -> FreezeFrameService.FreezeFrameValue(pid, "", v, "", "", 0) }, 0,
    )

    @Test
    fun urgencyByFamily() {
        assertEquals(Urgency.STOP, DtcInterpreter.explain("P0217", null).urgency)
        assertEquals(Urgency.STOP, DtcInterpreter.explain("P0524", null).urgency)
        assertEquals(Urgency.SERVICE_SOON, DtcInterpreter.explain("P0303", null).urgency)
        assertEquals(Urgency.SAFE, DtcInterpreter.explain("P0420", null).urgency)
        assertEquals(Urgency.SAFE, DtcInterpreter.explain("P0455", null).urgency)
        assertEquals(3, DtcInterpreter.explain("P0171", null).likelyParts.size)
    }

    @Test
    fun freezeFrameNarrowsCauseAndEscalatesOverheat() {
        val idleLean = DtcInterpreter.explain("P0171", null, frame("P0171", 0x0C to 780.0, 0x0D to 0.0, 0x04 to 25.0))
        assertTrue(idleLean.hint!!.contains("vacuum leak"))
        val loadLean = DtcInterpreter.explain("P0171", null, frame("P0171", 0x0C to 3200.0, 0x0D to 80.0, 0x04 to 85.0))
        assertTrue(loadLean.hint!!.contains("fuel delivery"))
        val hot = DtcInterpreter.explain("P0420", null, frame("P0420", 0x05 to 118.0))
        assertEquals(Urgency.STOP, hot.urgency)
        // A freeze frame belonging to another code is ignored.
        assertNull(DtcInterpreter.explain("P0420", null, frame("P0171", 0x05 to 118.0)).context)
    }

    // ------------------------------------------------------------------ adapter benchmark

    @Test
    fun cloneDetection() {
        assertEquals(1.5, AdapterBenchmark.parseVersion("ELM327 v1.5")!!, 0.0)
        assertEquals(true, AdapterBenchmark.verdict(1.5, null, emptyList()).second)
        val probes = listOf(
            AdapterBenchmark.Probe("ATPPS", "1.1", true),
            AdapterBenchmark.Probe("ATCSM1", "1.4", false),
            AdapterBenchmark.Probe("ATAMC", "2.0", false),
        )
        assertEquals(true, AdapterBenchmark.verdict(2.1, null, probes).second)
        // v1.3 genuinely lacks the 1.4/2.0 commands: not a clone by these checks.
        assertEquals(false, AdapterBenchmark.verdict(1.3, null, probes).second)
        assertEquals(false, AdapterBenchmark.verdict(null, "STN2120 r5.1", probes).second)
    }

    // ------------------------------------------------------------------ coach

    private val swift = VehicleSpecs(
        fuel = FuelKind.PETROL, displacementCc = 1197, aspiration = Aspiration.NATURAL, transmission = Transmission.MANUAL,
        torqueRpmLow = 4400, redlineRpm = 6000, curbWeightKg = 900,
    )

    private fun DrivingCoach.feed(t: Long, rpm: Double, speed: Double, load: Double = 30.0, coolant: Double = 90.0, throttle: Double? = null) {
        onSample(Sample(0x05, t, coolant))
        onSample(Sample(0x04, t, load))
        throttle?.let { onSample(Sample(0x11, t, it)) }
        onSample(Sample(0x0D, t, speed))
        onSample(Sample(0x0C, t, rpm))
    }

    @Test
    fun coldRevsNeedHoldTimeAndRespectCooldown() {
        val c = DrivingCoach(swift)
        // 0.45 × 6000 = 2700 rpm limit while coolant < 70 °C.
        c.feed(0, 3200.0, 30.0, coolant = 40.0)
        c.feed(1_000, 3200.0, 32.0, coolant = 40.0)
        assertEquals(null, c.state().counts[CoachEventType.COLD_REVS])
        c.feed(2_000, 3200.0, 34.0, coolant = 40.0)
        assertEquals(1, c.state().counts[CoachEventType.COLD_REVS])
        c.feed(3_000, 3200.0, 36.0, coolant = 40.0)
        assertEquals(1, c.state().counts[CoachEventType.COLD_REVS])
    }

    @Test
    fun luggingOnlyOnManuals() {
        val c = DrivingCoach(swift) // lugging below 1800 rpm
        for (i in 0..6) c.feed(i * 500L, 1400.0, 40.0, load = 85.0)
        assertEquals(1, c.state().counts[CoachEventType.LUGGING])

        val auto = DrivingCoach(swift.copy(transmission = Transmission.TORQUE_CONVERTER))
        for (i in 0..6) auto.feed(i * 500L, 1400.0, 40.0, load = 85.0)
        assertNull(auto.state().counts[CoachEventType.LUGGING])
    }

    @Test
    fun idleWasteAfter45Seconds() {
        val c = DrivingCoach(swift)
        for (i in 0..60) c.feed(i * 1_000L, 800.0, 0.0)
        val s = c.state()
        assertEquals(1, s.counts[CoachEventType.IDLE_WASTE])
        assertTrue(s.idleSeconds >= 59)
        // ~15 s past the limit at ~0.6 L/h ≈ 2.5 mL.
        assertTrue("waste ${s.idleWaste}", s.idleWaste in 0.001..0.01)
    }

    @Test
    fun throttleSpikeUsesPedalTravelNotRawPosition() {
        val c = DrivingCoach(swift)
        c.feed(0, 1500.0, 30.0, throttle = 15.0) // closed throttle reads 15%
        c.feed(400, 1600.0, 30.0, throttle = 60.0)
        assertEquals(1, c.state().counts[CoachEventType.THROTTLE_SPIKE])
    }

    // ------------------------------------------------------------------ trips

    @Test
    fun tripStartsAndEndsAndBuildsReport() {
        val log = TripLogger()
        assertNull(log.update(0, 0.0, 0.0, DerivedMetrics()))
        assertTrue(log.update(1_000, 900.0, 0.0, DerivedMetrics(distanceKm = 10.0, fuelUsedL = 1.0, fuelDistanceKm = 10.0)) is TripLogger.Change.Started)
        assertNull(log.update(600_000, 2000.0, 60.0, DerivedMetrics(distanceKm = 15.0, fuelUsedL = 1.3, fuelDistanceKm = 15.0)))
        assertNull(log.update(620_000, null, null, DerivedMetrics(distanceKm = 15.0, fuelUsedL = 1.3, fuelDistanceKm = 15.0)))
        val ended = log.update(640_000, null, null, DerivedMetrics(distanceKm = 15.0, fuelUsedL = 1.3, fuelDistanceKm = 15.0)) as TripLogger.Change.Ended

        val trip = TripReport.build(ended, DrivingCoach(swift).state(), swift.copy(ratedCombinedKmpl = 20.0, fuelPricePerUnit = 100.0), 1, "Swift", "LIVE", 90)!!
        assertEquals(5.0, trip.distanceKm, 0.001)
        assertEquals(0.3, trip.fuelUsed!!, 0.001)
        assertEquals(16.67, trip.economy!!, 0.01)
        assertEquals(83.3, trip.efficiencyPct!!, 0.1)
        assertEquals(30.0, trip.cost!!, 0.01)
        assertEquals(60.0, trip.maxSpeedKph!!, 0.0)
    }

    @Test
    fun shortEngineRunsAreNotSaved() {
        val log = TripLogger()
        log.update(0, 900.0, 0.0, DerivedMetrics())
        val ended = log.finish(DerivedMetrics(distanceKm = 0.05))!!
        assertNull(TripReport.build(ended, DrivingCoach(swift).state(), swift, 1, "x", "LIVE", null))
    }

    // ------------------------------------------------------------------ used-car check, poll tiers

    @Test
    fun usedCarFlagsRecentClear() {
        val step = UsedCarInspection.history(scan(), Readiness.Unavailable, kmSinceClear = 40.0, warmupsSinceClear = 3.0, kmWithMil = 0.0)
        assertFalse(step.checks.first().passed!!)
        assertTrue(UsedCarInspection.summary(listOf(step)).contains("red flag"))
    }

    @Test
    fun voltagePolledFastAroundEngineStart() {
        assertEquals(250L, PollTiers.intervalMs(0x42, rpm = 0.0, engineStartedAtMs = null, now = 0, pinned = false))
        assertEquals(250L, PollTiers.intervalMs(0x42, rpm = 900.0, engineStartedAtMs = 0, now = 10_000, pinned = false))
        assertEquals(2_000L, PollTiers.intervalMs(0x42, rpm = 900.0, engineStartedAtMs = 0, now = 60_000, pinned = false))
        assertEquals(200L, PollTiers.intervalMs(0x0C, null, null, 0, false))
        assertEquals(10_000L, PollTiers.intervalMs(0x05, null, null, 0, false))
        assertEquals(500L, PollTiers.intervalMs(0x05, null, null, 0, pinned = true))
        assertNotNull(PollTiers.tierOf(0x99))
    }
}

class CoachPlausibilityTest {
    @Test
    fun impossibleDecelerationIsIgnored() {
        val c = DrivingCoach(VehicleSpecs(fuel = FuelKind.PETROL, displacementCc = 1200))
        // 86 → 14 km/h in one second = 20 m/s²: a data glitch, not braking.
        c.onSample(Sample(0x0C, 0, 2000.0)); c.onSample(Sample(0x0D, 0, 86.0))
        c.onSample(Sample(0x0C, 1_000, 900.0)); c.onSample(Sample(0x0D, 1_000, 14.0))
        assertNull(c.state().counts[CoachEventType.HARSH_BRAKE])
        // 60 → 42 km/h in one second = 5 m/s²: a real hard stop.
        c.onSample(Sample(0x0D, 5_000, 60.0)); c.onSample(Sample(0x0D, 6_000, 42.0))
        assertEquals(1, c.state().counts[CoachEventType.HARSH_BRAKE])
    }
}
