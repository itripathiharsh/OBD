package com.autopilot.obd.analysis

import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import kotlin.math.abs
import kotlin.math.roundToInt

enum class HealthPillar(val label: String, val weight: Double) {
    ENGINE("Engine & thermal", 0.30),
    MIXTURE("Fuel & air mixture", 0.25),
    ELECTRICAL("Battery & alternator", 0.25),
    FAULTS("Faults & emissions", 0.20),
}

/** One pillar's result. [score] is null when there is not yet enough data to judge it. */
data class PillarScore(val pillar: HealthPillar, val score: Int?, val notes: List<String>)

data class HealthReport(val score: Int?, val pillars: List<PillarScore>) {
    val judged: Int get() = pillars.count { it.score != null }
    /** Every area was checked, so the number describes the whole car. */
    val complete: Boolean get() = judged == HealthPillar.entries.size
    val grade: String
        get() = if (score != null && !complete) "Partial check" else when (val s = score) {
            null -> "Not enough data"
            in 90..100 -> "Excellent"
            in 75..89 -> "Good"
            in 55..74 -> "Needs attention"
            else -> "Poor"
        }
}

/**
 * Car Health Score (0–100): four weighted pillars (30/25/25/20). A pillar without data is left out
 * and the remaining weights are rescaled, so a short drive is not marked down for what it could not
 * observe. The total never exceeds the weakest area by more than 10 points. Every deduction is listed so the number can always be explained.
 */
object HealthScore {

    fun evaluate(a: AnalysisSnapshot, scan: DtcScan?, readiness: Readiness, specs: VehicleSpecs?): HealthReport {
        val pillars = listOf(engine(a), mixture(a), electrical(a), faults(scan, readiness))
        val judged = pillars.filter { it.score != null }
        // One area alone must not read as a verdict on the car.
        val score = if (judged.size < 2) null else {
            val w = judged.sumOf { it.pillar.weight }
            // Three healthy areas must not hide a failing one: the total stays close to the weakest area.
            (judged.sumOf { it.score!! * it.pillar.weight } / w).roundToInt().coerceAtMost(judged.minOf { it.score!! } + WEAKEST_MARGIN)
        }
        return HealthReport(score, pillars)
    }

    private const val WEAKEST_MARGIN = 10

    /** Findings about something the pillar has already judged from its own numbers. */
    private val scoredDirectly = setOf("coolant_hot", "thermostat", "trim_b1", "trim_b2", "charging", "battery_rest", "cranking")

    private fun findingPenalty(a: AnalysisSnapshot, areas: Set<SystemArea>, notes: MutableList<String>): Int {
        var p = 0
        a.activeFindings.filter { it.area in areas && it.id !in scoredDirectly }.forEach {
            p += when (it.severity) {
                FindingSeverity.ATTENTION -> 25
                FindingSeverity.WATCH -> 10
                FindingSeverity.INFO -> 0
            }
            if (it.severity != FindingSeverity.INFO) notes += it.title
        }
        return p
    }

    private fun engine(a: AnalysisSnapshot): PillarScore {
        val coolant = a.stats[0x05]
        val notes = mutableListOf<String>()
        if (coolant == null || coolant.count < 5 || a.derived.runTimeMs < 60_000) return PillarScore(HealthPillar.ENGINE, null, listOf("Needs a minute of running data"))
        var s = 100
        val max = coolant.max ?: 0.0
        when {
            max > 110 -> { s -= 60; notes += "Overheated: coolant reached ${max.roundToInt()} °C" }
            max > 105 -> { s -= 30; notes += "Ran hot: coolant reached ${max.roundToInt()} °C" }
        }
        if (a.derived.movingMs > 10 * 60_000 && max < 75) {
            s -= 35; notes += "Never reached 75 °C after 10 min of driving: thermostat may be stuck open"
        }
        a.derived.warmupSeconds?.let { if (it > 900) { s -= 10; notes += "Slow warm-up (${it / 60} min)" } }
        s -= findingPenalty(a, setOf(SystemArea.ENGINE, SystemArea.COOLING, SystemArea.AIR), notes)
        if (notes.isEmpty()) notes += "Temperatures and engine behaviour normal"
        return PillarScore(HealthPillar.ENGINE, s.coerceIn(0, 100), notes)
    }

