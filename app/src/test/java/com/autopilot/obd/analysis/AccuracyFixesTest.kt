package com.autopilot.obd.analysis

import com.autopilot.obd.coaching.CoachEventType
import com.autopilot.obd.coaching.DrivingCoach
import com.autopilot.obd.coaching.TripLogger
import com.autopilot.obd.coaching.TripReport
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test per calculation fault found in the accuracy audit (numbers refer to BUGS.md). */
class AccuracyFixesTest {

    /** Feeds each PID at its own interval, the way a slow adapter delivers them. */
    private fun LiveAnalyzer.poll(fromS: Int, seconds: Int, every: Map<Int, Int>, value: (Int, Int) -> Double?): Int {
        for (t in fromS until fromS + seconds) for ((pid, step) in every) if (t % step == 0) value(pid, t)?.let { ingest(Sample(pid, t * 1000L + 1, it)) }
        return fromS + seconds
    }

    private val cruise: (Int, Int) -> Double? = { pid, _ ->
        mapOf(0x0C to 2000.0, 0x0D to 60.0, 0x0B to 45.0, 0x0F to 30.0, 0x10 to 8.0, 0x11 to 25.0, 0x05 to 90.0)[pid]
    }

    // ---------------------------------------------------------------- mileage

    @Test fun economyDoesNotDependOnPollingSpeed() { // B33
        fun economy(mapS: Int, iatS: Int): Double {
            val a = LiveAnalyzer(FuelKind.PETROL, 1.2)
            a.poll(0, 600, mapOf(0x0C to 1, 0x0D to 1, 0x0B to mapS, 0x0F to iatS), cruise)
            return a.snapshot().derived.avgKmPerL!!
        }
        val fast = economy(1, 10)
        assertEquals(fast, economy(4, 50), fast * 0.02)
        assertEquals(fast, economy(6, 60), fast * 0.02)
        assertEquals(fast, economy(10, 60), fast * 0.02)
    }

    @Test fun economyUsesOnlyKilometresWithFuelData() { // B34
        val a = LiveAnalyzer(FuelKind.PETROL, null)
        val pids = mapOf(0x0C to 1, 0x0D to 1, 0x0B to 1, 0x0F to 10)
        val t = a.poll(0, 1500, pids, cruise)
        assertNull(a.snapshot().derived.avgKmPerL)
        a.configure(FuelKind.PETROL, 1.2)
        a.poll(t, 300, pids, cruise)
        val ref = LiveAnalyzer(FuelKind.PETROL, 1.2).also { it.poll(0, 600, pids, cruise) }.snapshot().derived.avgKmPerL!!
        assertEquals(ref, a.snapshot().derived.avgKmPerL!!, ref * 0.02)
    }

    private fun overrun(status: Double?, throttle: Double): LiveAnalyzer = LiveAnalyzer(FuelKind.PETROL, 1.2).also { a ->
        val every = mapOf(0x0C to 1, 0x0D to 1, 0x10 to 1, 0x11 to 1, 0x03 to 1)
        val t = a.poll(0, 20, every) { p, _ -> mapOf(0x0C to 800.0, 0x0D to 0.0, 0x10 to 2.0, 0x11 to 14.0, 0x03 to status?.let { 2.0 })[p] }
        a.poll(t, 20, every) { p, _ -> mapOf(0x0C to 2200.0, 0x0D to 50.0, 0x10 to 5.0, 0x11 to throttle, 0x03 to status)[p] }
    }

    @Test fun overrunFuelCutCountsAsZeroFuel() { // B1
        assertEquals(0.0, overrun(4.0, 14.0).snapshot().derived.fuelRateLph!!, 1e-9)
        assertEquals(0.0, overrun(null, 14.0).snapshot().derived.fuelRateLph!!, 1e-9)
        assertTrue("closed loop means fuel flows", overrun(2.0, 14.0).snapshot().derived.fuelRateLph!! > 0)
        assertTrue("open loop with the pedal down is enrichment", overrun(4.0, 80.0).snapshot().derived.fuelRateLph!! > 0)
    }

