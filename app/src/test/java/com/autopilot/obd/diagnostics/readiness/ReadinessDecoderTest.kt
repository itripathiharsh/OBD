package com.autopilot.obd.diagnostics.readiness

import com.autopilot.obd.diagnostics.dtc.MonitorKey
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.diagnostics.dtc.Readiness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Readiness decoding tests for Mode 01 PID 01, pinned to SAE J1979:
 * B bits 0-2 = continuous monitors supported, B bit 3 = ignition type, B bits 4-6 = incomplete;
 * C = non-continuous supported, D = non-continuous incomplete.
 */
private fun Readiness.state(key: MonitorKey) = monitors.first { it.key == key }.state

class ReadinessDecoderTest {

    /** Real-world style response: spark, all three continuous monitors supported and complete. */
    private val continuousOnly = intArrayOf(0x00, 0x07, 0x00, 0x00)

    @Test
    fun `continuous monitors are complete when supported and incomplete bits are clear`() {
        val r = ReadinessDecoder.decode(continuousOnly)
        assertTrue(r.available)
        assertTrue(r.sparkIgnition)
        assertEquals(MonitorState.COMPLETE, r.state(MonitorKey.MISFIRE))
        assertEquals(MonitorState.COMPLETE, r.state(MonitorKey.FUEL_SYSTEM))
        assertEquals(MonitorState.COMPLETE, r.state(MonitorKey.COMPONENTS))
        assertTrue(r.isFullyComplete)
    }

    @Test
    fun `a continuous monitor that is not supported is reported unsupported`() {
        val r = ReadinessDecoder.decode(intArrayOf(0x00, 0x05, 0x00, 0x00)) // fuel system not supported
        assertEquals(MonitorState.UNSUPPORTED, r.state(MonitorKey.FUEL_SYSTEM))
        assertEquals(MonitorState.COMPLETE, r.state(MonitorKey.MISFIRE))
    }

    @Test
    fun `continuous incomplete flags live in bits four to six of B`() {
        val r = ReadinessDecoder.decode(intArrayOf(0x00, 0x07 or 0x10, 0x00, 0x00)) // misfire incomplete
        assertEquals(MonitorState.INCOMPLETE, r.state(MonitorKey.MISFIRE))
        assertEquals(MonitorState.COMPLETE, r.state(MonitorKey.FUEL_SYSTEM))
        assertEquals(1, r.incompleteCount)

        val both = ReadinessDecoder.decode(intArrayOf(0x00, 0x07 or 0x60, 0x00, 0x00))
        assertEquals(MonitorState.INCOMPLETE, both.state(MonitorKey.FUEL_SYSTEM))
        assertEquals(MonitorState.INCOMPLETE, both.state(MonitorKey.COMPONENTS))
        assertEquals(MonitorState.COMPLETE, both.state(MonitorKey.MISFIRE))
    }

    @Test
    fun `non continuous monitors take support from C and incomplete from D`() {
        // C: catalyst + EVAP supported. D: EVAP incomplete.
        val r = ReadinessDecoder.decode(intArrayOf(0x00, 0x07, 0b0000_0101, 0b0000_0100))
        assertEquals(MonitorState.COMPLETE, r.state(MonitorKey.CATALYST))
        assertEquals(MonitorState.INCOMPLETE, r.state(MonitorKey.EVAPORATIVE))
        assertEquals(MonitorState.UNSUPPORTED, r.state(MonitorKey.EGR))
        assertFalse(r.isFullyComplete)
        assertEquals(1, r.incompleteCount)
    }

    @Test
    fun `an unsupported monitor is never counted as incomplete even if D is set`() {
        val r = ReadinessDecoder.decode(intArrayOf(0x00, 0x07, 0x00, 0xFF))
        assertEquals(MonitorState.UNSUPPORTED, r.state(MonitorKey.CATALYST))
        assertEquals(0, r.incompleteCount)
        assertTrue(r.isFullyComplete)
    }

    @Test
    fun `ignition type is bit three of B not C`() {
        val spark = ReadinessDecoder.decode(intArrayOf(0x00, 0x07, 0x08, 0xFF)) // C bit 3 set must be ignored
        assertTrue(spark.sparkIgnition)
        assertTrue(spark.monitors.any { it.key == MonitorKey.CATALYST })
        assertFalse(spark.monitors.any { it.key == MonitorKey.PM_FILTER })

        val diesel = ReadinessDecoder.decode(intArrayOf(0x00, 0x0F, 0xE9, 0x40))
        assertFalse(diesel.sparkIgnition)
        assertTrue(diesel.monitors.any { it.key == MonitorKey.PM_FILTER })
        assertFalse(diesel.monitors.any { it.key == MonitorKey.CATALYST })
        assertEquals(MonitorState.INCOMPLETE, diesel.state(MonitorKey.PM_FILTER))
        assertEquals(MonitorState.COMPLETE, diesel.state(MonitorKey.NMHC_CATALYST))
        assertEquals(MonitorState.COMPLETE, diesel.state(MonitorKey.BOOST_PRESSURE))
    }

    @Test
    fun `a short payload reports readiness as unavailable instead of guessing`() {
        val r = ReadinessDecoder.decode(intArrayOf(0x00, 0x00))
        assertFalse(r.available)
        assertTrue(r.monitors.isEmpty())
        assertFalse(r.isFullyComplete)
    }

    @Test
    fun `MIL bit and code count live in byte A and never affect monitors`() {
        val r = ReadinessDecoder.decode(intArrayOf(0x83, 0x07, 0x00, 0x00))
        assertTrue(r.isFullyComplete)
        assertEquals(0, r.incompleteCount)
    }
}
