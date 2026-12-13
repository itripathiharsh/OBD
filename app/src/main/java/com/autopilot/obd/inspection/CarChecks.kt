package com.autopilot.obd.inspection

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.Finding
import com.autopilot.obd.analysis.FindingSeverity
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.SystemArea
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcInterpreter
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.diagnostics.dtc.Urgency
import com.autopilot.obd.diagnostics.monitor.MonitorTestReport
import com.autopilot.obd.vehicle.vin.Vin
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Everything the connected car told us that matters to a buyer. Null means it was not reported or not read yet. */
data class CarData(
    val scan: DtcScan? = null,
    val readiness: Readiness = Readiness.Unavailable,
    val monitorTests: MonitorTestReport? = null,
    val kmSinceClear: Double? = null,
    val warmupsSinceClear: Double? = null,
    val minutesSinceClear: Double? = null,
    val kmWithMil: Double? = null,
    val odometerKm: Double? = null,
    val engineHours: Double? = null,
    val coolantC: Double? = null,
    val vin: String? = null,
    /** PIDs this car supports; empty when unknown. Separates "cannot" from "not yet". */
    val supported: Set<Int> = emptySet(),
    val analysis: AnalysisSnapshot = AnalysisSnapshot(),
)

/** The automatic half of the inspection. Each function judges one thing and says what it saw. */
object CarChecks {
    const val CODES = "car.codes"
    const val PENDING = "car.pending"
    const val CLEARED = "car.cleared"
    const val MIL_KM = "car.milkm"
    const val MONITORS = "car.monitors"
    const val SELF_TESTS = "car.selftests"
    const val REST = "car.rest"
    const val CRANK = "car.crank"
    const val CHARGING = "car.charging"
    const val TRIMS = "car.trims"
    const val IDLE = "car.idle"
    const val COOLING = "car.cooling"
    const val WARNINGS = "car.warnings"
    const val VIN = "car.vin"
    const val ODOMETER = "car.odometer"
    const val DRIVE_COOLING = "drive.cooling"
    const val DRIVE_WARNINGS = "drive.warnings"
    const val DRIVE_CODES = "drive.codes"
    const val DRIVE_SLIP = "drive.slip"

    private data class Spec(val id: String, val section: Section, val step: InspectionStep, val title: String, val weight: Int, val waiting: String)

    /** Every automatic check, so that one which was never reached still counts as "not checked". */
    private val specs = listOf(
        Spec(VIN, Section.PAPERS, InspectionStep.START, "VIN matches the papers", 3, "Needs the chassis number from the RC, typed in the car details, and the car connected."),
        Spec(ODOMETER, Section.PAPERS, InspectionStep.START, "Odometer is plausible", 2, "Needs the dashboard kilometres, typed in the car details, and the car connected."),
        Spec(CODES, Section.ENGINE, InspectionStep.START, "Stored fault codes", 3, "Run the scan."),
        Spec(PENDING, Section.ENGINE, InspectionStep.START, "Faults building up", 2, "Run the scan."),
        Spec(CLEARED, Section.ENGINE, InspectionStep.START, "Codes cleared recently", 3, "Run the scan."),
        Spec(MIL_KM, Section.ENGINE, InspectionStep.START, "Driven with the warning light on", 1, "Connect to the car."),
        Spec(MONITORS, Section.ENGINE, InspectionStep.START, "Self-checks finished", 1, "Run the scan."),
        Spec(SELF_TESTS, Section.ENGINE, InspectionStep.START, "Self-test results", 1, "Run the scan."),
        Spec(REST, Section.BATTERY, InspectionStep.START, "Battery at rest", 2, "Keep the ignition on with the engine off for a few seconds."),
        Spec(CRANK, Section.BATTERY, InspectionStep.START, "Battery while starting", 2, "Start the engine with this page open."),
        Spec(CHARGING, Section.BATTERY, InspectionStep.IDLE, "Charging", 3, "Needs the engine running for a minute."),
        Spec(COOLING, Section.ENGINE, InspectionStep.IDLE, "Engine temperature", 2, "Let the engine warm up to 80 °C."),
        Spec(TRIMS, Section.ENGINE, InspectionStep.IDLE, "Fuel mixture", 2, "Needs a warm engine at idle."),
        Spec(IDLE, Section.ENGINE, InspectionStep.IDLE, "Idle smoothness", 2, "Needs about a minute of idle."),
        Spec(WARNINGS, Section.ENGINE, InspectionStep.IDLE, "Other engine warnings", 2, "Needs two minutes with the engine running."),
        Spec(DRIVE_COOLING, Section.DRIVE, InspectionStep.DRIVE, "Temperature while driving", 3, "Start the test drive."),
        Spec(DRIVE_WARNINGS, Section.DRIVE, InspectionStep.DRIVE, "Warnings while driving", 2, "Start the test drive."),
        Spec(DRIVE_CODES, Section.DRIVE, InspectionStep.DRIVE, "New codes after the drive", 2, "Finish the test drive to scan again."),
        Spec(DRIVE_SLIP, Section.DRIVE, InspectionStep.DRIVE, "Clutch slip signs", 1, "Start the test drive."),
    )
    private val byId = specs.associateBy { it.id }

