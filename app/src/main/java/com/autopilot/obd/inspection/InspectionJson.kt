package com.autopilot.obd.inspection

import com.autopilot.obd.database.entities.InspectionEntity
import org.json.JSONArray
import org.json.JSONObject

/** Stores answers and car results by stable ids. Unknown ids from another app version are skipped, not fatal. */
object InspectionJson {
    fun answers(json: String): Map<String, Answer> = read(json) { id, o ->
        if (id !in Checklist.byId) null else Answer(status(o), o.optString("n"), o.optJSONArray("p")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty())
    }

    fun write(answers: Map<String, Answer>): String = JSONObject().apply {
        answers.forEach { (id, a) -> put(id, JSONObject().put("s", a.status.name).put("n", a.note).put("p", JSONArray(a.photos))) }
    }.toString()

    fun carChecks(json: String): Map<String, Check> = read(json) { id, o ->
        runCatching { CarChecks.make(id, status(o), o.optString("d"), o.optString("a"), o.optBoolean("c")) }.getOrNull()
    }

    fun writeCar(checks: Map<String, Check>): String = JSONObject().apply {
        checks.forEach { (id, c) -> put(id, JSONObject().put("s", c.status.name).put("d", c.detail).put("a", c.action).put("c", c.critical)) }
    }.toString()

    private fun status(o: JSONObject) = CheckStatus.entries.firstOrNull { it.name == o.optString("s") } ?: CheckStatus.NOT_CHECKED

    private fun <T : Any> read(json: String, map: (String, JSONObject) -> T?): Map<String, T> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, T>()
        for (id in root.keys()) root.optJSONObject(id)?.let { map(id, it) }?.let { out[id] = it }
        return out
    }
}

/** The full report for a saved inspection: the checklist answers plus what the car reported. */
fun InspectionEntity.report(): InspectionReport {
    val answers = InspectionJson.answers(answers)
    return InspectionScoring.report(Checklist.items.map { Checklist.check(it, answers[it.id]) } + CarChecks.all(InspectionJson.carChecks(carChecks)))
}
