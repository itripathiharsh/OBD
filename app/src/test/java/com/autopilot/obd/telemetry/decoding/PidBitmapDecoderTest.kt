package com.autopilot.obd.telemetry.decoding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Support-bitmap tests.
 *
 * A misread bitmap silently removes parameters from every dashboard, or worse, polls PIDs the ECU
 * does not implement. These tests pin the bit order (A holds the lowest PIDs) and, critically, the
 * chaining rule that keeps the scheduler polling the 0x41-0x60 range.
 */
class PidBitmapDecoderTest {

    @Test
    fun `bit 7 of byte A is the first pid in the range`() {
        // A = 0x80 -> PID 0x01 only.
        assertEquals(setOf(0x01), PidBitmapDecoder.decode(0x00, intArrayOf(0x80, 0x00, 0x00, 0x00)))
    }

    @Test
    fun `bit 0 of byte A is pid 08`() {
        assertEquals(setOf(0x08), PidBitmapDecoder.decode(0x00, intArrayOf(0x01, 0x00, 0x00, 0x00)))
    }

    @Test
    fun `byte order runs A B C D across the range`() {
        // 0x01 (A bit7), 0x09 (B bit7), 0x11 (C bit7), 0x19 (D bit7)
        val pids = PidBitmapDecoder.decode(0x00, intArrayOf(0x80, 0x80, 0x80, 0x80))
        assertEquals(setOf(0x01, 0x09, 0x11, 0x19), pids)
    }

    @Test
    fun `a realistic supported bitmap decodes to the expected core pids`() {
        // A=F8 -> 01,02,03,04,05 ; B=18 -> 0C,0D ; C=00 ; D=00  (plus 0x20 chaining bit is absent)
        val pids = PidBitmapDecoder.decode(0x00, intArrayOf(0xF8, 0x18, 0x00, 0x00))
        assertEquals(setOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x0C, 0x0D), pids)
    }

    @Test
    fun `discovery continues when the next range bit is advertised`() {
        // Bit 0 of D is PID 0x20 -> "more PIDs beyond 0x20".
        val data = intArrayOf(0x00, 0x00, 0x00, 0x01)
        assertTrue(PidBitmapDecoder.hasNextRange(0x00, data))
    }

    @Test
    fun `discovery stops when the next range bit is absent`() {
        assertFalse(PidBitmapDecoder.hasNextRange(0x00, intArrayOf(0x00, 0x00, 0x00, 0x00)))
    }

    @Test
    fun `range chaining reaches the 0x40 range that holds PID 42 module voltage`() {
        // This is the regression that previously stopped polling at 0x20 and hid module voltage.
        assertEquals(0x20, PidBitmapDecoder.nextRangeBase(0x00))
        assertEquals(0x40, PidBitmapDecoder.nextRangeBase(0x20))
        assertEquals(0x60, PidBitmapDecoder.nextRangeBase(0x40))

        // 0x40 bitmap: PIDs 0x41..0x60, so 0x42 -> bit index 1 -> bit 6 of A.
        val data = intArrayOf(0x40, 0x00, 0x00, 0x00)
        assertTrue(0x42 in PidBitmapDecoder.decode(0x40, data))
    }

    @Test
    fun `next range base is null past the last standard range`() {
        assertEquals(0xE0, PidBitmapDecoder.nextRangeBase(0xC0))
        assertNull(PidBitmapDecoder.nextRangeBase(0xE0))
    }

    @Test
    fun `a short bitmap yields nothing rather than a partial guess`() {
        assertTrue(PidBitmapDecoder.decode(0x00, intArrayOf(0xFF, 0xFF)).isEmpty())
        assertTrue(PidBitmapDecoder.decode(0x00, IntArray(0)).isEmpty())
    }

    @Test
    fun `describe renders a readable bit pattern for diagnostics`() {
        assertEquals("11111000 00011000 00000000 00000000",
            PidBitmapDecoder.describe(intArrayOf(0xF8, 0x18, 0x00, 0x00)))
    }
}
