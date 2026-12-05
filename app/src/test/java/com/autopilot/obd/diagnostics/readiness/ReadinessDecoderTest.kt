package com.autopilot.obd.diagnostics.readiness

import com.autopilot.obd.diagnostics.dtc.MonitorKey
import com.autopilot.obd.diagnostics.dtc.MonitorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Readiness decoding tests for mode 01 PID 01.
 *
 * A "ready for inspection" claim depends entirely on these bits, so the continuous and
 * non-continuous monitor mappings are both pinned to SAE J1979: B/C bits 0-2 are misfire, fuel
 * system and components, and an incomplete monitor is a *set* bit.
 */
class ReadinessDecoderTest {

    /** All continuous monitors complete, no non-continuous monitors supported. */
    private val allContinuousComplete = intArrayOf(0x00, 0x00, 0x00, 0x00)

    @Test
    fun `all continuous monitors complete when bits are clear`() {
        val readiness = ReadinessDecoder.decode(allContinuousComplete)

        assertTrue(readiness.available)
        assertTrue(readiness.sparkIgnition)
        assertEquals(MonitorState.COMPLETE, readiness.monitors.first { it.key == MonitorKey.MISFIRE }.state)
        assertEquals(MonitorState.COMPLETE, readiness.monitors.first { it.key == MonitorKey.FUEL_SYSTEM }.state)
        assertEquals(MonitorState.COMPLETE, readiness.monitors.first { it.key == MonitorKey.COMPONENTS }.state)
    }

    @Test
    fun `a set continuous bit means the monitor is incomplete`() {
        // Bit 0 of B set -> misfire incomplete, the rest complete.
        val readiness = ReadinessDecoder.decode(intArrayOf(0x00, 0x01, 0x00, 0x00))

        assertEquals(MonitorState.INCOMPLETE, readiness.monitors.first { it.key == MonitorKey.MISFIRE }.state)
        assertEquals(MonitorState.COMPLETE, readiness.monitors.first { it.key == MonitorKey.FUEL_SYSTEM }.state)
        assertEquals(1, readiness.incompleteCount)
    }

    @Test
    fun `fuel system and components map to bits one and two`() {
        val readiness = ReadinessDecoder.decode(intArrayOf(0x00, 0b0000_0110, 0x00, 0x00))

        assertEquals(MonitorState.COMPLETE, readiness.monitors.first { it.key == MonitorKey.MISFIRE }.state)
        assertEquals(MonitorState.INCOMPLETE, readiness.monitors.first { it.key == MonitorKey.FUEL_SYSTEM }.state)
        assertEquals(MonitorState.INCOMPLETE, readiness.monitors.first { it.key == MonitorKey.COMPONENTS }.state)
    }

    @Test
    fun `a monitor that is not supported is reported as unsupported, not complete`() {
        // D bit 0 clear -> catalyst not available on this vehicle.
        val readiness = ReadinessDecoder.decode(intArrayOf(0x00, 0x00, 0x00, 0x00))

        assertEquals(MonitorState.UNSUPPORTED, readiness.monitors.first { it.key == MonitorKey.CATALYST }.state)
        assertFalse(readiness.monitors.first { it.key == MonitorKey.CATALYST }.available)
    }

    @Test
    fun `supported and incomplete non continuous monitor is both available and incomplete`() {
        // D bit 0 set (catalyst present), C bit 0 set (catalyst test not finished).
        val readiness = ReadinessDecoder.decode(intArrayOf(0x00, 0x00, 0x01, 0x01))

        val catalyst = readiness.monitors.first { it.key == MonitorKey.CATALYST }
        assertTrue(catalyst.available)
        assertFalse(catalyst.complete)
        assertEquals(MonitorState.INCOMPLETE, catalyst.state)
    }

    @Test
    fun `fully complete readiness is only claimed when every supported monitor finished`() {
        // D says catalyst + EVAP exist, C leaves both complete.
        val complete = ReadinessDecoder.decode(intArrayOf(0x00, 0x00, 0x00, 0b0000_0101))
        assertTrue(complete.isFullyComplete)

        // Same vehicle, but the catalyst test has not run.
        val incomplete = ReadinessDecoder.decode(intArrayOf(0x00, 0x00, 0x01, 0b0000_0101))
        assertFalse(incomplete.isFullyComplete)
        assertEquals(1, incomplete.incompleteCount)
    }

    @Test
    fun `bit three of C selects compression ignition monitors`() {
        val spark = ReadinessDecoder.decode(intArrayOf(0x00, 0x00, 0x00, 0xFF))
        assertTrue(spark.sparkIgnition)
        assertTrue(spark.monitors.any { it.key == MonitorKey.CATALYST })
        assertFalse(spark.monitors.any { it.key == MonitorKey.PM_FILTER })

        val compression = ReadinessDecoder.decode(intArrayOf(0x00, 0x00, 0x08, 0xFF))
        assertFalse(compression.sparkIgnition)
        assertTrue(compression.monitors.any { it.key == MonitorKey.PM_FILTER })
        assertFalse(compression.monitors.any { it.key == MonitorKey.CATALYST })
    }

    @Test
    fun `a short payload reports readiness as unavailable instead of guessing`() {
        val readiness = ReadinessDecoder.decode(intArrayOf(0x00, 0x00))

        assertFalse(readiness.available)
        assertTrue(readiness.monitors.isEmpty())
        assertFalse(readiness.isFullyComplete)
    }

    @Test
    fun `MIL bit and code count live in byte A and are not misread as monitor bits`() {
        // A = 0x83 -> MIL on, 3 codes. That must not flip any monitor to incomplete.
        val readiness = ReadinessDecoder.decode(intArrayOf(0x83, 0x00, 0x00, 0x00))

        assertTrue(readiness.isFullyComplete)
        assertEquals(0, readiness.incompleteCount)
    }
}
