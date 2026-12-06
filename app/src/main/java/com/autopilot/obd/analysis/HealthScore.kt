package com.autopilot.obd.analysis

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
    val grade: String
        get() = when (val s = score) {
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
 * observe. Every deduction is listed so the number can always be explained.
 */
object HealthScore {

    fun evaluate(a: AnalysisSnapshot, scan: DtcScan?, readiness: Readiness, specs: VehicleSpecs?): HealthReport {
        val pillars = listOf(engine(a), mixture(a), electrical(a), faults(scan, readiness))
        val judged = pillars.filter { it.score != null }
        val score = if (judged.isEmpty()) null else {
            val w = judged.sumOf { it.pillar.weight }
            (judged.sumOf { it.score!! * it.pillar.weight } / w).roundToInt()
        }
        return HealthReport(score, pillars)
    }

    private fun findingPenalty(a: AnalysisSnapshot, areas: Set<SystemArea>, notes: MutableList<String>): Int {
        var p = 0
        a.activeFindings.filter { it.area in areas }.forEach {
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
                it < 13.2 -> { s -= 40; notes += "Charging only %.2f V: alternator not keeping up".format(it) }
                it < 13.6 -> { s -= 10; notes += "Charging %.2f V, below 13.6 V. Normal for some smart-charging alternators".format(it) }
                it > 14.8 -> { s -= 30; notes += "Charging %.2f V: overcharging, check regulator".format(it) }
                it > 14.5 -> { s -= 5; notes += "Charging %.2f V, slightly high".format(it) }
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
        var s = 100
        val notes = mutableListOf<String>()
        if (scan.milOn) { s -= 30; notes += "Check-engine light on" }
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
