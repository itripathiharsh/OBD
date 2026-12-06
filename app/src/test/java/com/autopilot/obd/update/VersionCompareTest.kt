package com.autopilot.obd.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionCompareTest {
    @Test
    fun newerVersionsAreDetected() {
        assertTrue(VersionCompare.isNewer("v1.1.0-debug", "1.0.0-debug"))
        assertTrue(VersionCompare.isNewer("1.0.1", "1.0.0"))
        assertTrue(VersionCompare.isNewer("1.10.0", "1.9.3"))
        assertTrue(VersionCompare.isNewer("2.0", "1.9.9"))
    }

    @Test
    fun sameOrOlderIsNotAnUpdate() {
        assertFalse(VersionCompare.isNewer("v1.0.0-debug", "1.0.0-debug"))
        assertFalse(VersionCompare.isNewer("1.0", "1.0.0"))
        assertFalse(VersionCompare.isNewer("0.9.9", "1.0.0"))
    }

    @Test
    fun tagPrefixIsStripped() {
        assertEquals("1.2.0-debug", VersionCompare.versionOf("v1.2.0-debug"))
    }
}