    fun make(id: String, status: CheckStatus, detail: String, action: String = "", critical: Boolean = false): Check {
        val s = byId.getValue(id)
        return Check(id, s.section, s.step, s.title, status, detail, CheckSource.CAR, critical, s.weight, action)
    }

    /** All automatic checks: results from [known], and "not checked" for the rest. */
    fun all(known: Map<String, Check>): List<Check> = specs.map { known[it.id] ?: make(it.id, CheckStatus.NOT_CHECKED, it.waiting) }

    /** New results win, but "not yet" never erases something that was already measured. */
    fun merge(known: Map<String, Check>, fresh: List<Check>): Map<String, Check> {
        val out = known.toMutableMap()
        for (c in fresh) {
            val old = out[c.id]
            if (c.status.judged || old == null || !old.status.judged) out[c.id] = c
        }
        return out
    }

    fun forStep(step: InspectionStep, d: CarData, paperVin: String?, dashKm: Double?): List<Check> = when (step) {
        InspectionStep.START -> listOf(vin(d.vin, paperVin), odometer(d, dashKm), codes(d), pending(d), cleared(d), milKm(d), monitors(d), selfTests(d), rest(d), crank(d))
        InspectionStep.IDLE -> listOf(charging(d), cooling(d), trims(d), idle(d), warnings(d))
        else -> emptyList()
    }

    private fun cannot(d: CarData, vararg pids: Int) = d.supported.isNotEmpty() && pids.none { it in d.supported }
    private fun waiting(id: String) = make(id, CheckStatus.NOT_CHECKED, byId.getValue(id).waiting)

    // ------------------------------------------------------------------ identity

    /** [paper] may be the whole number or only its last characters. */
    fun vin(car: String?, paper: String?): Check {
        val c = car?.let(Vin::normalise)?.takeIf { it.length == 17 }
        val p = paper?.let(Vin::normalise).orEmpty()
        return when {
            p.isEmpty() && c != null -> make(VIN, CheckStatus.NOT_CHECKED, "The car reports $c. Type the number from the RC to compare.")
            p.isEmpty() -> waiting(VIN)
            p.length < 5 -> make(VIN, CheckStatus.NOT_CHECKED, "Type at least the last 5 characters from the RC.")
            c == null -> make(VIN, CheckStatus.NOT_AVAILABLE, "This car has not reported a VIN. Compare the stamped number instead.")
            c == p -> make(VIN, CheckStatus.GOOD, "The engine computer reports the same number as the papers.")
            p.length < 17 && c.endsWith(p) -> make(VIN, CheckStatus.GOOD, "The last ${p.length} characters match the engine computer.")
            else -> make(VIN, CheckStatus.PROBLEM, "The engine computer reports $c, the papers say $p.",
                "First check for a typing mistake. If they really differ, the car or its engine computer may come from another vehicle.", critical = true)
        }
    }

    /** Agreement is not proof of a genuine figure. Disagreement is a strong sign of a changed one. */
    fun odometer(d: CarData, dashKm: Double?): Check {
        if (dashKm == null || dashKm <= 0) return waiting(ODOMETER)
        val dash = "%,.0f km".format(dashKm)
        val tolerance = max(50.0, dashKm * 0.01)
        d.odometerKm?.takeIf { it > 0 }?.let { ecu ->
            val e = "%,.0f km".format(ecu)
            return when {
                ecu > dashKm + tolerance -> make(ODOMETER, CheckStatus.PROBLEM, "The dashboard shows $dash but the car's computer has $e.",
                    "The dashboard may have been turned back, or the instrument cluster replaced. Ask for proof.", critical = true)
                ecu < dashKm - tolerance -> make(ODOMETER, CheckStatus.WATCH, "The dashboard shows $dash, the car's computer only $e.",
                    "A control unit may have been replaced. Ask when and why.")
                else -> make(ODOMETER, CheckStatus.GOOD, "Dashboard and car's computer agree ($dash). Still compare with the service records.")
            }
        }
        // The counter stops at 65,535 km, so only values below that say anything.
        d.kmSinceClear?.takeIf { it < 65_535 && it > dashKm + tolerance }?.let {
            return make(ODOMETER, CheckStatus.PROBLEM, "The car has driven %,.0f km since its codes were last cleared, more than the $dash on the dashboard.".format(it),
                "The dashboard figure cannot be right. Ask for proof of the real figure.", critical = true)
        }
        d.engineHours?.takeIf { it >= 100 }?.let { h ->
            val avg = dashKm / h
            if (avg < 12) return make(ODOMETER, CheckStatus.WATCH, "%,.0f engine hours for $dash is only %.0f km/h on average.".format(h, avg),
                "Either the car idled a great deal or it has driven more than the dashboard shows. Check the service records.")
        }
        return if (d.supported.isEmpty()) waiting(ODOMETER)
        else make(ODOMETER, CheckStatus.NOT_AVAILABLE, "This car does not share its odometer. Compare $dash with the service records.")
    }

