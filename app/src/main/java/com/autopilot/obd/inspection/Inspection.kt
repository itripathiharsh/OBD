package com.autopilot.obd.inspection

import kotlin.math.roundToInt

/**
 * Parts of the car that get their own score. [weight] is the share of the total.
 * Without every [required] part there is no total. The others are cheap to put right, so the total may go without them, but says so.
 */
enum class Section(val label: String, val weight: Int, val required: Boolean = true) {
    ENGINE("Engine", 30),
    BODY("Body and accident signs", 20),
    DRIVE("Test drive", 15),
    TYRES("Tyres, brakes, suspension", 12),
    PAPERS("Papers and seller", 10),
    BATTERY("Battery and charging", 8, required = false),
    CABIN("Cabin and safety", 5, required = false),
}

/**
 * The order in which to walk around a car. Papers come first because they cost nothing and can end the deal.
 * The engine bay comes before starting because a cold engine hides the least.
 */
enum class InspectionStep(val label: String, val instruction: String, val usesCar: Boolean) {
    PAPERS("Papers and seller", "Do this first. It is free, and a problem here can end the deal. Compare the papers with the car itself, and ask the seller the questions below.", false),
    BODY("Body", "Look in daylight with the car dry and clean. Walk around it slowly, then open every door, the bonnet and the boot.", false),
    TYRES("Tyres and brakes", "Keep the car parked on level ground with the handbrake on. Never go under a car held only by a jack.", false),
    ENGINE_BAY("Engine bay, cold", "Do this before anyone starts the car. A warm engine can hide starting problems, so ask the seller not to warm it up.", false),
    START("Connect and start", "Plug in the adapter and turn the ignition on without starting. Run the scan, wait 10 seconds, then start the engine with this page open.", true),
    IDLE("Warm idle", "Leave the engine idling, without touching the pedal, until it is warm. Keep this page open.", true),
    CABIN("Cabin", "Keep the engine running and try everything once.", false),
    DRIVE("Test drive", "Drive at least 3 km, including a faster stretch. The driver must not use the phone: let a passenger watch it, or look after parking.", true),
}

enum class CheckStatus(val label: String) {
    GOOD("Good"),
    WATCH("Attention"),
    PROBLEM("Problem"),
    /** Nobody looked, or the data has not arrived yet. Never treated as good. */
    NOT_CHECKED("Not checked"),
    /** This car cannot report it. */
    NOT_AVAILABLE("Car does not report it");

    val judged: Boolean get() = this == GOOD || this == WATCH || this == PROBLEM
}

enum class CheckSource(val label: String) { CAR("Read from the car"), YOU("Checked by you") }

/** One line of the inspection. [critical] matters only when [status] is PROBLEM: it alone stops a purchase. */
data class Check(
    val id: String,
    val section: Section,
    val step: InspectionStep,
    val title: String,
    val status: CheckStatus,
    val detail: String,
    val source: CheckSource,
    val critical: Boolean = false,
    val weight: Int = 1,
    val action: String = "",
    val note: String = "",
    val photos: List<String> = emptyList(),
)

/** What the person answered for one checklist item. */
data class Answer(val status: CheckStatus = CheckStatus.NOT_CHECKED, val note: String = "", val photos: List<String> = emptyList())

enum class Verdict(val label: String, val advice: String) {
    AVOID("Avoid until checked", "At least one serious problem was found. Do not pay anything until a trusted mechanic or the authority concerned has cleared it."),
    NEGOTIATE("Negotiate or repair", "Nothing that must stop the deal was found, but there are faults to repair. Get a repair quote and use it in the price."),
    LOOKS_GOOD("Looks good", "No serious problem was found in what was checked. Still have a mechanic look before you pay."),
    NOT_FINISHED("Not finished", "Too much is unchecked for a fair result. Complete the remaining steps."),
}

data class SectionScore(val section: Section, val score: Int?, val judged: Int, val total: Int)