    @Test fun ethanolBlendBurnsMoreLitres() { // B2
        assertEquals(13.49, FuelMath.stoichAfr(FuelKind.PETROL, 20.0), 0.02)
        val e0 = FuelMath.fromAir(10.0, FuelKind.PETROL)
        val e20 = FuelMath.fromAir(10.0, FuelKind.PETROL, ethanolPct = 20.0)
        assertEquals(1.076, e20 / e0, 0.01)
        // The engine's own correction for the blend must not be added on top of it.
        assertEquals(e20, FuelMath.fromAir(10.0, FuelKind.PETROL, trimPct = 8.0, ethanolPct = 20.0), e20 * 0.01)
        assertEquals("diesel has no ethanol", FuelMath.fromAir(10.0, FuelKind.DIESEL), FuelMath.fromAir(10.0, FuelKind.DIESEL, ethanolPct = 0.0), 1e-9)
    }

    @Test fun fullThrottleEnrichmentIsCounted() { // B3
        assertEquals(FuelMath.fromAir(80.0, FuelKind.PETROL) / 0.85, FuelMath.fromAir(80.0, FuelKind.PETROL, lambda = 0.85), 1e-9)
    }

    @Test fun ecuFuelMassIsPreferredOverAirflow() { // B4
        val f = FuelMath.flow(FuelKind.DIESEL, null, 50.0, null, null, null, null, 0.0, mass9D = 1.0)!!
        assertEquals(FuelMath.Method.ECU_MASS, f.method)
        assertEquals(3600.0 / 832.0, f.perHour, 1e-9)
    }

    @Test fun unknownFuelGivesNoGuess() { // B35
        assertNull(FuelMath.method(FuelKind.UNKNOWN, has5E = false, hasMaf = true, hasMap = true, displacementCc = 1200))
        val a = LiveAnalyzer().also { it.poll(0, 120, mapOf(0x0C to 1, 0x0D to 1, 0x10 to 1), cruise) }
        assertNull(a.snapshot().derived.fuelRateLph)
        assertNull(a.snapshot().derived.co2Kg)
        assertNull(PowerMath.fromFuel(10.0, FuelKind.UNKNOWN, 3000.0))
    }

    @Test fun gasPowerUsesKilograms() { // B36
        assertEquals(5.0 * 1000 / 230, PowerMath.fromFuel(5.0, FuelKind.CNG, 3000.0)!!.kw, 0.01)
        assertEquals(FuelKind.LPG, FuelKind.fromPid51(5))
        assertEquals(FuelKind.CNG, FuelKind.fromPid51(6))
        assertEquals(FuelKind.LPG, FuelKind.parse("LPG"))
    }

    @Test fun kilogramsAndLitresAreNeverAdded() { // B60
        val a = LiveAnalyzer(FuelKind.PETROL)
        val t = a.poll(0, 300, mapOf(0x0C to 1, 0x0D to 1, 0x10 to 1), cruise)
        a.configure(FuelKind.CNG, null)
        assertNull(a.snapshot().derived.fuelUsedL)
        a.poll(t, 60, mapOf(0x0C to 1, 0x0D to 1, 0x10 to 1), cruise)
        assertTrue(a.snapshot().derived.fuelUsedL!! < 0.05)
        assertTrue(FuelKind.isBiFuelCode(11))
        assertFalse(FuelKind.isBiFuelCode(1))
    }

    @Test fun quarterMileExpectationIsPlausible() { // B41
        val specs = VehicleSpecs(maxPowerHp = 100.0, curbWeightKg = 1000)
        val z = MetricKnowledge.expectedZeroTo100(specs)!!
        val text = MetricKnowledge.timer(AnalysisSnapshot(), specs, "quarter").facts.first { it.first.startsWith("Expected") }.second
        assertEquals(10.3 + 0.67 * z, text.substringBefore(' ').toDouble(), 0.06)
    }

    // ---------------------------------------------------------------- readings

    @Test fun ecuTorqueNeverFallsBackToTheFuelEstimate() { // B37
        val a = LiveAnalyzer(FuelKind.PETROL)
        a.poll(0, 30, mapOf(0x0C to 1, 0x0D to 1, 0x10 to 1, 0x62 to 5, 0x63 to 25)) { p, t -> if (p == 0x62) 40.0 else if (p == 0x63) 150.0 else cruise(p, t) }
        assertTrue(a.snapshot().derived.powerSource!!.contains("torque", ignoreCase = true))
        a.poll(30, 9, mapOf(0x0C to 1, 0x0D to 1, 0x10 to 1), cruise)
        assertNull("old torque is dropped, not replaced by an estimate", a.snapshot().derived.powerKw)
    }