    // ------------------------------------------------------------------ fault memory

    fun codes(d: CarData): Check {
        val scan = d.scan ?: return waiting(CODES)
        val diesel = d.analysis.context.fuel.takeIf { it != FuelKind.UNKNOWN }?.let { it == FuelKind.DIESEL }
        val found = (scan.stored + scan.permanent).distinctBy { it.code }
        if (found.isNotEmpty()) {
            val read = found.map { DtcInterpreter.explain(it, null, diesel) }
            return make(CODES, CheckStatus.PROBLEM, read.joinToString("; ") { "${it.code} ${it.title}" } + ".",
                "Get each code explained and priced before you agree on a price. Likely parts: " +
                    read.flatMap { it.likelyParts.take(2) }.distinct().take(4).joinToString().ifEmpty { "needs a workshop diagnosis" } + ".",
                critical = read.any { it.urgency == Urgency.STOP })
        }
        return when {
            scan.storedRead != CodeRead.OK -> make(CODES, CheckStatus.NOT_CHECKED, "The car did not answer. Scan again; this is not a clean result.")
            scan.milOn == true -> make(CODES, CheckStatus.PROBLEM, "No code is listed, yet the car asks for the check-engine light to be on.", "Have it read with a workshop scanner.")
            else -> make(CODES, CheckStatus.GOOD, "None stored.")
        }
    }

    fun pending(d: CarData): Check {
        val scan = d.scan ?: return waiting(PENDING)
        return when {
            scan.pending.isNotEmpty() -> make(PENDING, CheckStatus.WATCH, scan.pending.joinToString { it.code } + ": seen, but not confirmed yet.", "Scan again after the test drive to see whether it comes back.")
            scan.pendingRead == CodeRead.OK -> make(PENDING, CheckStatus.GOOD, "None.")
            scan.pendingRead == CodeRead.UNSUPPORTED -> make(PENDING, CheckStatus.NOT_AVAILABLE, "This car does not offer pending codes.")
            else -> make(PENDING, CheckStatus.NOT_CHECKED, "The car did not answer. Scan again.")
        }
    }

    /** Clearing codes just before a sale hides faults. It also empties the counters, which is what gives it away. */
    fun cleared(d: CarData): Check {
        val km = d.kmSinceClear
        val warmups = d.warmupsSinceClear
        val hours = d.minutesSinceClear?.div(60)
        if (km == null && warmups == null && hours == null) {
            return if (cannot(d, 0x31, 0x30, 0x4E)) make(CLEARED, CheckStatus.NOT_AVAILABLE, "This car does not report when its codes were cleared.") else waiting(CLEARED)
        }
        val facts = listOfNotNull(km?.let { "%,.0f km".format(it) }, warmups?.let { "${it.roundToInt()} warm-ups" }, hours?.takeIf { km == null }?.let { "%.0f engine hours".format(it) })
            .joinToString(" and ") + " since the last clear"
        val why = "A recent clear can hide faults. Ask why it was done. After about 200 km of driving, scan again before you pay."
        return when {
            (km != null && km < 100) || (km == null && (hours ?: 99.0) < 3) -> make(CLEARED, CheckStatus.PROBLEM, "Only $facts.", why)
            (km != null && km < 500) || (warmups != null && warmups < 10) -> make(CLEARED, CheckStatus.WATCH, "$facts. Fairly recent.", why)
            else -> make(CLEARED, CheckStatus.GOOD, "$facts.")
        }
    }