data class InspectionReport(
    val verdict: Verdict,
    /** Null until enough was checked. */
    val score: Int?,
    val sections: List<SectionScore>,
    val checks: List<Check>,
    /** Share of the possible checks that were done, 0..100. */
    val progress: Int,
) {
    val problems: List<Check> get() = checks.filter { it.status == CheckStatus.PROBLEM }.sortedByDescending { (if (it.critical) 100 else 0) + it.weight }
    val warnings: List<Check> get() = checks.filter { it.status == CheckStatus.WATCH }.sortedByDescending { it.weight }
    /** Parts missing from the total. Empty while there is no total. */
    val leftOut: List<Section> get() = if (score == null) emptyList() else sections.filter { it.score == null }.map { it.section }
    val open: List<Check> get() = checks.filter { !it.status.judged }
    fun stepOpen(step: InspectionStep) = checks.count { it.step == step && it.status == CheckStatus.NOT_CHECKED }
    fun stepTotal(step: InspectionStep) = checks.count { it.step == step && it.status != CheckStatus.NOT_AVAILABLE }
}

/**
 * Turns checks into scores and a verdict.
 *
 *  - Unchecked items never count as good. A section needs [MIN_COVERAGE] of its checks before it gets a score.
 *  - A section with a problem cannot score above [PROBLEM_CAP]; with a critical one, above [CRITICAL_CAP].
 *  - The total stays within [MARGIN] points of the weakest section, so good areas cannot hide a bad one.
 *  - A critical problem decides the verdict at once, even in an unfinished inspection.
 */
object InspectionScoring {
    const val MIN_COVERAGE = 0.6
    const val PROBLEM_CAP = 60
    const val CRITICAL_CAP = 25
    const val MARGIN = 15
    private const val GOOD_FROM = 80

    fun report(checks: List<Check>): InspectionReport {
        val sections = Section.entries.map { section(it, checks.filter { c -> c.section == it }) }
        val possible = checks.filter { it.status != CheckStatus.NOT_AVAILABLE }
        val progress = if (possible.isEmpty()) 0 else (possible.sumOf { if (it.status.judged) it.weight else 0 } * 100.0 / possible.sumOf { it.weight }).toInt()
        // The fault-code scan is the heart of the engine check; without it there is no result.
        val codesRead = checks.any { it.id == CarChecks.CODES && it.status.judged }
        val complete = codesRead && sections.none { it.section.required && it.score == null }
        val scored = sections.filter { it.score != null }
        val score = if (!complete) null else {
            (scored.sumOf { it.score!! * it.section.weight }.toDouble() / scored.sumOf { it.section.weight }).roundToInt()
                .coerceAtMost(scored.minOf { it.score!! } + MARGIN)
                .let { if (checks.any(::isCritical)) it.coerceAtMost(CRITICAL_CAP) else it }
        }
        val verdict = when {
            checks.any(::isCritical) -> Verdict.AVOID
            score == null -> Verdict.NOT_FINISHED
            checks.any { it.status == CheckStatus.PROBLEM } || score < GOOD_FROM -> Verdict.NEGOTIATE
            else -> Verdict.LOOKS_GOOD
        }
        return InspectionReport(verdict, score, sections, checks, progress)
    }

    private fun isCritical(c: Check) = c.critical && c.status == CheckStatus.PROBLEM

    private fun section(section: Section, checks: List<Check>): SectionScore {
        val possible = checks.filter { it.status != CheckStatus.NOT_AVAILABLE }
        val judged = possible.filter { it.status.judged }
        val total = possible.sumOf { it.weight }
        val done = judged.sumOf { it.weight }
        val score = if (total == 0 || done.toDouble() / total < MIN_COVERAGE) null else {
            val raw = (judged.sumOf { it.weight * points(it.status) }.toDouble() / done).roundToInt()
            when {
                judged.any(::isCritical) -> raw.coerceAtMost(CRITICAL_CAP)
                judged.any { it.status == CheckStatus.PROBLEM } -> raw.coerceAtMost(PROBLEM_CAP)
                else -> raw
            }
        }
        return SectionScore(section, score, judged.size, possible.size)
    }

    private fun points(s: CheckStatus) = when (s) {
        CheckStatus.GOOD -> 100
        CheckStatus.WATCH -> 60
        else -> 10
    }
}
