package com.autopilot.obd.analysis

import com.autopilot.obd.vehicle.specs.VehicleSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricKnowledgeTest {

    private val warmPetrol = VehicleContext(fuel = FuelKind.PETROL, engineRunning = true, coolantC = 90.0, idling = true)
    private fun snap(d: DerivedMetrics, ctx: VehicleContext = warmPetrol, stats: Map<Int, PidStats> = emptyMap()) =
        AnalysisSnapshot(context = ctx, derived = d, stats = stats)

    @Test
    fun idleRpmBandsDependOnWarmth() {
        val warmHigh = MetricKnowledge.idleRpm(snap(DerivedMetrics(idleRpmMean = 1100.0)), null)
        assertEquals(Level.HIGH_WATCH, warmHigh.level)
        assertNotNull(warmHigh.advice)
        // The same 1100 rpm on a cold engine is a normal fast idle.
        val cold = MetricKnowledge.idleRpm(snap(DerivedMetrics(idleRpmMean = 1100.0), warmPetrol.copy(coolantC = 35.0)), null)
        assertEquals(Level.NORMAL, cold.level)
        assertTrue(cold.why.contains("warming"))
        assertNull(cold.advice)
        assertEquals(Level.NORMAL, MetricKnowledge.idleRpm(snap(DerivedMetrics(idleRpmMean = 780.0)), null).level)
        assertEquals(Level.UNKNOWN, MetricKnowledge.idleRpm(snap(DerivedMetrics()), null).level)
    }

    @Test
    fun maxRpmUsesSpecRedline() {
        val d = DerivedMetrics(maxRpm = 5200.0)
        assertEquals(Level.NORMAL, MetricKnowledge.maxRpm(snap(d), null).level) // generic 6500 redline: 80%
        val low = VehicleSpecs(fuel = FuelKind.PETROL, redlineRpm = 6000)
        assertEquals(Level.HIGH_WATCH, MetricKnowledge.maxRpm(snap(d), low).level)
        assertEquals(Level.HIGH_ALERT, MetricKnowledge.maxRpm(snap(DerivedMetrics(maxRpm = 6100.0)), low).level)
    }

    @Test
    fun fuelTrimSignTellsLeanFromRich() {
        val lean = MetricKnowledge.fuelTrim(snap(DerivedMetrics()), "Idle", 14.0, idle = true)
        assertEquals(Level.HIGH_WATCH, lean.level)
        assertTrue(lean.why.contains("vacuum leak"))
        val rich = MetricKnowledge.fuelTrim(snap(DerivedMetrics()), "Cruise", -24.0, idle = false)
        assertEquals(Level.LOW_ALERT, rich.level)
        assertEquals(Level.NORMAL, MetricKnowledge.fuelTrim(snap(DerivedMetrics()), "Idle", 3.0, idle = true).level)
    }

    @Test
    fun economyJudgedAgainstRatedFigure() {
        val specs = VehicleSpecs(fuel = FuelKind.PETROL, ratedCombinedKmpl = 20.0)
        val d = DerivedMetrics(avgKmPerL = 11.0, distanceKm = 10.0)
        assertEquals(Level.LOW_ALERT, MetricKnowledge.avgEconomy(snap(d), specs).level) // < 60% of rated
        assertEquals(Level.NORMAL, MetricKnowledge.avgEconomy(snap(d.copy(avgKmPerL = 17.0)), specs).level)
        assertEquals(Level.NORMAL, MetricKnowledge.avgEconomy(snap(d), null).level) // generic petrol band
    }

    @Test
    fun co2BarUsesGramsPerKm() {
        val m = MetricKnowledge.co2(snap(DerivedMetrics(co2Kg = 1.5, distanceKm = 10.0, fuelDistanceKm = 10.0)))
        assertEquals(1.5, m.value!!, 1e-9)
        assertEquals(150.0, m.barValue!!, 1e-9)
        assertEquals(MetricUnit.GRAMS_PER_KM, m.barUnit)
        assertEquals(Level.HIGH_WATCH, m.level)
    }

    @Test
    fun batteryVoltages() {
        assertEquals(Level.LOW_ALERT, MetricKnowledge.crankingMin(snap(DerivedMetrics(crankingMinV = 9.2))).level)
        assertEquals(Level.NORMAL, MetricKnowledge.crankingMin(snap(DerivedMetrics(crankingMinV = 10.4))).level)
        assertEquals(Level.LOW_WATCH, MetricKnowledge.restingV(snap(DerivedMetrics(restingV = 12.2))).level)
        assertEquals(Level.HIGH_WATCH, MetricKnowledge.chargingAvg(snap(DerivedMetrics(chargingAvgV = 15.1))).level)
    }

    @Test
    fun dieselIdleVacuumIsNotALeak() {
        val diesel = warmPetrol.copy(fuel = FuelKind.DIESEL)
        val m = MetricKnowledge.idleMap(snap(DerivedMetrics(idleMapMean = 99.0, baroKpa = 100.0), diesel))
        assertEquals(Level.NORMAL, m.level)
        assertNull(m.advice)
        val petrolLeak = MetricKnowledge.idleMap(snap(DerivedMetrics(idleMapMean = 70.0, baroKpa = 101.0)))
        assertEquals(Level.HIGH_ALERT, petrolLeak.level)
    }

    @Test
    fun everyRangeIsWellFormed() {
        val d = DerivedMetrics(
            runTimeMs = 1_800_000, idleMs = 600_000, movingMs = 1_200_000, distanceKm = 15.0, maxSpeedKph = 90.0, avgMovingSpeedKph = 45.0,
            maxRpm = 4200.0, highRpmMs = 30_000, harshAccelerations = 1, harshBrakes = 3, peakAccelMs2 = 2.5, peakBrakeMs2 = -4.0,
            fuelRateLph = 0.9, fuelUsedL = 1.1, instantKmPerL = 14.0, avgKmPerL = 13.6, co2Kg = 2.5, warmupSeconds = 420, startCoolantC = 30.0,
            crankingMinV = 10.2, chargingAvgV = 14.1, restingV = 12.6, idleRpmMean = 760.0, idleRpmStdDev = 20.0, idleLoadMean = 22.0, idleMapMean = 32.0,
            o2UpstreamSpanV = 0.7, o2DownstreamSpanV = 0.1, peakBoostKpa = 0.0, baroKpa = 100.0,
        )
        val s = snap(d)
        val all = listOf(
            MetricKnowledge.idleRpm(s, null), MetricKnowledge.idleStability(s), MetricKnowledge.idleLoad(s), MetricKnowledge.idleMap(s),
            MetricKnowledge.warmup(s), MetricKnowledge.startCoolant(s), MetricKnowledge.peakCoolant(s), MetricKnowledge.maxRpm(s, null),
            MetricKnowledge.highRpmTime(s), MetricKnowledge.runTime(s), MetricKnowledge.avgLoad(s), MetricKnowledge.peakBoost(s), MetricKnowledge.baro(s),
            MetricKnowledge.fuelRate(s, null), MetricKnowledge.instantEconomy(s, null), MetricKnowledge.avgEconomy(s, null), MetricKnowledge.fuelUsed(s),
            MetricKnowledge.distance(s), MetricKnowledge.co2(s), MetricKnowledge.chargingAvg(s), MetricKnowledge.restingV(s), MetricKnowledge.crankingMin(s),
            MetricKnowledge.movingTime(s), MetricKnowledge.idleTime(s), MetricKnowledge.idleShare(s), MetricKnowledge.topSpeed(s), MetricKnowledge.avgSpeed(s),
            MetricKnowledge.harshEvents(s, true), MetricKnowledge.harshEvents(s, false), MetricKnowledge.peakG(s, true), MetricKnowledge.peakG(s, false),
            MetricKnowledge.o2Upstream(s), MetricKnowledge.o2Downstream(s),
        )
        all.forEach { m ->
            assertTrue(m.id, m.why.isNotBlank() && m.how.isNotBlank() && m.verdict.isNotBlank())
            m.range?.let { r ->
                assertTrue(m.id, r.displayMax > r.displayMin)
                if (r.idealLow != null && r.idealHigh != null) assertTrue(m.id, r.idealHigh >= r.idealLow)
                r.alertLow?.let { lo -> r.idealLow?.let { assertTrue(m.id, lo <= it) } }
                r.alertHigh?.let { hi -> r.idealHigh?.let { assertTrue(m.id, hi >= it) } }
            }
        }
        // A healthy warm session raises nothing.
        assertTrue(all.filter { it.level.isAlert }.joinToString { it.id }, all.none { it.level.isAlert })

        (1..5).forEach { page ->
            assertTrue("page $page", SectionInsights.of(page, s, null).isNotEmpty() || page == 3)
            assertTrue("lead $page", SectionInsights.lead(page, s).isNotBlank())
        }
    }
}
