package com.autopilot.obd.diagnostics.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorTestParseTest {

    private fun hex(s: String) = s.split(" ").filter { it.isNotBlank() }.map { it.toInt(16) }.toIntArray()

    @Test
    fun parsesCanRecordsAndJudgesOnRawLimits() {
        // 46 | MID 01 TID 80 UASID 0A V=0x0190 MIN=0x0000 MAX=0x03E8 | MID 21 TID 80 UASID 24 V=0x0500 MIN=0x0000 MAX=0x0400
        val tests = MonitorTestService.parseRecords(hex("46 01 80 0A 01 90 00 00 03 E8 21 80 24 05 00 00 00 04 00"))
        assertEquals(2, tests.size)
        val o2 = tests[0]
        assertEquals(0x01, o2.mid)
        assertEquals(0x190, o2.rawValue)
        assertTrue(o2.passed)
        val cat = tests[1]
        assertEquals(0x21, cat.mid)
        assertFalse(cat.passed)
    }

    @Test
    fun signedUasidIsTwosComplement() {
        // UASID 0x81 is a signed count: 0xFFFE = -2, limits -10..10.
        val t = MonitorTestService.parseRecords(hex("46 A2 0B 81 FF FE FF F6 00 0A")).single()
        assertEquals(-2, t.rawValue)
        assertEquals(-10, t.rawMin)
        assertTrue(t.passed)
    }

    @Test
    fun truncatedRecordIsIgnored() {
        assertTrue(MonitorTestService.parseRecords(hex("46 01 80 0A 01 90")).isEmpty())
    }
}