    fun milKm(d: CarData): Check {
        val km = d.kmWithMil ?: return if (cannot(d, 0x21)) make(MIL_KM, CheckStatus.NOT_AVAILABLE, "This car does not report it.") else waiting(MIL_KM)
        return when {
            km < 1 -> make(MIL_KM, CheckStatus.GOOD, "0 km.")
            km < 100 -> make(MIL_KM, CheckStatus.WATCH, "%,.0f km with the check-engine light on.".format(km), "Ask what the light was for.")
            else -> make(MIL_KM, CheckStatus.PROBLEM, "%,.0f km with the check-engine light on.".format(km), "A warning was ignored for a long time. Ask what it was and look for damage it may have caused.")
        }
    }

    fun monitors(d: CarData): Check {
        if (d.scan == null) return waiting(MONITORS)
        if (!d.readiness.available) return make(MONITORS, CheckStatus.NOT_AVAILABLE, "This car did not report its self-checks.")
        val open = d.readiness.incompleteCount
        return if (open <= 1) make(MONITORS, CheckStatus.GOOD, if (open == 0) "All finished." else "One still open, which is normal.")
        else make(MONITORS, CheckStatus.WATCH, "$open are unfinished. This is usual after codes were cleared or the battery was disconnected.", "The clean scan cannot be trusted until these have finished.")
    }

    fun selfTests(d: CarData): Check {
        val r = d.monitorTests ?: return waiting(SELF_TESTS)
        if (!r.supported || r.testCount == 0) return make(SELF_TESTS, CheckStatus.NOT_AVAILABLE, "This car does not share its test results.")
        val failed = r.groups.filter { it.failed > 0 }
        return if (failed.isEmpty() && r.passedCount == 0) make(SELF_TESTS, CheckStatus.NOT_CHECKED, "None has run since the codes were last cleared. Drive the car, then scan again.")
        else if (failed.isEmpty()) make(SELF_TESTS, CheckStatus.GOOD, "${r.passedCount} passed.")
        else make(SELF_TESTS, CheckStatus.PROBLEM, "Failed: ${failed.take(3).joinToString { it.name }}.", "The car's own test is outside its limit, even if no code is stored yet. Have it diagnosed.")
    }

    // ------------------------------------------------------------------ battery

    fun rest(d: CarData): Check {
        val v = d.analysis.derived.restingV ?: return if (cannot(d, 0x42)) make(REST, CheckStatus.NOT_AVAILABLE, "This car does not report battery voltage.") else waiting(REST)
        val t = "%.2f V".format(v)
        return when {
            v >= 12.4 -> make(REST, CheckStatus.GOOD, "$t: charged.")
            v >= 12.2 -> make(REST, CheckStatus.WATCH, "$t: partly discharged.", "Charge it and test it again.")
            else -> make(REST, CheckStatus.PROBLEM, "$t: discharged or worn.", "Have the battery load-tested. Allow for a new one.")
        }
    }

    fun crank(d: CarData): Check {
        val v = d.analysis.derived.crankingMinV ?: return if (cannot(d, 0x42)) make(CRANK, CheckStatus.NOT_AVAILABLE, "This car does not report battery voltage.") else waiting(CRANK)
        val t = "Lowest %.1f V".format(v)
        return when {
            v >= 10.0 -> make(CRANK, CheckStatus.GOOD, "$t: healthy.")
            v >= 9.6 -> make(CRANK, CheckStatus.WATCH, "$t: getting weak.", "Have the battery load-tested.")
            else -> make(CRANK, CheckStatus.PROBLEM, "$t: weak.", "Have the battery load-tested. Allow for a new one.")
        }
    }

    /** Smart alternators rest at 12-13 V for minutes, so having charged properly once is enough. */
    fun charging(d: CarData): Check {
        val m = d.analysis.derived
        val v = m.chargingAvgV ?: return if (cannot(d, 0x42)) make(CHARGING, CheckStatus.NOT_AVAILABLE, "This car does not report battery voltage.") else waiting(CHARGING)
        val t = "%.2f V with the engine running".format(v)
        return when {
            v > 15.2 -> make(CHARGING, CheckStatus.PROBLEM, "$t: overcharging.", "This can damage electronics. Have the alternator checked.")
            v < 12.0 -> make(CHARGING, CheckStatus.PROBLEM, "$t: the battery is draining.", "The car may stop on the road. Have the alternator and belt checked before a test drive.")
            d.analysis.context.fuel == FuelKind.HYBRID -> make(CHARGING, CheckStatus.GOOD, "$t: normal for a hybrid.")
            v >= 13.2 -> make(CHARGING, CheckStatus.GOOD, "$t: normal.")
            m.chargingPeakV != null -> make(CHARGING, CheckStatus.GOOD, "$t, up to %.2f V: normal for smart charging.".format(m.chargingPeakV))
            v < 12.8 -> make(CHARGING, CheckStatus.PROBLEM, "$t: not keeping up.", "Have the alternator tested.")
            else -> make(CHARGING, CheckStatus.WATCH, "$t: low, unless this car has smart charging.", "Measure again after a drive.")
        }
    }