    @Test fun commandedMixtureIsNotShownAsMeasured() { // B38
        val a = LiveAnalyzer(FuelKind.PETROL)
        a.poll(0, 12, mapOf(0x0C to 1, 0x44 to 1)) { p, _ -> if (p == 0x44) 1.0 else 800.0 }
        assertTrue(a.snapshot().derived.lambdaSource!!.startsWith(LiveAnalyzer.COMMANDED))
        assertEquals("Commanded λ", MetricKnowledge.lambdaNow(a.snapshot()).title)
        a.poll(12, 2, mapOf(0x24 to 1)) { _, _ -> 0.98 }
        a.poll(14, 30, mapOf(0x0C to 1, 0x44 to 1)) { p, _ -> if (p == 0x44) 1.0 else 800.0 }
        assertNull("a silent sensor is not replaced by the target", a.snapshot().derived.lambda)
    }

    @Test fun startingDipIsNotRestingVoltage() { // B39
        val a = LiveAnalyzer(FuelKind.PETROL)
        val p = mapOf(0x0C to 1, 0x42 to 1)
        a.poll(0, 20, p) { pid, _ -> if (pid == 0x0C) 0.0 else 12.6 }
        a.poll(20, 2, p) { pid, _ -> if (pid == 0x0C) 0.0 else 9.8 }
        a.poll(22, 30, p) { pid, _ -> if (pid == 0x0C) 900.0 else 14.2 }
        assertEquals(12.6, a.snapshot().derived.restingV!!, 0.01)
    }

    @Test fun voltageWithoutEngineSpeedIsNotResting() { // B39
        val a = LiveAnalyzer(FuelKind.PETROL)
        a.poll(0, 60, mapOf(0x42 to 1)) { _, _ -> 14.2 }
        assertNull(a.snapshot().derived.restingV)
    }

    @Test fun revvingWhileParkedIsNotIdling() { // B40
        val a = LiveAnalyzer(FuelKind.PETROL)
        val p = mapOf(0x0C to 1, 0x0D to 1, 0x11 to 1, 0x05 to 5)
        a.poll(0, 60, p) { pid, _ -> mapOf(0x0C to 780.0, 0x0D to 0.0, 0x11 to 14.0, 0x05 to 90.0)[pid] }
        assertTrue(a.snapshot().context.idling)
        a.poll(60, 20, p) { pid, _ -> mapOf(0x0C to 3000.0, 0x0D to 0.0, 0x11 to 30.0, 0x05 to 90.0)[pid] }
        assertFalse(a.snapshot().context.idling)
        assertNull("revving must not be judged as a rough idle", a.snapshot().derived.idleRpmMean)
    }

    @Test fun particulateFilterTemperatureUsesItsSupportByte() { // B43
        val bytes = intArrayOf(0x03, 0x10, 0x68, 0x0F, 0xA0, 0, 0, 0, 0)
        assertEquals(380.0, PidRegistry.find(0x7C)!!.decoder(bytes)!!, 0.01)
        assertEquals(360.0, PidRegistry.children(0x7C).first().decoder(bytes)!!, 0.01)
        assertNull(PidRegistry.find(0x7C)!!.decoder(intArrayOf(0x00, 0x10, 0x68, 0, 0)))
    }

    @Test fun unfittedSensorsGiveNothing() { // B45
        assertNull("no result yet", PidRegistry.find(0x83)!!.decoder(intArrayOf(0x11, 0xFF, 0xFF, 0, 0)))
        assertEquals(100.0, PidRegistry.find(0x83)!!.decoder(intArrayOf(0x01, 0, 100, 0, 0))!!, 0.0)
        assertNull(PidRegistry.find(0x9B)!!.decoder(intArrayOf(0, 0, 0, 0)))
        assertNull(PidRegistry.find(0x85)!!.decoder(IntArray(10)))
    }

    // ---------------------------------------------------------------- judgements

    private fun voltage(charging: (Int) -> Double, seconds: Int = 180, every: Int = 1) = LiveAnalyzer(FuelKind.PETROL).also { a ->
        a.poll(0, seconds, mapOf(0x0C to 1, 0x0D to 1, 0x05 to 5, 0x42 to every)) { p, t -> mapOf(0x0C to 1800.0, 0x0D to 60.0, 0x05 to 90.0, 0x42 to charging(t))[p] }
    }.snapshot()

