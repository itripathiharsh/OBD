package com.autopilot.obd.diagnostics.readiness

import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.Readiness

/**
 * Is the car's own emissions self-check in order right now?
 *
 * Uses the US EPA plug-in rule: MIL off, no confirmed codes, and at most one incomplete monitor (two
 * for model years 1996-2000). India's PUC test measures exhaust gas or smoke at the tailpipe and does
 * not read OBD data, so a good result here is a useful sign and never a PUC prediction.
 */
data class InspectionCheck(val passed: Boolean?, val label: String, val detail: String)

data class InspectionVerdict(val ready: Boolean?, val headline: String, val checks: List<InspectionCheck>)

object InspectionReadiness {
    const val SCOPE = "Uses the US plug-in inspection rule: light off, no confirmed codes, at most one incomplete monitor. " +
        "India's PUC test measures exhaust gas or smoke instead, so this does not predict a PUC result."

    fun evaluate(
        scan: DtcScan?,
        readiness: Readiness,
        modelYear: Int?,
        warmupsSinceClear: Double?,
        kmSinceClear: Double?,
    ): InspectionVerdict {
        if (scan == null) return InspectionVerdict(null, "Run a scan to see the car's self-checks", emptyList())
        val allowed = if (modelYear != null && modelYear in 1996..2000) 2 else 1
        val checks = buildList {
            add(InspectionCheck(scan.milOn?.not(), "Check-engine light off", when (scan.milOn) {
                true -> "The car is asking for the light to be on."
                false -> "The light is off."
                null -> "The car did not report the light. Scan again."
            }))
            add(
                InspectionCheck(
                    if (scan.stored.isNotEmpty()) false else if (scan.storedRead == CodeRead.OK) true else null,
                    "No confirmed codes",
                    when {
                        scan.stored.isNotEmpty() -> "${scan.stored.size} stored code(s): ${scan.stored.joinToString { it.code }}."
                        scan.storedRead == CodeRead.OK -> "No stored codes."
                        else -> "Stored codes could not be read. Scan again."
                    },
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
            true -> if (checks.any { it.passed == false }) "Self-checks pass, but codes were cleared recently" else "Self-checks pass"
            false -> "Self-checks do not pass"
            null -> "Partly checked"
        }
        return InspectionVerdict(ready, headline, checks)
    }
}