    // ------------------------------------------------------------------ running engine

    fun cooling(d: CarData): Check {
        val peak = d.analysis.stats[0x05]?.max ?: return if (cannot(d, 0x05)) make(COOLING, CheckStatus.NOT_AVAILABLE, "This car does not report its temperature.") else waiting(COOLING)
        return temperature(COOLING, peak, d.analysis.activeFindings) ?: waiting(COOLING)
    }

    internal fun temperature(id: String, peak: Double, findings: List<Finding>): Check? {
        val t = "Highest ${peak.roundToInt()} °C"
        return when {
            peak > 110 -> make(id, CheckStatus.PROBLEM, "$t: overheating.", "Stop and let it cool. Overheating can ruin an engine, and it may have happened before.", critical = true)
            peak > 105 -> make(id, CheckStatus.WATCH, "$t: warmer than usual.", "Check the coolant level and the fan, then repeat.")
            findings.any { it.id == "thermostat" } -> make(id, CheckStatus.WATCH, "$t: stays too cold.", "The thermostat may be stuck open. A small repair on most cars.")
            peak >= 80 -> make(id, CheckStatus.GOOD, "$t: normal.")
            else -> null
        }
    }

    fun trims(d: CarData): Check {
        if (cannot(d, 0x06, 0x07)) return make(TRIMS, CheckStatus.NOT_AVAILABLE, "This car does not report fuel trims. Normal for diesels.")
        val worst = listOfNotNull(d.analysis.derived.trimIdleB1, d.analysis.derived.trimIdleB2).maxByOrNull { abs(it) } ?: return waiting(TRIMS)
        val t = "%+.0f%% correction at idle".format(worst)
        val cause = if (worst > 0) "Too little fuel or extra air: often an air leak." else "Too much fuel: often an injector or sensor."
        return when {
            abs(worst) <= 10 -> make(TRIMS, CheckStatus.GOOD, "$t: normal.")
            abs(worst) <= 20 -> make(TRIMS, CheckStatus.WATCH, "$t: outside the usual 10%.", cause)
            else -> make(TRIMS, CheckStatus.PROBLEM, "$t: far outside the usual 10%.", cause)
        }
    }

    fun idle(d: CarData): Check {
        val sd = d.analysis.derived.idleRpmStdDev ?: return waiting(IDLE)
        val t = "Varies by ±${sd.roundToInt()} rpm"
        return when {
            sd <= 50 -> make(IDLE, CheckStatus.GOOD, "$t: " + if (sd <= 25) "smooth." else "acceptable.")
            sd <= 100 -> make(IDLE, CheckStatus.WATCH, "$t: uneven.", "Check plugs, throttle body and engine mounts.")
            else -> make(IDLE, CheckStatus.PROBLEM, "$t: rough.", "Likely a misfire or an air leak. Have it diagnosed.")
        }
    }

    /** Findings already judged by a check of their own, or that say nothing about the car's condition. */
    private val judgedElsewhere = setOf("coolant_hot", "thermostat", "trim_b1", "trim_b2", "idle_rough", "mil_distance", "charging", "battery_rest", "cranking", "fuel_low", "harsh")

    private fun relevant(f: Finding) = f.id !in judgedElsewhere && f.area != SystemArea.DRIVING && f.severity != FindingSeverity.INFO

    fun warnings(d: CarData): Check {
        val hits = d.analysis.activeFindings.filter(::relevant)
        return when {
            hits.isNotEmpty() -> fromFindings(WARNINGS, hits)
            d.analysis.derived.runTimeMs < 120_000 -> waiting(WARNINGS)
            else -> make(WARNINGS, CheckStatus.GOOD, "None seen while the engine ran.")
        }
    }

    internal fun fromFindings(id: String, hits: List<Finding>): Check {
        val bad = hits.any { it.severity == FindingSeverity.ATTENTION }
        return make(id, if (bad) CheckStatus.PROBLEM else CheckStatus.WATCH, hits.joinToString(" ") { "${it.title}: ${it.evidence}" }, hits.maxBy { it.severity.rank }.advice)
    }

    internal fun raisedSince(a: AnalysisSnapshot, sinceMs: Long) = a.findings.filter { relevant(it) && it.lastSeenMs >= sinceMs }
}