    @Test fun smartAlternatorIsNotAFault() { // B7, B10
        val smart = voltage({ if (it < 60) 14.4 else 12.5 })
        assertTrue(smart.activeFindings.none { it.id == "charging" })
        assertEquals(100, HealthScore.evaluate(smart, null, com.autopilot.obd.diagnostics.dtc.Readiness.Unavailable, null).pillars.first { it.pillar == HealthPillar.ELECTRICAL }.score)
        assertTrue("a dead alternator is still found", voltage({ 12.2 }).activeFindings.any { it.id == "charging" })
        assertTrue("also at 10 s polling", voltage({ 12.2 }, every = 10).activeFindings.any { it.id == "charging" })
        assertTrue(voltage({ 15.6 }).activeFindings.any { it.id == "charging" })
    }

    @Test fun weakAlternatorIsChargedOnce() { // B47
        val r = HealthScore.evaluate(voltage({ 12.2 }), null, com.autopilot.obd.diagnostics.dtc.Readiness.Unavailable, null)
        assertEquals(60, r.pillars.first { it.pillar == HealthPillar.ELECTRICAL }.score)
    }

    @Test fun oneFailingAreaIsNotHiddenByTheOthers() {
        val r = HealthScore.evaluate(voltage({ 10.4 }), null, com.autopilot.obd.diagnostics.dtc.Readiness.Unavailable, null)
        assertEquals(40, r.pillars.first { it.pillar == HealthPillar.ELECTRICAL }.score)
        assertEquals(50, r.score)
    }

    @Test fun stuckThermostatIsFoundOnSlowAdapters() { // B50
        val a = LiveAnalyzer(FuelKind.PETROL)
        for (s in 0..1_500) {
            val t = s * 1_000L
            a.ingest(Sample(0x0C, t, 2000.0)); a.ingest(Sample(0x0D, t, 60.0))
            if (s % 12 == 0) a.ingest(Sample(0x05, t, 62.0))
        }
        assertTrue(a.snapshot().findings.map { it.id }.toString(), a.snapshot().findings.any { it.id == "thermostat" })
    }

    @Test fun faultCodesShowOnTheSystemCards() {
        fun code(a: Int, b: Int) = com.autopilot.obd.diagnostics.dtc.DtcParser.decodePair(a, b)
        val ok = listOf(SystemArea.ENGINE, SystemArea.COOLING, SystemArea.ELECTRICAL, SystemArea.FUEL).map { SystemStatus(it, SystemHealth.OK, "") }
        val scan = com.autopilot.obd.diagnostics.dtc.DtcScan(listOf(code(0x03, 0x03)), listOf(code(0x05, 0x62)), emptyList(), true, 1, 0, emptyList())
        val shown = CodeAreas.apply(ok, scan).associateBy { it.area }
        assertEquals(SystemHealth.ATTENTION, shown.getValue(SystemArea.ENGINE).health)
        assertTrue("P0303" in shown.getValue(SystemArea.ENGINE).summary)
        assertEquals(SystemHealth.WATCH, shown.getValue(SystemArea.ELECTRICAL).health)
        assertEquals(SystemHealth.OK, shown.getValue(SystemArea.COOLING).health)
        assertEquals(ok, CodeAreas.apply(ok, null))
    }

    @Test fun stuckOxygenSensorIsFoundAtRealPollingSpeed() { // B44
        fun at(every: Int, v: (Int) -> Double) = LiveAnalyzer(FuelKind.PETROL).also { a ->
            a.poll(0, 600, mapOf(0x0C to 1, 0x0D to 1, 0x05 to 5, 0x14 to every)) { p, t -> mapOf(0x0C to 2000.0, 0x0D to 60.0, 0x05 to 90.0, 0x14 to v(t))[p] }
        }.snapshot()
        assertTrue(at(5) { 0.45 }.findings.any { it.id == "o2_stuck" })
        assertTrue(at(5) { if (it % 2 == 0) 0.1 else 0.8 }.findings.none { it.id == "o2_stuck" })
        assertNull("two samples prove nothing", at(40) { 0.45 }.derived.o2UpstreamSpanV)
    }

