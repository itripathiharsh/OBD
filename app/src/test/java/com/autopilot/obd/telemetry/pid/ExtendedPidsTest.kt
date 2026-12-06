package com.autopilot.obd.telemetry.pid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Multi-value J1979 PIDs: every value decodes from the one reply, and support bits are honoured. */
class ExtendedPidsTest {

    private fun decode(key: Int, vararg bytes: Int): Double? {
        val definition = PidRegistry.find(key)
        assertNotNull("PID key %X should be registered".format(key), definition)
        return definition!!.decoder(IntArray(bytes.size) { bytes[it] and 0xFF })
    }

    private fun ch(source: Int, index: Int) = PidRegistry.channel(source, index)

    @Test
    fun childrenShareTheParentRequest() {
        val egr = PidRegistry.children(0x69)
        assertEquals(2, egr.size)
        egr.forEach {
            assertEquals(0x69, it.sourcePid)
            assertEquals(0x69, it.requestPid)
        }
        // Children are never requested on their own.
        assertTrue(PidRegistry.requested().none { it.sourcePid != null })
        assertTrue(PidRegistry.requested().any { it.pid == 0x69 })
    }

    @Test
    fun egrCommandedActualAndError() {
        val reply = intArrayOf(0x07, 0x80, 0x66, 0x70)
        assertEquals(50.2, decode(0x69, *reply)!!, 0.1)
        assertEquals(40.0, decode(ch(0x69, 1), *reply)!!, 0.1)
        assertEquals(-12.5, decode(ch(0x69, 2), *reply)!!, 0.1)
    }

    @Test
    fun supportBitClearedMeansNotFitted() {
        // Only sensor 1 fitted (A = 0x01): sensor 2 must be null, not a fake −40 °C.
        val reply = intArrayOf(0x01, 130, 0)
        assertEquals(90.0, decode(0x67, *reply)!!, 0.01)
        assertNull(decode(ch(0x67, 1), *reply))
    }

    @Test
    fun boostPressureScaling() {
        // 0x0C80 = 3200 × 0.03125 = 100 kPa commanded; 0x0D48 = 3400 → 106.25 kPa actual.
        val reply = intArrayOf(0x03, 0x0C, 0x80, 0x0D, 0x48, 0, 0, 0, 0, 0)
        assertEquals(100.0, decode(0x70, *reply)!!, 0.01)
        assertEquals(106.25, decode(ch(0x70, 1), *reply)!!, 0.01)
    }

    @Test
    fun exhaustGasTemperature() {
        // (256 × 0x1C + 0x84) / 10 − 40 = 7300 / 10 − 40 = 690 °C
        val reply = intArrayOf(0x03, 0x1C, 0x84, 0x1A, 0x90, 0, 0, 0, 0)
        assertEquals(690.0, decode(0x78, *reply)!!, 0.01)
        assertEquals(640.0, decode(ch(0x78, 1), *reply)!!, 0.01)
    }

    @Test
    fun dpfDifferentialPressureIsSigned() {
        assertEquals(2.5, decode(0x7A, 0x01, 0x00, 0xFA)!!, 0.001)
        assertEquals(-0.5, decode(0x7A, 0x01, 0xFF, 0xCE)!!, 0.001)
    }

    @Test
    fun gearAndRatio() {
        val reply = intArrayOf(0x03, 0x30, 0x05, 0x00) // gear 3, ratio 1.280
        assertEquals(1.28, decode(0xA4, *reply)!!, 0.001)
        assertEquals(3.0, decode(ch(0xA4, 1), *reply)!!, 0.0)
    }

    @Test
    fun odometerAndRunHours() {
        assertEquals(88_120.0, decode(0xA6, 0x00, 0x0D, 0x72, 0x30)!!, 0.01)
        // 3600 s = 1 h of total run time
        assertEquals(1.0, decode(0x7F, 0x01, 0, 0, 0x0E, 0x10, 0, 0, 0, 0, 0, 0, 0, 0)!!, 0.001)
        assertNull("idle-time bit not set", decode(ch(0x7F, 1), 0x01, 0, 0, 0x0E, 0x10, 0, 0, 0, 0, 0, 0, 0, 0))
    }

    @Test
    fun wideBandLambda() {
        assertEquals(1.0, decode(0x24, 0x80, 0x00, 0x00, 0x00)!!, 0.001)
    }

    @Test
    fun shortRepliesNeverGiveAValue() {
        assertNull(decode(0x70, 0x03, 0x0C))
        assertNull(decode(0xA6, 0x00, 0x0D))
        assertNull(decode(0x78, 0x01))
    }
}
