package com.autopilot.obd.diagnostics.dtc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DTC decoding tests.
 *
 * Real transcripts differ by protocol: CAN replies carry a count byte, older K-line replies pad to
 * six bytes per frame. Both must decode identically, and padding must never become a code.
 */
class DtcParserTest {

    @Test
    fun `decodes a CAN reply with a count byte`() {
        // 43 02 01 33 81 20 = count 2, then P0133 and B0120 (a body code from a shared CAN bus).
        val codes = DtcParser.parse(0x03, intArrayOf(0x43, 0x02, 0x01, 0x33, 0x81, 0x20))
        assertEquals(listOf("P0133", "B0120"), codes.map { it.code })
    }

    @Test
    fun `decodes a zero padded six byte block`() {
        val codes = DtcParser.parse(0x03, intArrayOf(0x43, 0x01, 0x33, 0x00, 0x00, 0x00, 0x00))
        assertEquals(listOf("P0133"), codes.map { it.code })
    }

    @Test
    fun `ignores zero padding so it never becomes P0000`() {
        val codes = DtcParser.parse(0x03, intArrayOf(0x43, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        assertTrue(codes.isEmpty())
    }

    @Test
    fun `decodes a misfire code with its library description`() {
        val codes = DtcParser.parse(0x03, intArrayOf(0x43, 0x01, 0x03, 0x03))
        assertEquals("P0303", codes[0].code)
        assertTrue(codes[0].isGenericDefinition)
        assertTrue(codes[0].standardDescription!!.contains("misfire", ignoreCase = true))
    }

    @Test
    fun `unknown codes keep the code but report no generic description`() {
        // P3ABC has no entry in the generic library.
        val codes = DtcParser.parse(0x03, intArrayOf(0x43, 0x3A, 0xBC))
        assertEquals("P3ABC", codes[0].code)
        assertFalse(codes[0].isGenericDefinition)
        assertNull(codes[0].standardDescription)
    }

    @Test
    fun `system is derived from the leading bits`() {
        assertEquals(CodeSystem.POWERTRAIN, DtcParser.decodePair(0x01, 0x33).system) // 00 -> P
        assertEquals(CodeSystem.CHASSIS, DtcParser.decodePair(0x41, 0x33).system)    // 01 -> C
        assertEquals(CodeSystem.BODY, DtcParser.decodePair(0x81, 0x33).system)       // 10 -> B
        assertEquals(CodeSystem.NETWORK, DtcParser.decodePair(0xC1, 0x33).system)    // 11 -> U
    }

    @Test
    fun `generic vs manufacturer classification follows the second bit pair`() {
        assertEquals(CodeType.GENERIC, DtcParser.decodePair(0x01, 0x33).type)
        assertEquals(CodeType.MANUFACTURER, DtcParser.decodePair(0x11, 0x33).type)
        assertEquals(CodeType.MANUFACTURER, DtcParser.decodePair(0x31, 0x33).type)
    }

    @Test
    fun `a reply for a different service is rejected`() {
        // Service 07 payload passed to a service 03 parse must not be reinterpreted.
        assertTrue(DtcParser.parse(0x03, intArrayOf(0x47, 0x01, 0x33)).isEmpty())
    }

    @Test
    fun `duplicate codes are collapsed`() {
        val codes = DtcParser.parse(0x03, intArrayOf(0x43, 0x01, 0x33, 0x01, 0x33))
        assertEquals(1, codes.size)
    }

    @Test
    fun `pending codes use service 07 echoing 47`() {
        val codes = DtcParser.parse(0x07, intArrayOf(0x47, 0x01, 0x71))
        assertEquals(listOf("P0171"), codes.map { it.code })
    }

    @Test
    fun `permanent codes use service 0A echoing 4A`() {
        // 4A <count=1> <P0303>
        val codes = DtcParser.parse(0x0A, intArrayOf(0x4A, 0x01, 0x03, 0x03))
        assertEquals(listOf("P0303"), codes.map { it.code })
    }
}