    @Test fun normalCarsAreNotFlagged() { // B48
        val diesel = VehicleContext(fuel = FuelKind.DIESEL, engineRunning = true, idling = true, coolantC = 90.0, baroKpa = 70.0)
        assertEquals(Level.NORMAL, PidKnowledge.evaluate(0x0B, 69.0, diesel))
        assertEquals(Level.NORMAL, PidKnowledge.evaluate(0x33, 60.0, diesel))
        val hybrid = VehicleContext(fuel = FuelKind.HYBRID, engineRunning = true, coolantC = 90.0)
        assertFalse(PidKnowledge.evaluate(0x0C, 0.0, hybrid).isAlert)
        assertFalse(PidKnowledge.evaluate(0x5B, 30.0, hybrid).isAlert)
        assertFalse("EGR closed", PidKnowledge.evaluate(0x2D, 99.0, diesel).isAlert)
        assertTrue("EGR commanded", PidKnowledge.evaluate(0x2D, 60.0, diesel.copy(egrCommandPct = 30.0)).isAlert)
        assertFalse("cold catalyst", PidKnowledge.evaluate(0x3C, 120.0, hybrid).isAlert)
    }

    // ---------------------------------------------------------------- coach and trips

    private fun stop(stepMs: Long): Double {
        val c = DrivingCoach(VehicleSpecs(fuel = FuelKind.PETROL, curbWeightKg = 1000))
        var t = 1L
        while (t < 8_000) {
            val v = if (t < 3_000) 60.0 else (60.0 - (t - 3_000) / 1000.0 * 5.0 * 3.6).coerceAtLeast(0.0)
            c.onSample(Sample(0x0D, t, v)); t += stepMs
        }
        return c.state().brakingWaste * 1000
    }

    @Test fun brakingWasteIsCountedOnce() { // B54
        val all = listOf(200L, 500L, 1000L).map { stop(it) }
        // ½·1075 kg·(16.7 m/s)² is 149 kJ, or about 19 mL of petrol at 25% efficiency.
        all.forEach { assertTrue("$all", it in 14.0..20.0) }
    }

    @Test fun coachReadsThePedalNotThePlate() { // B5
        val c = DrivingCoach(VehicleSpecs(fuel = FuelKind.DIESEL))
        c.onSample(Sample(0x0D, 1, 40.0))
        c.onSample(Sample(0x11, 100, 10.0)); c.onSample(Sample(0x11, 500, 90.0))
        assertNull(c.state().counts[CoachEventType.THROTTLE_SPIKE])
        c.onSample(Sample(0x49, 600, 15.0)); c.onSample(Sample(0x49, 1000, 70.0))
        assertEquals(1, c.state().counts[CoachEventType.THROTTLE_SPIKE])
    }

    @Test fun coachAndAnalysisAgreeOnHardStops() { // B61
        val a = LiveAnalyzer(FuelKind.PETROL); val c = DrivingCoach(VehicleSpecs(fuel = FuelKind.PETROL))
        for (stop in 0..3) for (i in 0..40) {
            val t = stop * 20_000L + i * 500L + 1
            val v = if (i < 20) 60.0 else (60.0 - (i - 20) * 0.5 * 3.8 * 3.6).coerceAtLeast(0.0)
            Sample(0x0C, t, 1500.0).let { a.ingest(it); c.onSample(it) }
            Sample(0x0D, t, v).let { a.ingest(it); c.onSample(it) }
        }
        assertEquals(4, c.state().counts[CoachEventType.HARSH_BRAKE])
        assertEquals(4, a.snapshot().derived.harshBrakes)
    }

    @Test fun startStopKeepsOneTrip() { // B55
        val log = TripLogger()
        assertTrue(log.update(0, 900.0, 0.0, DerivedMetrics()) is TripLogger.Change.Started)
        for (t in 1_000L..120_000L step 2_000) assertNull("red light", log.update(t, 0.0, 0.0, DerivedMetrics()))
        assertNull(log.update(122_000, 900.0, 10.0, DerivedMetrics()))
        for (t in 124_000L..150_000L step 2_000) assertNull(log.update(t, null, null, DerivedMetrics()))
        assertTrue("ignition off", log.update(160_000, null, null, DerivedMetrics()) is TripLogger.Change.Ended)
    }

    @Test fun partlyMeasuredTripHidesLitresAndCost() { // B34
        val log = TripLogger()
        log.update(0, 900.0, 0.0, DerivedMetrics())
        val end = log.finish(DerivedMetrics(distanceKm = 30.0, fuelUsedL = 0.3, fuelDistanceKm = 5.0))!!.copy(endedAtMs = 1_800_000)
        val trip = TripReport.build(end, DrivingCoach().state(), VehicleSpecs(fuel = FuelKind.PETROL, fuelPricePerUnit = 100.0), 1, "x", "LIVE", null)
        assertNotNull(trip)
        assertNull(trip!!.fuelUsed)
        assertNull(trip.cost)
        assertEquals(16.7, trip.economy!!, 0.1)
    }
}
