package com.autopilot.obd.coaching

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.vehicle.specs.Transmission
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import java.util.Locale
import kotlin.math.roundToInt

/** One line of the eco-score calculation. [points] is negative for a deduction. */
data class ScoreLine(val label: String, val detail: String, val points: Double, val positive: Boolean = false)

data class ScoreBreakdown(val lines: List<ScoreLine>, val total: Int) {
    val grade: String get() = gradeOf(total)

    companion object {
        fun gradeOf(score: Int) = when {
            score >= 90 -> "Excellent"
            score >= 75 -> "Good"
            score >= 60 -> "Fair"
            else -> "Needs work"
        }
    }
}

/** What the coach watches for one event type, with this car's thresholds filled in. */
data class CoachRule(
    val type: CoachEventType,
    val trigger: String,
    val why: String,
    val penalty: String,
    val active: Boolean = true,
)

/**
 * The eco score and the coach's rules in words, shared by the live score and the explanation screen
 * so the two can never disagree.
 *
 * Score: starts at 100. Each coaching event deducts its penalty (2-5 points) every time it fires.
 * Long idling deducts 20 points per litre burned while idling past 45 s (at most 15). Fuel-cut
 * coasting adds 1 point per minute (at most 5). The result is clamped to 0-100.
 */
object CoachScoring {
    const val IDLE_POINTS_PER_UNIT = 20.0
    const val IDLE_MAX_PENALTY = 15.0
    const val COAST_POINTS_PER_MIN = 1.0
    const val COAST_MAX_BONUS = 5.0

    fun breakdown(counts: Map<CoachEventType, Int>, idleWaste: Double, coastingSeconds: Long, fuelUnit: String = "L"): ScoreBreakdown {
        val lines = mutableListOf(ScoreLine("Starting score", "Every trip starts with full marks", 100.0, positive = true))
        CoachEventType.entries.filter { it.penalty > 0 }.forEach { t ->
            val n = counts[t] ?: 0
            if (n > 0) lines += ScoreLine(t.title, "$n × −${t.penalty}", -(t.penalty * n).toDouble())
        }
        val idle = (idleWaste * IDLE_POINTS_PER_UNIT).coerceAtMost(IDLE_MAX_PENALTY)
        if (idle >= 0.05) lines += ScoreLine("Fuel burned idling", "%.0f %s × 20 per %s (max 15)".format(Locale.US, idleWaste * 1000, if (fuelUnit == "kg") "g" else "mL", fuelUnit), -idle)
        val coast = (coastingSeconds / 60.0 * COAST_POINTS_PER_MIN).coerceAtMost(COAST_MAX_BONUS)
        if (coast >= 0.05) lines += ScoreLine("Fuel-cut coasting", "${coastingSeconds}s × 1 per minute (max +5)", coast, positive = true)
        val total = lines.sumOf { it.points }.roundToInt().coerceIn(0, 100)
        return ScoreBreakdown(lines, total)
    }

    fun rules(specs: VehicleSpecs): List<CoachRule> {
        val redline = specs.effectiveRedline
        val cold = (0.45 * redline).roundToInt()
        val high = (0.65 * redline).roundToInt()
        val manualish = specs.transmission == Transmission.MANUAL || specs.transmission == Transmission.AMT || specs.transmission == Transmission.UNKNOWN
        val turbo = specs.aspiration.forced
        val unit = specs.fuelUnit
        return listOf(
            CoachRule(
                CoachEventType.COLD_REVS,
                "Coolant below 70 °C and, for 1.5 s, engine above $cold rpm (45% of the $redline rpm redline) or pedal past 50%.",
                "Cold oil is thick and pistons have not expanded to size, so most engine wear happens in the first minutes. Gentle driving warms it faster than idling.",
                "−${CoachEventType.COLD_REVS.penalty} each, at most once a minute",
                active = !turbo,
            ),
            CoachRule(
                CoachEventType.TURBO_COLD,
                "Same as a cold engine, on a turbocharged car: coolant below 70 °C with revs above $cold rpm or heavy throttle.",
                "The turbo spins over 100,000 rpm on the same oil. Until it warms, its bearings get too little lubrication.",
                "−${CoachEventType.TURBO_COLD.penalty} each, at most once a minute",
                active = turbo,
            ),
            CoachRule(
                CoachEventType.LUGGING,
                "Engine load above 75% below ${specs.luggingRpm} rpm while moving over 15 km/h, held for 2 s." + if (!manualish) " Not judged on this automatic: the gearbox picks the gear." else "",
                "Too high a gear for the load makes the engine labour: it knocks, vibrates and loads the bearings, and often uses more fuel than one gear lower.",
                "−${CoachEventType.LUGGING.penalty} each, at most every 30 s",
                active = manualish,
            ),
            CoachRule(
                CoachEventType.OVER_REV,
                "Engine above $high rpm (65% of redline) for 3 s or more.",
                "Fuel use climbs steeply with rpm. Changing up earlier saves fuel and wear unless you need full power.",
                "−${CoachEventType.OVER_REV.penalty} each, at most every 30 s",
                active = specs.fuel != FuelKind.ELECTRIC,
            ),
            CoachRule(
                CoachEventType.THROTTLE_SPIKE,
                "Pedal rises by more than 25 points within one second, ending above 40%, while moving.",
                "Stabbing the pedal makes the engine enrich the mixture for a moment. Smooth inputs typically save 10-15% fuel in town.",
                "−${CoachEventType.THROTTLE_SPIKE.penalty} each, at most every 15 s",
            ),
            CoachRule(
                CoachEventType.HARSH_BRAKE,
                "Slowing faster than 3.5 m/s² (0.36 g) over about a second from above 20 km/h.",
                "Every hard stop turns the fuel spent building speed into brake heat. The app converts that energy into fuel (at 25% engine efficiency) and adds it to braking waste.",
                "−${CoachEventType.HARSH_BRAKE.penalty} each, at most every 8 s",
            ),
            CoachRule(
                CoachEventType.IDLE_WASTE,
                "Standing still with the engine running for more than 45 s.",
                "An idling engine burns fuel and goes nowhere: about %.1f %s per hour for this engine. Past one minute, switching off usually saves more than a restart costs.".format(Locale.US, maxOf(0.4, 0.5 * ((specs.displacementCc ?: 1200) / 1000.0)), unit),
                "−${CoachEventType.IDLE_WASTE.penalty} per warning (every 5 min), plus 20 points per $unit burned idling (max 15)",
            ),
            CoachRule(
                CoachEventType.TURBO_COOLDOWN,
                "Engine switched off within 30 s of stopping after hard driving (load over 70% or revs over 55% of redline).",
                "A hot turbo needs oil flowing for 30-60 s to cool its bearings. Switching straight off can coke the oil inside it.",
                "No deduction: a reminder only",
                active = turbo,
            ),
            CoachRule(
                CoachEventType.COASTING,
                "Rolling above 20 km/h in gear with the pedal fully released and the engine above 1,100 rpm.",
                "Modern engines cut fuel completely while coasting in gear, so the car moves for free. Lifting off early before lights or traffic earns this.",
                "+1 point per minute, at most +5",
            ),
        )
    }
}
