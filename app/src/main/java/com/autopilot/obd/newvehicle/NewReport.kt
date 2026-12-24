package com.autopilot.obd.newvehicle

import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.Answer
import com.autopilot.obd.inspection.CheckStatus
import org.json.JSONArray
import org.json.JSONObject

/** One line of the result, in the language of the app. */
data class NewLine(
    val id: String,
    val zone: Zone,
    val title: String,
    val status: CheckStatus,
    /** What was found: the chosen answer, or what the car reported. */
    val detail: String,
    val action: String,
    val stop: Boolean,
    val fromCar: Boolean = false,
    val optional: Boolean = false,
    val note: String = "",
    val photos: List<String> = emptyList(),
    /** On delivery day the buyer saw that it was repaired. */
    val fixed: Boolean = false,
) {
    val found: Boolean get() = zone != Zone.BEFORE && (status == CheckStatus.WATCH || status == CheckStatus.PROBLEM)
    /** Still a reason not to sign. */
    val open: Boolean get() = found && !fixed
    val stops: Boolean get() = open && stop && status == CheckStatus.PROBLEM
}

enum class NewVerdict(val label: String) {
    REJECT("Do not accept"),
    AFTER_REPAIRS("Accept after written repairs"),
    ACCEPT("Accept"),
    NOT_FINISHED("Not finished"),
}

data class NewReport(val verdict: NewVerdict, val visit: Visit, val quick: Boolean, val kind: VehicleKind, val lines: List<NewLine>) {
    /** Open problems, the serious ones first. */
    val issues: List<NewLine> get() = lines.filter { it.open }.sortedBy { if (it.stops) 0 else if (it.status == CheckStatus.PROBLEM) 1 else 2 }
    /** Everything found on the first visit, repaired or not. */
    val carried: List<NewLine> get() = lines.filter { it.zone.visit == Visit.FIRST && it.found }
    /** Needed for a result and not looked at yet. */
    val unchecked: List<NewLine> get() = NewRules.needed(lines, visit).filter { !it.status.judged }
    val progress: Int get() = NewRules.needed(lines, visit).let { n -> if (n.isEmpty()) 0 else n.count { it.status.judged } * 100 / n.size }

    fun zone(z: Zone): List<NewLine> = if (z == Zone.REPAIRS) carried else lines.filter { it.zone == z }

    /** The zones to walk on [v]. Zones without a check for this vehicle are left out. */
    fun zones(v: Visit): List<Zone> = Zone.entries.filter { z -> z.visit == v && zone(z).isNotEmpty() }

    /** One plain sentence for the result card. */
    val advice: String
        get() = when (verdict) {
            NewVerdict.REJECT -> "A serious problem is open. Do not register, pay the rest or sign until it is explained in writing, or you get another vehicle."
            NewVerdict.AFTER_REPAIRS -> "Nothing that must stop you, but there are open points. Have each one repaired, or written down with a date and signed by the dealer."
            NewVerdict.NOT_FINISHED -> "Too much is unchecked for a result. Unchecked never counts as good."
            NewVerdict.ACCEPT -> if (visit == Visit.FIRST) "No open problem in what you checked. The dealer may register it. Look at it again on delivery day." else "No open problem in what you checked. Sign the delivery note last, and keep a copy."
        }
}

/**
 * Turns answers into a result. There is no score: a high number could hide one serious fault.
 *
 *  - One open STOP problem means "do not accept", even in an unfinished check.
 *  - Every STOP check, and [ENOUGH] percent of all needed checks, must be done before anything positive is said.
 *  - A problem from the first visit stays open until the buyer has seen the repair on delivery day.
 */
object NewRules {
    const val ENOUGH = 80

    fun needed(lines: List<NewLine>, visit: Visit) =
        lines.filter { !it.optional && it.zone != Zone.BEFORE && it.zone.visit <= visit && it.status != CheckStatus.NOT_AVAILABLE }

    fun verdict(lines: List<NewLine>, visit: Visit): NewVerdict {
        val needed = needed(lines, visit)
        val done = needed.count { it.status.judged }
        return when {
            lines.any { it.stops } -> NewVerdict.REJECT
            needed.isEmpty() || needed.any { it.stop && !it.status.judged } || done * 100 < ENOUGH * needed.size -> NewVerdict.NOT_FINISHED
            lines.any { it.open } -> NewVerdict.AFTER_REPAIRS
            else -> NewVerdict.ACCEPT
        }
    }
}

object NewJson {
    fun answers(json: String): Map<String, Answer> {
        val root = parse(json)
        return NewChecklist.byId.keys.filter(root::has).mapNotNull { id ->
            val o = root.optJSONObject(id) ?: return@mapNotNull null
            val status = CheckStatus.entries.firstOrNull { it.name == o.optString("s") } ?: CheckStatus.NOT_CHECKED
            id to Answer(status, o.optString("n"), o.optJSONArray("p")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty())
        }.toMap()
    }

    fun write(answers: Map<String, Answer>): String = JSONObject().apply {
        answers.forEach { (id, a) -> put(id, JSONObject().put("s", a.status.name).put("n", a.note).put("p", JSONArray(a.photos))) }
    }.toString()

    /** Ids of the points that were seen repaired (true) or still open (false). */
    fun rechecks(json: String): Map<String, Boolean> = parse(json).let { o -> o.keys().asSequence().associateWith { o.optBoolean(it) } }
    fun writeRechecks(m: Map<String, Boolean>): String = JSONObject(m).toString()

    private fun parse(json: String) = runCatching { JSONObject(json) }.getOrElse { JSONObject() }
}

fun NewVehicleEntity.report(): NewReport {
    val s = setup
    val answers = NewJson.answers(answers)
    val fixed = NewJson.rechecks(rechecks)
    val own = shownItems(answers).map { item ->
        val a = answers[item.id] ?: Answer()
        val t = item.text
        NewLine(
            item.id, item.zone, t.title, a.status,
            detail = when (a.status) { CheckStatus.GOOD -> t.good; CheckStatus.WATCH -> t.watch.orEmpty(); CheckStatus.PROBLEM -> t.problem; else -> "" },
            action = if (a.status == CheckStatus.WATCH || a.status == CheckStatus.PROBLEM) t.action else "",
            stop = item.stop, optional = item.optional, note = a.note, photos = a.photos,
        )
    }
    val measured = NewTests.lines(TestValues.parse(tests), s)
    // The engine test measures the charging for longer than the scan does. One line for it is enough.
    val charged = measured.any { it.id == NewTests.CHARGE && it.status.judged }
    val scanned = if (s.hasScan) NewScan.lines(ScanValues.parse(scan), vin, dashKm, s.fuel == NewFuel.ELECTRIC) else emptyList()
    val car = scanned.filterNot { it.id == NewScan.VOLTAGE && (charged || (!it.status.judged && s.fuel in NewFuel.OWN_START)) } + measured
    // A repair can only be confirmed on delivery day. Going back to the first visit shows its own result again.
    val lines = (own + car).map { if (currentVisit == Visit.DELIVERY && it.zone.visit == Visit.FIRST && fixed[it.id] == true) it.copy(fixed = true) else it }
    return NewReport(NewRules.verdict(lines, currentVisit), currentVisit, s.quick, s.kind, lines)
}

/** "Right side: Paint". The place matters, because the same check exists on several sides. */
fun NewReport.place(l: NewLine): String = "${com.autopilot.obd.ui.i18n.tr(l.zone.label(kind))}: ${l.title}"
