package com.autopilot.obd.diagnostics.readiness

import com.autopilot.obd.diagnostics.dtc.MonitorKey
import com.autopilot.obd.diagnostics.dtc.MonitorResult
import com.autopilot.obd.diagnostics.dtc.Readiness

/**
 * Decodes mode 01 PID 01 bytes B..D into readiness monitor states.
 *
 * Byte layout (SAE J1979):
 *  A: bit 7 = MIL, bits 0-6 = DTC count
 *  B: bits 0-6 = enabled/complete/incomplete for the *spark ignition* (or compression if bit 3 of C is 0) monitors
 *  C: as above, plus bit 3 selects compression ignition context
 *  D: availability flags for the monitors described in B/C
 *
 * Monitors: misfire, fuel system, components; then catalyst, heated catalyst, EVAP, secondary air,
 * A/C refrigerant, oxygen sensor, oxygen sensor heater, EGR.
 */
object ReadinessDecoder {

    private val continuous = listOf(
        MonitorKey.MISFIRE to 0,
        MonitorKey.FUEL_SYSTEM to 1,
        MonitorKey.COMPONENTS to 2,
    )

    private val sparkNonContinuous = listOf(
        MonitorKey.CATALYST to 0,
        MonitorKey.HEATED_CATALYST to 1,
        MonitorKey.EVAPORATIVE to 2,
        MonitorKey.SECONDARY_AIR to 3,
        MonitorKey.AC_REFRIGERANT to 4,
        MonitorKey.OXYGEN_SENSOR to 5,
        MonitorKey.OXYGEN_HEATER to 6,
        MonitorKey.EGR to 7,
    )

    private val compressionNonContinuous = listOf(
        MonitorKey.NMHC_CATALYST to 0,
        MonitorKey.NOX_SCR to 1,
        MonitorKey.NMHC_ADSORBER to 2,
        MonitorKey.PM_FILTER to 3,
        MonitorKey.EGR_VVT to 5,
        MonitorKey.BOOST_PRESSURE to 6,
        MonitorKey.EXHAUST_GAS_SENSOR to 7,
    )

    /**
     * [bytes] must be the four payload bytes from PID 01 (A = first, B, C, D).
     */
    fun decode(bytes: IntArray): Readiness {
        if (bytes.size < 4) {
            return Readiness(monitors = emptyList(), sparkIgnition = true, available = false)
        }
        val b = bytes[1]
        val c = bytes[2]
        val d = bytes[3]
        val spark = (c and 0x08) == 0
        val monitors = mutableListOf<MonitorResult>()

        for ((key, bit) in continuous) {
            monitors += MonitorResult(
                key = key,
                available = true,
                complete = (b and (1 shl bit)) == 0,
            )
        }

        val nonContinuous = if (spark) sparkNonContinuous else compressionNonContinuous
        for ((key, bit) in nonContinuous) {
            val available = (d and (1 shl bit)) != 0
            val incomplete = (c and (1 shl bit)) != 0
            monitors += MonitorResult(key = key, available = available, complete = !incomplete)
        }

        return Readiness(monitors = monitors, sparkIgnition = spark, available = true)
    }
}