    private fun mixture(a: AnalysisSnapshot): PillarScore {
        val d = a.derived
        val trims = listOfNotNull(d.trimIdleB1, d.trimLoadB1, d.trimIdleB2, d.trimLoadB2)
        val notes = mutableListOf<String>()
        if (trims.isEmpty()) return PillarScore(HealthPillar.MIXTURE, null, listOf("Needs warm-engine fuel-trim data"))
        var s = 100
        val worst = trims.maxBy { abs(it) }
        val side = if (worst > 0) "lean (ECU adding fuel)" else "rich (ECU removing fuel)"
        when {
            abs(worst) > 20 -> { s -= 60; notes += "Fuel trim %+.0f%%: critically %s".format(worst, side) }
            abs(worst) > 10 -> { s -= 25; notes += "Fuel trim %+.0f%%: early drift, %s. Check air filter, MAF and injectors".format(worst, side) }
        }
        s -= findingPenalty(a, setOf(SystemArea.FUEL), notes)
        if (notes.isEmpty()) notes += "Fuel trims within ±10%"
        return PillarScore(HealthPillar.MIXTURE, s.coerceIn(0, 100), notes)
    }

    private fun electrical(a: AnalysisSnapshot): PillarScore {
        val d = a.derived
        if (d.chargingAvgV == null && d.restingV == null && d.crankingMinV == null) {
            return PillarScore(HealthPillar.ELECTRICAL, null, listOf("Needs module voltage (PID 42)"))
        }
        var s = 100
        val notes = mutableListOf<String>()
        d.crankingMinV?.let {
            when {
                it < 9.6 -> { s -= 45; notes += "Cranking dip to %.1f V: battery weak (healthy stays above 9.6 V)".format(it) }
                it < 10.0 -> { s -= 15; notes += "Cranking dip to %.1f V: battery getting weak".format(it) }
            }
        }
        d.chargingAvgV?.let {
            when {
                it > 15.2 -> { s -= 40; notes += "Charging %.2f V: overcharging, check regulator".format(it) }
                a.context.fuel == FuelKind.HYBRID && it >= 12.0 -> Unit
                d.chargingPeakV != null && it >= 12.0 ->
                    if (it < 13.2) notes += "Average %.2f V, up to %.2f V: normal for smart charging".format(it, d.chargingPeakV)
                it < 12.0 -> { s -= 60; notes += "Only %.2f V with the engine running: the battery is draining".format(it) }
                it < 12.8 -> { s -= 40; notes += "Charging only %.2f V: alternator not keeping up".format(it) }
                it < 13.2 -> { s -= 15; notes += "Charging %.2f V, low unless this car has smart charging".format(it) }
            }
        }
        d.restingV?.let {
            when {
                it < 12.2 -> { s -= 25; notes += "Resting %.2f V: battery discharged".format(it) }
                it < 12.4 -> { s -= 10; notes += "Resting %.2f V: battery partly discharged".format(it) }
            }
        }
        s -= findingPenalty(a, setOf(SystemArea.ELECTRICAL), notes)
        if (notes.isEmpty()) notes += "Battery and charging normal"
        return PillarScore(HealthPillar.ELECTRICAL, s.coerceIn(0, 100), notes)
    }

    private fun faults(scan: DtcScan?, readiness: Readiness): PillarScore {
        if (scan == null) return PillarScore(HealthPillar.FAULTS, null, listOf("Run a diagnostic scan"))
        // No codes read is not the same as no codes: without a full read this area stays unjudged.
        if (scan.codeCount == 0 && scan.milOn != true && (scan.storedRead != CodeRead.OK || scan.milOn == null)) {
            return PillarScore(HealthPillar.FAULTS, null, listOf("The last scan could not read the fault codes. Scan again"))
        }
        var s = 100
        val notes = mutableListOf<String>()
        if (scan.milOn == true) { s -= 30; notes += "Check-engine light on" }
        if (scan.stored.isNotEmpty()) { s -= (25 * scan.stored.size).coerceAtMost(60); notes += "${scan.stored.size} confirmed code(s): ${scan.stored.joinToString { it.code }}" }
        if (scan.pending.isNotEmpty()) { s -= (10 * scan.pending.size).coerceAtMost(30); notes += "${scan.pending.size} pending code(s)" }
        if (scan.permanent.isNotEmpty()) { s -= 10; notes += "${scan.permanent.size} permanent code(s)" }
        if (readiness.available && readiness.incompleteCount > 1) {
            s -= 5 * (readiness.incompleteCount - 1); notes += "${readiness.incompleteCount} emission monitors incomplete"
        }
        if (notes.isEmpty()) notes += "No codes, monitors ready"
        return PillarScore(HealthPillar.FAULTS, s.coerceIn(0, 100), notes)
    }
}
