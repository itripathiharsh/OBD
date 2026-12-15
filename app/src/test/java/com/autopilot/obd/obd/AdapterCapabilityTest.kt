package com.autopilot.obd.obd

import com.autopilot.obd.obd.services.AdapterCapability
import com.autopilot.obd.obd.services.AdapterCapability.Feature
import com.autopilot.obd.obd.services.AdapterCapability.Level
import com.autopilot.obd.obd.services.AdapterCapability.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterCapabilityTest {
    private fun input(
        firmware: String? = "ELM327 v2.1",
        warnings: List<String> = emptyList(),
        polls: Long = 200,
        failed: Long = 0,
        latency: Long? = 50,
        speedGap: Long? = 500,
    ) = AdapterCapability.Input(firmware, warnings, polls, failed, latency, speedGap)

    @Test fun fastCleanAdapterIsHighEndWithEverythingOn() {
        val r = AdapterCapability.assess(input())
        assertEquals(Tier.HIGH, r.tier)
        assertTrue(r.features.all { it.level == Level.ON })
    }

    @Test fun stnChipIsHighEndEvenBeforeMeasuring() {
        assertEquals(Tier.HIGH, AdapterCapability.assess(input(firmware = "OBDLink MX+ STN2255", polls = 0)).tier)
    }

    @Test fun nothingIsJudgedBeforeEnoughPolls() {
        val r = AdapterCapability.assess(input(polls = 5, latency = 400))
        assertEquals(Tier.UNKNOWN, r.tier)
        assertEquals(Level.ON, r.state(Feature.DRIVING_EVENTS).level)
    }

    @Test fun v15BannerIsACloneAndLimitsLongReplies() {
        val r = AdapterCapability.assess(input(firmware = "ELM327 v1.5", latency = 150))
        assertEquals(Tier.STANDARD, r.tier)
        assertEquals(Level.LIMITED, r.state(Feature.MAKER_CODES).level)
        assertEquals(Level.LIMITED, r.state(Feature.MONITOR_TESTS).level)
        assertTrue(r.summary.contains("v1.5"))
    }

    @Test fun refusedHeadersTurnMakerCodesOff() {
        val r = AdapterCapability.assess(input(warnings = listOf("Adapter rejected ATH0 (headers).")))
        assertFalse(r.allows(Feature.MAKER_CODES))
    }

    @Test fun gearTimingNeedsFrequentSpeedReadings() {
        assertEquals(Level.ON, AdapterCapability.assess(input(speedGap = 500)).state(Feature.GEAR_SHIFTS).level)
        assertEquals("rev-matching needs faster readings", Level.LIMITED, AdapterCapability.assess(input(speedGap = 1_200)).state(Feature.GEAR_SHIFTS).level)
        assertEquals(Level.OFF, AdapterCapability.assess(input(speedGap = 2_000)).state(Feature.GEAR_SHIFTS).level)
        assertEquals(Level.OFF, AdapterCapability.assess(input(speedGap = null)).state(Feature.GEAR_SHIFTS).level)
    }

    @Test fun slowSpeedReadingsTurnDrivingEventsOff() {
        assertEquals(Level.LIMITED, AdapterCapability.assess(input(speedGap = 2_000)).state(Feature.DRIVING_EVENTS).level)
        assertEquals(Level.OFF, AdapterCapability.assess(input(speedGap = 3_000)).state(Feature.DRIVING_EVENTS).level)
        assertEquals(Level.OFF, AdapterCapability.assess(input(speedGap = null)).state(Feature.DRIVING_EVENTS).level)
    }

    @Test fun slowOrFailingLinkIsBasic() {
        assertEquals(Tier.BASIC, AdapterCapability.assess(input(latency = 400)).tier)
        val failing = AdapterCapability.assess(input(polls = 100, failed = 30, latency = 100))
        assertEquals(Tier.BASIC, failing.tier)
        assertEquals(Level.LIMITED, failing.state(Feature.MONITOR_TESTS).level)
    }
}
