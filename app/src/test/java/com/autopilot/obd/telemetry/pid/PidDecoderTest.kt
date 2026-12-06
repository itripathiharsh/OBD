package com.autopilot.obd.telemetry.pid

import com.autopilot.obd.core.common.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decoder tests against SAE J1979 worked examples.
 *
 * Every decoder must return null when the ECU returned fewer bytes than the formula needs. Returning
 * 0.0 there would display a fake measurement to the driver, which this project forbids.
 */
class PidDecoderTest {

    private fun decode(pid: Int, vararg bytes: Int): Double? {
        val definition = PidRegistry.find(pid)
        assertNotNull("PID %02X should be registered".format(pid), definition)
        return definition!!.decoder(IntArray(bytes.size) { bytes[it] and 0xFF })
    }

    /** Asserts a decoded value within [tolerance]; fails with the actual value in the message. */
    private fun assertDecoded(expected: Double, actual: Double?, tolerance: Double = 0.01) {
        assertNotNull("expected $expected but decoder returned null", actual)
        assertEquals("decoded value", expected, actual!!, tolerance)
    }

    // ------------------------------------------------------------------ engine core

    @Test
    fun `rpm uses big-endian word divided by 4`() {
        // 1A F8 = 6904 -> 1726 rpm
        assertDecoded(1726.0, decode(0x0C, 0x1A, 0xF8))
    }

    @Test
    fun `rpm at idle`() {
        // 0F A0 = 4000 -> 1000 rpm
        assertDecoded(1000.0, decode(0x0C, 0x0F, 0xA0))
    }

    @Test
    fun `rpm needs both bytes`() {
        assertNull(decode(0x0C, 0x1A))
    }

    @Test
    fun `vehicle speed is a single byte in km per hour`() {
        assertDecoded(83.0, decode(0x0D, 0x53))
        assertDecoded(0.0, decode(0x0D, 0x00))
    }

    @Test
    fun `coolant temperature is A minus 40`() {
        assertDecoded(90.0, decode(0x05, 0x82))   // 130 - 40
        assertDecoded(-40.0, decode(0x05, 0x00))  // sensor minimum
        assertDecoded(215.0, decode(0x05, 0xFF))  // sensor maximum
    }

    @Test
    fun `engine load is a percentage of 255`() {
        assertDecoded(0.0, decode(0x04, 0x00))
        assertDecoded(100.0, decode(0x04, 0xFF))
        assertDecoded(43.1, decode(0x04, 0x6E), 0.05)
    }

    @Test
    fun `short term fuel trim centres on 128 and ignores trailing padding`() {
        assertDecoded(0.0, decode(0x06, 0x80))
        assertDecoded(-6.25, decode(0x06, 0x78))
        assertDecoded(3.125, decode(0x07, 0x84))
        // Some ECUs pad the reply with extra bytes; only A matters.
        assertDecoded(-6.25, decode(0x06, 0x78, 0x00, 0x00))
    }

    @Test
    fun `fuel trim saturates correctly at the extremes`() {
        assertDecoded(-100.0, decode(0x06, 0x00))
        assertDecoded(99.2, decode(0x06, 0xFF), 0.05)
    }

    @Test
    fun `mass air flow is a word divided by 100`() {
        // 1A 2B = 6699 -> 66.99 g/s
        assertDecoded(66.99, decode(0x10, 0x1A, 0x2B))
        assertNull(decode(0x10, 0x1A))
    }

    @Test
    fun `voltage rounds to the last digit the ECU actually sends`() {
        // 0x36C8 = 14024 -> 14.024 V. One more digit than real modules resolve, so trim to 2 dp.
        assertDecoded(14.02, decode(0x42, 0x36, 0xC8), 0.005)
        assertDecoded(12.5, decode(0x42, 0x30, 0xD4), 0.001)
    }

    @Test
    fun `throttle position is a percentage`() {
        assertDecoded(14.9, decode(0x11, 0x26), 0.1)
        assertDecoded(0.0, decode(0x11, 0x00))
    }

    @Test
    fun `intake air temperature matches coolant scaling`() {
        assertDecoded(25.0, decode(0x0F, 0x41))
    }

    @Test
    fun `fuel level is a percentage`() {
        assertDecoded(68.2, decode(0x2F, 0xAE), 0.1)
    }

    @Test
    fun `timing advance is signed around 64 degrees`() {
        // A/2 - 64: 0x80 -> 64 - 64 = 0
        assertDecoded(0.0, decode(0x0E, 0x80))
        assertDecoded(10.0, decode(0x0E, 0x94))
    }

    @Test
    fun `oxygen sensor voltage divides by 200`() {
        assertDecoded(0.45, decode(0x14, 0x5A), 0.001)
    }

    // ------------------------------------------------------------------ integrity rules

    @Test
    fun `oxygen sensor pids map to distinct positions across both banks`() {
        // Regression: an earlier index formula stepped banks by two, so 0x16/0x17 were created
        // twice and two positions were never polled.
        val expected = mapOf(
            0x14 to "O2 B1S1",
            0x15 to "O2 B1S2",
            0x16 to "O2 B1S3",
            0x17 to "O2 B1S4",
            0x18 to "O2 B2S1",
            0x19 to "O2 B2S2",
            0x1A to "O2 B2S3",
            0x1B to "O2 B2S4",
        )
        expected.forEach { (pid, shortName) ->
            assertEquals("PID %02X".format(pid), shortName, PidRegistry.find(pid)!!.shortName)
        }
        // Every position must be individually reachable.
        assertEquals(8, (0x14..0x1B).mapNotNull { PidRegistry.find(it) }.size)
    }

    @Test
    fun `no decoder fabricates a value from an empty payload`() {
        val fabricated = PidRegistry.all().filter { it.decoder(IntArray(0)) != null }
        assertTrue(
            "Decoders that return a value for an empty payload: ${fabricated.map { it.hex }}",
            fabricated.isEmpty(),
        )
    }

    @Test
    fun `every registered pid has a unique id, request string and formula`() {
        val all = PidRegistry.all()
        val duplicates = all.groupBy { it.pid }.filterValues { it.size > 1 }.keys
        assertTrue("Duplicate PIDs: $duplicates", duplicates.isEmpty())
        all.forEach {
            assertEquals("01" + "%02X".format(it.requestPid), it.request)
            assertTrue("PID ${it.hex} must have a formula", it.formula.isNotEmpty())
        }
    }

    @Test
    fun `imperial conversions exist only where a unit actually differs`() {
        PidRegistry.all().forEach { definition ->
            val imperial = definition.toImperial
            val imperialUnit = definition.imperialUnit
            if (imperial != null) {
                assertNotNull("${definition.hex} has a converter but no imperial unit", imperialUnit)
                assertTrue("${definition.hex} imperial unit must differ from metric", imperialUnit != definition.unit)
            }
        }
    }

    @Test
    fun `imperial conversions produce sane engine values`() {
        assertEquals(212.0, PidRegistry.find(0x05)!!.toImperial!!(100.0), 0.01)   // 100 °C boiling
        assertEquals(62.1, PidRegistry.find(0x0D)!!.toImperial!!(100.0), 0.1)    // 100 km/h
        assertEquals(14.5, PidRegistry.find(0x0B)!!.toImperial!!(100.0), 0.1)    // 100 kPa
        assertNull(PidRegistry.find(0x0C)!!.toImperial)                          // RPM has no imperial form
        assertEquals(Units.RPM, PidRegistry.find(0x0C)!!.unit)
    }
}
