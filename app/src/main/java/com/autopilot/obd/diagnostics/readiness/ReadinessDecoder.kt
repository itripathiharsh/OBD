package com.autopilot.obd.diagnostics.readiness

import com.autopilot.obd.diagnostics.dtc.MonitorKey
import com.autopilot.obd.diagnostics.dtc.MonitorResult
import com.autopilot.obd.diagnostics.dtc.Readiness

/**
 * Decodes Mode 01 PID 01 (monitor status since DTCs cleared) per SAE J1979 / ISO 15031-5.
 *
 *  A: bit 7 = MIL, bits 0-6 = confirmed DTC count
 *  B: bit 0 misfire supported, bit 1 fuel system supported, bit 2 components supported,
 *     bit 3 ignition type (0 = spark, 1 = compression),
 *     bit 4 misfire incomplete, bit 5 fuel system incomplete, bit 6 components incomplete
 *  C: *supported* flags for the non-continuous monitors
 *  D: *incomplete* flags for the same monitors (1 = test not completed)
 *
 * Spark ignition C/D bits: 0 catalyst, 1 heated catalyst, 2 EVAP, 3 secondary air, 4 A/C refrigerant,
 * 5 oxygen sensor, 6 oxygen sensor heater, 7 EGR.
 * Compression ignition C/D bits: 0 NMHC catalyst, 1 NOx/SCR, 3 boost pressure, 5 exhaust gas sensor,
 * 6 PM filter, 7 EGR/VVT (bits 2 and 4 are reserved).
 */
object ReadinessDecoder {

    private val continuous = listOf(
        Triple(MonitorKey.MISFIRE, 0, 4),
        Triple(MonitorKey.FUEL_SYSTEM, 1, 5),
        Triple(MonitorKey.COMPONENTS, 2, 6),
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
        MonitorKey.BOOST_PRESSURE to 3,
        MonitorKey.EXHAUST_GAS_SENSOR to 5,
        MonitorKey.PM_FILTER to 6,
        MonitorKey.EGR_VVT to 7,
    )

    /** Combines several modules: a monitor is ready only when every module that has it says so. */
    fun merge(all: List<Readiness>): Readiness {
        val usable = all.filter { it.available }
        // The gearbox module can answer without any monitor; the engine module is the one with the most.
        val main = usable.maxByOrNull { it.supported.size } ?: return Readiness.Unavailable
        return main.copy(monitors = main.monitors.map { m ->
            val same = usable.filter { it.sparkIgnition == main.sparkIgnition }.flatMap { it.supported }.filter { it.key == m.key }
            if (same.isEmpty()) m else m.copy(available = true, complete = same.all { it.complete })
        })
    }

    /** [bytes] must be the four payload bytes from PID 01 (A, B, C, D). */
    fun decode(bytes: IntArray): Readiness {
        if (bytes.size < 4) {
            return Readiness(monitors = emptyList(), sparkIgnition = true, available = false)
        }
        val b = bytes[1]
        val c = bytes[2]
        val d = bytes[3]
        val spark = (b and 0x08) == 0
        val monitors = mutableListOf<MonitorResult>()

        for ((key, supportedBit, incompleteBit) in continuous) {
            monitors += MonitorResult(
                key = key,
                available = (b and (1 shl supportedBit)) != 0,
                complete = (b and (1 shl incompleteBit)) == 0,
            )
        }

        val nonContinuous = if (spark) sparkNonContinuous else compressionNonContinuous
        for ((key, bit) in nonContinuous) {
            monitors += MonitorResult(
                key = key,
                available = (c and (1 shl bit)) != 0,
                complete = (d and (1 shl bit)) == 0,
            )
        }

        return Readiness(monitors = monitors, sparkIgnition = spark, available = true)
    }
}
