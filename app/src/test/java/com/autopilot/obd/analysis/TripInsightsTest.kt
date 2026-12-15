package com.autopilot.obd.analysis

import com.autopilot.obd.database.entities.TripEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class TripInsightsTest {
    private var nextId = 1L

    /** A trip of [km] km taking [minutes] minutes, [idleMin] of them idling. */
    private fun trip(
        km: Double, minutes: Double, idleMin: Double = 0.0, economy: Double? = 15.0, at: Long = nextId * 86_400_000L,
        vehicle: Long = 1, fuel: String = "L", source: String = "LIVE", harsh: Int = 0, eco: Int = 80, cost: Double? = null,
        signals: TripSignals = TripSignals(),
    ) = TripEntity(
        id = nextId++, vehicleId = vehicle, vehicleName = "Car", startedAtMs = at, endedAtMs = at + (minutes * 60_000).toLong(),
        distanceKm = km, fuelUsed = economy?.let { km / it }, fuelUnit = fuel, cost = cost, economy = economy, efficiencyPct = null,
        ecoScore = eco, healthScore = null, idleSeconds = (idleMin * 60).toLong(), idleWaste = null, maxSpeedKph = null,
        harshAccelerations = harsh, harshBrakes = 0, events = "", highlight = "", tip = "", source = source, signals = signals.toJson(),
    )

    @Test fun tripsAreSortedIntoKindsByMovingSpeed() {
        assertEquals(TripKind.SHORT, TripInsights.kind(trip(2.0, 8.0)))
        assertEquals("10 km in 40 min of moving", TripKind.CITY, TripInsights.kind(trip(10.0, 50.0, idleMin = 10.0)))
        assertEquals(TripKind.MIXED, TripInsights.kind(trip(20.0, 35.0)))
        assertEquals(TripKind.HIGHWAY, TripInsights.kind(trip(80.0, 70.0)))
        // Idling does not make a fast trip slow: only moving time counts.
        assertEquals(TripKind.HIGHWAY, TripInsights.kind(trip(60.0, 90.0, idleMin = 30.0)))
    }

    @Test fun onlyEarlierTripsOfTheSameKindCarFuelAndSourceAreCompared() {
        val city = { e: Double -> trip(10.0, 40.0, economy = e) }
        val earlier = listOf(city(14.0), city(15.0), city(16.0))
        val others = listOf(
            trip(80.0, 70.0, economy = 20.0), // highway
            trip(10.0, 40.0, vehicle = 2), // another car
            trip(10.0, 40.0, fuel = "kg", economy = 22.0), // CNG on a bi-fuel car
            trip(10.0, 40.0, source = "DEMO"),
        )
        val now = city(15.0)
        val later = city(9.0) // after "now": must not count
        val peers = TripInsights.peers(now, earlier + others + now + later)
        assertEquals(earlier.map { it.id }.toSet(), peers.map { it.id }.toSet())
    }

    @Test fun noComparisonBeforeThreeSimilarTrips() {
        val a = trip(10.0, 40.0); val b = trip(10.0, 40.0); val now = trip(10.0, 40.0, economy = 10.0)
        val c = TripInsights.compare(now, listOf(a, b, now))
        assertFalse(c.enoughPeers)
        assertTrue(c.rows.isEmpty())
        assertTrue(c.headline, c.headline.contains("1 more"))
    }

    @Test fun normalSpreadIsUsualAndAClearDropIsWorseWithTheMeasuredReason() {
        val earlier = listOf(14.6, 15.0, 15.4, 14.8, 15.2).map { trip(10.0, 40.0, idleMin = 4.0, economy = it) }
        val usual = trip(10.0, 40.0, idleMin = 4.0, economy = 14.9)
        val c1 = TripInsights.compare(usual, earlier + usual)
        assertEquals(Verdict.USUAL, c1.rows.first { it.metric == TripInsights.Metric.ECONOMY }.verdict)
        assertTrue(c1.reasons.isEmpty())

        val bad = trip(10.0, 40.0, idleMin = 14.0, economy = 12.0)
        val c2 = TripInsights.compare(bad, earlier + bad)
        val eco = c2.rows.first { it.metric == TripInsights.Metric.ECONOMY }
        assertEquals(Verdict.WORSE, eco.verdict)
        assertEquals(15.0, eco.median, 1e-9)
        assertEquals("20% worse", eco.change)
        assertTrue(c2.headline, c2.headline.startsWith("20% worse fuel economy"))
        assertTrue("idling is named because it was measured", c2.reasons.any { it.contains("Idling took 35%") })
    }

    @Test fun aWorseTripWithNormalDrivingSaysSoHonestly() {
        val earlier = listOf(14.6, 15.0, 15.4, 14.8).map { trip(10.0, 40.0, idleMin = 4.0, economy = it) }
        val bad = trip(10.0, 40.0, idleMin = 4.0, economy = 12.5)
        val c = TripInsights.compare(bad, earlier + bad)
        assertEquals(1, c.reasons.size)
        assertTrue(c.reasons.single().contains("looked as usual"))
    }

    @Test fun lowerCostIsBetter() {
        val earlier = listOf(100.0, 105.0, 98.0, 102.0).map { trip(10.0, 40.0, economy = null, cost = it) }
        val cheap = trip(10.0, 40.0, economy = null, cost = 80.0)
        val c = TripInsights.compare(cheap, earlier + cheap)
        assertEquals(Verdict.BETTER, c.rows.first { it.metric == TripInsights.Metric.COST }.verdict)
        assertTrue(c.headline, c.headline.contains("lower cost per km"))
    }

    // ------------------------------------------------------------------ health trends

    private fun points(vararg v: Double) = v.mapIndexed { i, x -> TrendPoint(i.toLong(), i * 1000L, x) }

    @Test fun trendsNeedSixTripsAndSayWhenTheCarNeverReportedTheValue() {
        assertEquals(TrendStatus.UNAVAILABLE, HealthTrends.trend(HealthTrends.Signal.CHARGING, emptyList()).status)
        val few = HealthTrends.trend(HealthTrends.Signal.CHARGING, points(14.2, 14.1, 14.2))
        assertEquals(TrendStatus.NOT_ENOUGH, few.status)
        assertTrue(few.message.contains("3 more"))
    }

    @Test fun normalNoiseIsSteadyButASlowChargingDropIsFlagged() {
        val steady = HealthTrends.trend(HealthTrends.Signal.CHARGING, points(14.2, 14.1, 14.3, 14.2, 14.0, 14.2, 14.1, 14.2, 14.3))
        assertEquals(TrendStatus.STABLE, steady.status)
        val falling = HealthTrends.trend(HealthTrends.Signal.CHARGING, points(14.2, 14.1, 14.3, 14.2, 14.2, 14.1, 13.7, 13.6, 13.6))
        assertEquals(TrendStatus.WORSE, falling.status)
        assertTrue(falling.message, falling.message.contains("alternator"))
        assertEquals(14.2, falling.usual!!, 1e-9)
    }

    @Test fun oneOddTripDoesNotRaiseAnAlarm() {
        val t = HealthTrends.trend(HealthTrends.Signal.HOT_COOLANT, points(92.0, 93.0, 92.0, 91.0, 92.0, 93.0, 92.0, 104.0, 92.0))
        assertEquals("the middle of the last three is still normal", TrendStatus.STABLE, t.status)
    }

    @Test fun fuelTrimDriftAwayFromZeroIsWorseEitherWay() {
        assertEquals(TrendStatus.WORSE, HealthTrends.trend(HealthTrends.Signal.FUEL_TRIM, points(1.0, 2.0, 0.0, 1.5, 1.0, 9.0, 10.0, 9.5)).status)
        assertEquals(TrendStatus.WORSE, HealthTrends.trend(HealthTrends.Signal.FUEL_TRIM, points(1.0, 2.0, 0.0, 1.5, 1.0, -8.0, -9.0, -8.5)).status)
        assertEquals(TrendStatus.BETTER, HealthTrends.trend(HealthTrends.Signal.FUEL_TRIM, points(9.0, 10.0, 9.0, 9.5, 10.0, 2.0, 1.0, 1.5)).status)
    }

    @Test fun trendsUseOnlyTripsFromTheNewestSource() {
        val live = (1..6).map { trip(10.0, 40.0, signals = TripSignals(chargeV = 14.2)) }
        val demo = trip(10.0, 40.0, source = "DEMO", at = 1L, signals = TripSignals(chargeV = 11.0))
        val t = HealthTrends.trends(live + demo).first { it.signal == HealthTrends.Signal.CHARGING }
        assertEquals(TrendStatus.STABLE, t.status)
        assertTrue(t.points.all { it.value == 14.2 })
    }

    // ------------------------------------------------------------------ signals of one drive

    @Test fun collectorMeasuresAColdStartAndStaysSilentWithoutEnoughData() {
        val c = TripSignalsCollector()
        var t = 0L
        c.add(Sample(0x46, t, 18.0))
        c.add(Sample(0x05, t, 22.0))
        c.add(Sample(0x0D, t, 0.0))
        c.add(Sample(0x0C, t, 900.0))
        // 10 minutes of driving, coolant rising 10 °C a minute, charging at 14.1-14.4 V.
        while (t < 600_000) {
            t += 1_000
            val coolant = minOf(22.0 + t / 60_000.0 * 10, 90.0)
            c.add(Sample(0x0D, t, if (t > 500_000) 0.0 else 40.0))
            c.add(Sample(0x0C, t, if (t > 500_000) 800.0 + (t / 1000 % 2) * 20 else 2000.0))
            c.add(Sample(0x05, t, coolant))
            c.add(Sample(0x42, t, 14.1 + (t / 1000 % 4) * 0.1))
        }
        val s = c.result()
        assertEquals("80 °C after (80-22)/10 minutes", 5.8, s.warmupMin!!, 0.05)
        assertEquals(22.0, s.startCoolantC!!, 0.0)
        assertEquals(18.0, s.ambientC!!, 0.0)
        assertEquals(14.4, s.chargeV!!, 1e-9)
        assertEquals(20.0, s.idleRoughRpm!!, 1e-9)
        assertEquals(810.0, s.idleRpm!!, 10.0)
        assertNull("no trim readings, no trim value", s.fuelTrimPct)
        val back = TripSignals.fromJson(s.toJson())
        assertEquals(14.4, back.chargeV!!, 1e-9)
        assertEquals(back, TripSignals.fromJson(back.toJson()))
    }

    @Test fun aWarmStartHasNoWarmupTime() {
        val c = TripSignalsCollector()
        c.add(Sample(0x05, 0, 70.0))
        c.add(Sample(0x0C, 0, 900.0))
        c.add(Sample(0x05, 60_000, 85.0))
        assertNull(c.result().warmupMin)
        assertTrue(TripSignals().toJson().isEmpty())
        assertEquals(TripSignals(), TripSignals.fromJson("not json"))
    }
}
