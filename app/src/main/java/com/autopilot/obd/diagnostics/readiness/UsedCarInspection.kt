package com.autopilot.obd.diagnostics.readiness

import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.Readiness
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Used-car inspection in three guided steps. Each check answers a buyer's question:
 *
 *  1. History: were codes cleared recently to hide a fault? (PID 31 distance and PID 30 warm-ups
 *     since clear, incomplete monitors, permanent codes without stored codes, distance with MIL on.)
 *  2. Start: is the battery healthy? (cranking dip, resting voltage)
 *  3. Warm idle: is the engine healthy? (fuel-trim stability, idle smoothness, charging)
 *
 * [InspectionCheck.passed] is null when the car did not give us the data.
 */
object UsedCarInspection {

    data class Step(val title: String, val instruction: String, val checks: List<InspectionCheck>)

    fun history(scan: DtcScan?, readiness: Readiness, kmSinceClear: Double?, warmupsSinceClear: Double?, kmWithMil: Double?): Step {
        val checks = buildList {
            add(
                when {
                    kmSinceClear == null -> InspectionCheck(null, "Codes cleared recently?", "This car does not report distance since codes were cleared (PID 31).")
                    kmSinceClear < 100 -> InspectionCheck(false, "Codes cleared recently", "Only ${kmSinceClear.roundToInt()} km since the fault memory was cleared. Sellers sometimes clear codes to hide a fault; ask why.")
                    else -> InspectionCheck(true, "No recent code clear", "${kmSinceClear.roundToInt()} km since the fault memory was last cleared.")
                },
            )
            warmupsSinceClear?.let { w ->
                add(InspectionCheck(w >= 10, "Warm-ups since clear", "${w.roundToInt()} engine warm-ups since the last clear" + if (w < 10) ": very recent." else "."))
            }
            if (scan == null) {
                add(InspectionCheck(null, "Trouble codes", "Run the scan in this step."))
            } else {
                add(when {
                    scan.stored.isNotEmpty() -> InspectionCheck(false, "Stored codes", "${scan.stored.size}: ${scan.stored.joinToString { it.code }}. Get them explained before buying.")
                    scan.storedRead != CodeRead.OK -> InspectionCheck(null, "Stored codes", "Could not be read. Scan again; do not treat this as clean.")
                    scan.milOn == true -> InspectionCheck(false, "Stored codes", "None listed, yet the car asks for the check-engine light to be on.")
                    else -> InspectionCheck(true, "Stored codes", "None stored.")
                })
                if (scan.milOn == null) add(InspectionCheck(null, "Check-engine light", "The car did not report the light."))
                add(when {
                    scan.pending.isNotEmpty() -> InspectionCheck(false, "Pending codes", "${scan.pending.joinToString { it.code }}: a fault is developing but not yet confirmed.")
                    scan.pendingRead == CodeRead.OK -> InspectionCheck(true, "Pending codes", "None pending.")
                    scan.pendingRead == CodeRead.UNSUPPORTED -> InspectionCheck(null, "Pending codes", "This car does not offer pending codes.")
                    else -> InspectionCheck(null, "Pending codes", "Could not be read. Scan again.")
                })
                if (scan.permanent.isNotEmpty()) {
                    add(InspectionCheck(false, "Permanent codes",
                        "${scan.permanent.joinToString { it.code }}" + if (scan.stored.isEmpty()) ": the ECU still remembers faults that were cleared." else "."))
                }
            }
            if (readiness.available) {
                val open = readiness.incompleteCount
                add(InspectionCheck(open <= 1, "Emission monitors", if (open <= 1) "Monitors complete." else "$open monitors incomplete: typical right after a code clear or battery disconnect."))
            }
            kmWithMil?.takeIf { it > 0 }?.let { add(InspectionCheck(false, "Driven with warning light", "${it.roundToInt()} km driven with the check-engine light on.")) }
        }
        return Step("History", "Ignition on (engine can be off). Run the scan.", checks)
    }

    fun start(d: DerivedMetrics): Step {
        val checks = buildList {
            add(
                when (val v = d.restingV) {
                    null -> InspectionCheck(null, "Battery at rest", "Needs module voltage with the engine off.")
                    else -> InspectionCheck(v >= 12.2, "Battery at rest", "%.2f V ".format(v) + if (v >= 12.4) "(charged)." else if (v >= 12.2) "(partly discharged)." else "(discharged or weak).")
                },
            )
            add(
                when (val v = d.crankingMinV) {
                    null -> InspectionCheck(null, "Cranking dip", "Start the engine with the app connected to capture this.")
                    else -> InspectionCheck(v >= 9.6, "Cranking dip", "Lowest %.1f V while starting ".format(v) + if (v >= 10.0) "(healthy)." else if (v >= 9.6) "(borderline)." else "(battery weak: below 9.6 V).")
                },
            )
        }
        return Step("Start", "Switch the engine off, wait 10 s, then start it while watching this screen.", checks)
    }

    fun warmIdle(d: DerivedMetrics, coolantC: Double?): Step {
        val checks = buildList {
            val warm = coolantC != null && coolantC >= 70
            if (!warm) add(InspectionCheck(null, "Warm engine", "Coolant ${coolantC?.roundToInt() ?: "?"} °C: let it reach 70 °C for meaningful results."))
            val trims = listOfNotNull(d.trimIdleB1, d.trimIdleB2)
            add(
                if (trims.isEmpty()) InspectionCheck(null, "Fuel trims at idle", "Needs a warm idle with fuel-trim data.")
                else {
                    val worst = trims.maxBy { abs(it) }
                    InspectionCheck(abs(worst) <= 10, "Fuel trims at idle", "%+.0f%% ".format(worst) + when {
                        abs(worst) <= 10 -> "(normal: within ±10%)."
                        abs(worst) <= 20 -> if (worst > 0) "(lean: possible vacuum leak)." else "(rich: possible leaking injector or sensor fault)."
                        else -> "(far out of range: mixture fault)."
                    })
                },
            )
            val sd = d.idleRpmStdDev
            add(
                if (sd == null) InspectionCheck(null, "Idle smoothness", "Needs about a minute of idle.")
                else InspectionCheck(sd <= 50, "Idle smoothness", "RPM varies ±${sd.roundToInt()} " + if (sd <= 25) "(smooth)." else if (sd <= 50) "(acceptable)." else "(rough: check mounts, plugs, throttle body)."),
            )
            d.chargingAvgV?.let { v ->
                add(InspectionCheck(v in 13.2..14.8, "Charging", "%.2f V with the engine running ".format(v) + if (v in 13.2..14.8) "(normal)." else "(out of range)."))
            }
        }
        return Step("Warm idle", "Let the engine idle for 2 minutes without touching the pedal.", checks)
    }

    fun summary(steps: List<Step>): String {
        val all = steps.flatMap { it.checks }
        val failed = all.count { it.passed == false }
        val unknown = all.count { it.passed == null }
        return when {
            failed == 0 && unknown == 0 -> "No red flags found. Still get a mechanic's inspection and check the service history."
            failed == 0 -> "No red flags so far; $unknown check(s) still need data."
            else -> "$failed red flag(s). Ask the seller about them, or have a mechanic look before buying."
        }
    }
}
