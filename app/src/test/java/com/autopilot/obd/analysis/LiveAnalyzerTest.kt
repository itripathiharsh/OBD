package com.autopilot.obd.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAnalyzerTest {

    /** Feeds [seconds] of samples at 2 Hz for each pid -> value. */
    private fun LiveAnalyzer.drive(startMs: Long, seconds: Int, values: (Int) -> Map<Int, Double>): Long {
        var t = startMs
        repeat(seconds * 2) { step ->
            values(step).forEach { (pid, v) -> ingest(Sample(pid, t, v)) }
            t += 500
        }
        return t
    }

    @Test
    fun runningStatsMatchTextbook() {
        val s = RunningStat()
        listOf(2.0, 4.0, 4.0, 4.0, 5.0, 5.0, 7.0, 9.0).forEachIndexed { i, v -> s.add(v, i * 1000L) }
        assertEquals(5.0, s.mean, 1e-9)
        assertEquals(8L, s.count)
    }

    @Test
    fun healthyWarmIdleRaisesNoAttention() {
        val a = LiveAnalyzer(FuelKind.PETROL)
        a.drive(0, 120) { mapOf(0x0C to 780.0, 0x0D to 0.0, 0x05 to 90.0, 0x42 to 14.1, 0x06 to 1.0, 0x07 to 2.0, 0x04 to 22.0) }
        val snap = a.snapshot()
        assertTrue(snap.findings.none { it.active && it.severity == FindingSeverity.ATTENTION })
        assertEquals(14.1, snap.derived.chargingAvgV!!, 0.05)
    }

    @Test
    fun lowChargingVoltageIsFlagged() {
        val a = LiveAnalyzer(FuelKind.PETROL)
        a.drive(0, 120) { mapOf(0x0C to 800.0, 0x0D to 0.0, 0x05 to 90.0, 0x42 to 12.4) }
        val f = a.snapshot().findings.firstOrNull { it.id == "charging" }
        assertNotNull(f)
        assertEquals(FindingSeverity.ATTENTION, f!!.severity)
        assertEquals(SystemArea.ELECTRICAL, f.area)
    }

    @Test
    fun overheatingNeedsToBeSustained() {
        val a = LiveAnalyzer(FuelKind.PETROL)
        // A single 3 s spike must not raise a finding.
        val t = a.drive(0, 60) { step -> mapOf(0x0C to 800.0, 0x05 to if (step in 40..45) 115.0 else 92.0) }
        assertNull(a.snapshot().findings.firstOrNull { it.id == "coolant_hot" && it.active })
        // Sustained, it does.
        a.drive(t, 30) { mapOf(0x0C to 800.0, 0x05 to 114.0) }
        assertEquals(FindingSeverity.ATTENTION, a.snapshot().findings.first { it.id == "coolant_hot" }.severity)
    }

    @Test
    fun distanceIntegratesSpeed() {
        val a = LiveAnalyzer(FuelKind.PETROL)
        a.drive(0, 360) { mapOf(0x0C to 2000.0, 0x0D to 60.0) }
        // 60 km/h for ~6 minutes is ~6 km.
        assertEquals(6.0, a.snapshot().derived.distanceKm, 0.2)
    }

    @Test
    fun replayIsDeterministic() {
        fun run(): AnalysisSnapshot {
            val a = LiveAnalyzer(FuelKind.PETROL)
            a.drive(1_000, 200) { step -> mapOf(0x0C to 700.0 + step % 50, 0x0D to (step % 80).toDouble(), 0x05 to 70.0 + step / 20.0, 0x42 to 13.9) }
            return a.snapshot()
        }
        val x = run()
        val y = run()
        assertEquals(x.derived, y.derived)
        assertEquals(x.findings.map { it.id to it.severity }, y.findings.map { it.id to it.severity })
    }

    @Test
    fun coolantBelowWarmIsColdNotAlert() {
        val ctx = VehicleContext(fuel = FuelKind.PETROL, engineRunning = true, coolantC = 40.0)
        assertEquals(Level.COLD, PidKnowledge.evaluate(0x05, 40.0, ctx))
        val warm = ctx.copy(coolantC = 118.0)
        assertEquals(Level.HIGH_ALERT, PidKnowledge.evaluate(0x05, 118.0, warm))
    }
}
