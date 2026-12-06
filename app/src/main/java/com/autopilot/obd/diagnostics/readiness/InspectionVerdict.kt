package com.autopilot.obd.diagnostics.readiness

import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.Readiness

/**
 * Would this car pass an OBD-based emissions check right now?
 *
 * Mirrors the common plug-in inspection rule (US EPA style, used by many programmes): MIL off, no
 * confirmed codes, and at most one incomplete monitor (two for model years 1996-2000). Local rules
 * vary, so the result is phrased as a readiness check, not a guarantee.
 */
data class InspectionCheck(val passed: Boolean?, val label: String, val detail: String)

data class InspectionVerdict(val ready: Boolean?, val headline: String, val checks: List<InspectionCheck>)

object InspectionReadiness {
    fun evaluate(
        scan: DtcScan?,
        readiness: Readiness,
        modelYear: Int?,
        warmupsSinceClear: Double?,
        kmSinceClear: Double?,
    ): InspectionVerdict {
        if (scan == null) return InspectionVerdict(null, "Run a scan to check inspection readiness", emptyList())
        val allowed = if (modelYear != null && modelYear in 1996..2000) 2 else 1
        val checks = buildList {
            add(InspectionCheck(!scan.milOn, "Check-engine light off", if (scan.milOn) "The MIL is commanded on." else "The MIL is off."))
            add(
                InspectionCheck(
                    scan.stored.isEmpty(),
                    "No confirmed codes",
                    if (scan.stored.isEmpty()) "No stored codes." else "${scan.stored.size} stored code(s): ${scan.stored.joinToString { it.code }}.",
                ),
            )
            if (readiness.available) {
                val open = readiness.supported.filter { !it.complete }
                add(
                    InspectionCheck(
                        open.size <= allowed,
                        "Monitors ready",
                        if (open.isEmpty()) "All ${readiness.supported.size} supported monitors complete."
                        else "${open.size} incomplete (${open.joinToString { it.key.label }}); up to $allowed allowed.",
                    ),
                )
            } else {
                add(InspectionCheck(null, "Monitors ready", "Readiness not reported by this vehicle."))
            }
            if (warmupsSinceClear != null || kmSinceClear != null) {
                val recent = (warmupsSinceClear ?: 99.0) < 3 || (kmSinceClear ?: 999.0) < 50
                add(
                    InspectionCheck(
                        !recent,
                        "Codes not recently cleared",
                        buildString {
                            append(listOfNotNull(warmupsSinceClear?.let { "${it.toInt()} warm-ups" }, kmSinceClear?.let { "${it.toInt()} km" }).joinToString(" and "))
                            append(" since the last clear.")
                            if (recent) append(" Inspectors often reject cars cleared this recently.")
                        },
                    ),
                )
            }
        }
        val hardFail = checks.any { it.passed == false && it.label != "Codes not recently cleared" }
        val ready = when {
            hardFail -> false
            checks.any { it.passed == null } -> null
            else -> true
        }
        val headline = when (ready) {
            true -> if (checks.any { it.passed == false }) "Likely to pass, but codes were cleared recently" else "Likely to pass an OBD inspection"
            false -> "Not ready for an OBD inspection"
            null -> "Partly checked"
        }
        return InspectionVerdict(ready, headline, checks)
    }
}
