package com.autopilot.obd.analysis

import com.autopilot.obd.vehicle.specs.VehicleSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceTest {

    @Test
    fun powerFromEcuTorque() {
        // 50% of 300 Nm reference minus 5% friction = 135 Nm at 3000 rpm = 42.4 kW
        val r = PowerMath.fromTorquePids(50.0, 300.0, 5.0, 3000.0)!!
        assertEquals(135.0, r.nm!!, 0.01)
        assertEquals(42.41, r.kw, 0.01)
        assertNull(PowerMath.fromTorquePids(50.0, 300.0, null, 200.0)) // not running
    }

    @Test
    fun powerFromFuelFlow() {
        // 20 L/h petrol = 14.9 kg/h ÷ 250 g/kWh = 59.6 kW
        assertEquals(59.6, PowerMath.fromFuel(20.0, FuelKind.PETROL, 5000.0)!!.kw, 0.01)
        assertEquals(80.0, PowerMath.kwToHp(59.66), 0.1)
    }

    @Test
    fun stoichiometricRatios() {
        assertEquals(14.7, AfrMath.stoich(FuelKind.PETROL), 1e-9)
        assertEquals(14.5, AfrMath.stoich(FuelKind.DIESEL), 1e-9)
        assertEquals(14.10, AfrMath.stoich(FuelKind.PETROL, 10.0), 0.01) // E10 by volume is 10.5% by mass
    }

    @Test
    fun gearEstimatorNumbersGearsFromLowest() {
        val g = GearEstimator()
        // Drive steadily in 2nd (100 rpm per km/h) then 3rd (60 rpm per km/h).
        repeat(15) { g.update(3000.0 + it, 30.0) }
        repeat(15) { g.update(2400.0 + it, 40.0) }
        assertEquals(2, g.ratios().size)
        assertEquals(1, g.update(3000.0, 30.0)) // highest ratio is numbered 1 (lowest gear seen)
        assertEquals(2, g.update(2400.0, 40.0))
        assertNull(g.update(800.0, 0.0)) // standing still
    }

    @Test
    fun zeroToHundredInterpolatesCrossing() {
        val t = PerformanceTimer()
        var ts = 0L
        t.update(ts, 0.0)
        // 10 km/h per second → 0-100 in exactly 10 s, sampled every 300 ms.
        while (ts < 12_000) { ts += 300; t.update(ts, ts / 100.0) }
        val r = t.results
        assertEquals(10.0, r.zeroTo100!!, 0.1)
        assertEquals(6.0, r.zeroTo60!!, 0.1)
        assertEquals(4.0, r.sixtyTo100!!, 0.05)
        assertEquals(1, r.runs)
    }

    @Test
    fun liftingOffCancelsRun() {
        val t = PerformanceTimer()
        t.update(0, 0.0)
        t.update(1000, 20.0); t.update(2000, 40.0); t.update(3000, 30.0) // lifted
        t.update(4000, 70.0); t.update(5000, 110.0)
        assertNull(t.results.zeroTo100)
    }

    @Test
    fun firmStopRecordsDistanceButGentleDoesNot() {
        val firm = PerformanceTimer()
        var ts = 0L; var v = 105.0
        firm.update(ts, v)
        while (v > 0) { ts += 250; v = (v - 9.0 * 0.25 * 3.6).coerceAtLeast(0.0); firm.update(ts, v) } // 9 m/s²
        val d = firm.results.brake100Distance
        assertNotNull(d)
        assertEquals(100 / 3.6 * (100 / 3.6) / 18.0, d!!, 5.0) // ≈ 43 m

        val gentle = PerformanceTimer()
        ts = 0; v = 65.0
        gentle.update(ts, v)
        while (v > 0) { ts += 250; v = (v - 1.5 * 0.25 * 3.6).coerceAtLeast(0.0); gentle.update(ts, v) }
        assertNull(gentle.results.brake60Distance)
    }

    @Test
    fun newInsightsAreWellFormed() {
        val ctx = VehicleContext(fuel = FuelKind.PETROL, engineRunning = true, coolantC = 90.0, idling = true)
        val d = DerivedMetrics(
            powerKw = 12.0, torqueNm = 60.0, powerSource = "ECU torque report", peakPowerKw = 70.0, peakPowerRpm = 6000.0, peakTorqueNm = 140.0,
            lambda = 1.0, afr = 14.7, gear = 3, gearRatios = listOf(110.0, 65.0, 45.0), fuelUsedL = 2.0, distanceKm = 25.0,
            performance = PerformanceTimer.Results(zeroTo60 = 5.1, zeroTo100 = 12.4, brake100Distance = 48.0),
        )
        val a = AnalysisSnapshot(context = ctx, derived = d, stats = emptyMap())
        val specs = VehicleSpecs(fuel = FuelKind.PETROL, maxPowerHp = 100.0, maxPowerRpm = 6000, maxTorqueNm = 145.0, curbWeightKg = 1000, fuelPricePerUnit = 100.0)
        val all = with(MetricKnowledge) {
            listOf(powerNow(a, specs), peakPower(a, specs), torque(a, specs, true), torque(a, specs, false), lambdaNow(a), afr(a), gear(a, specs), tripCost(a, specs)) +
                listOf("0-60", "0-100", "60-100", "80-120", "100-0", "60-0", "quarter").map { timer(a, specs, it) }
        }
        all.forEach { m ->
            assertTrue(m.id, m.why.isNotBlank() && m.how.isNotBlank() && m.verdict.isNotBlank())
            m.range?.let { assertTrue(m.id, it.displayMax > it.displayMin) }
        }
        assertTrue(all.none { it.level.isAlert })
        assertEquals(200.0, MetricKnowledge.tripCost(a, specs).value!!, 1e-9)
        // 1100 kg / 100 hp → about 11.3 s expected 0-100
        assertEquals(11.25, MetricKnowledge.expectedZeroTo100(specs)!!, 0.01)
        assertEquals(Level.NORMAL, MetricKnowledge.lambdaNow(a).level)
        assertEquals(Level.HIGH_ALERT, MetricKnowledge.lambdaNow(a.copy(derived = d.copy(lambda = 1.15))).level)
        // Under load enrichment is not judged.
        assertEquals(Level.INFO, MetricKnowledge.lambdaNow(a.copy(context = ctx.copy(idling = false), derived = d.copy(lambda = 0.85))).level)
    }
}
