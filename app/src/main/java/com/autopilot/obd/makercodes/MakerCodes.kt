package com.autopilot.obd.makercodes

import com.autopilot.obd.core.common.ObdProtocol
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.obd.elm327.ElmResponse
import com.autopilot.obd.obd.protocols.IsoTpAssembler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * One value that only this maker's cars know, entered by the user. The app cannot check that a code belongs to the
 * connected car, so [low] and [high] are the user's as well: without them a value is shown but never judged.
 */
data class MakerCode(
    val id: String = UUID.randomUUID().toString(),
    /** Group shown on the page, for example "Creta 2021 diesel". */
    val car: String,
    val name: String,
    /** Service and identifier, for example 221F40. */
    val request: String,
    /** Address of the control unit, for example 7E0. Empty: the normal broadcast. */
    val header: String = "",
    /** Address it answers from, when that is not the usual one. */
    val reply: String = "",
    val formula: String,
    val unit: String = "",
    val low: Double? = null,
    val high: Double? = null,
)

sealed interface MakerResult {
    data class Value(val value: Double, val raw: String) : MakerResult
    data class Failed(val reason: String) : MakerResult
}

object MakerCodeRules {
    /**
     * Only services that read. Others can write, erase or start parts of the car, so they are refused here and once
     * more right before sending. Exactly one identifier per request.
     */
    private val READ_ONLY = Regex("01[0-9A-F]{2}|09[0-9A-F]{2}|1A[0-9A-F]{2}|21[0-9A-F]{2}|22[0-9A-F]{4}")
    private val ADDRESS = Regex("[0-7][0-9A-F]{2}|(18)?D[AB][0-9A-F]{4}")

    fun clean(hex: String) = hex.uppercase().removePrefix("0X").filterNot { it.isWhitespace() }
    fun readsOnly(request: String) = READ_ONLY.matches(request)

    /** Null when the code can be used, otherwise what is wrong with it. */
    fun problem(c: MakerCode): String? = when {
        c.name.isBlank() -> "Give it a name."
        c.car.isBlank() -> "Name the car it belongs to."
        !readsOnly(c.request) -> "The code must start with 01, 09, 1A, 21 or 22 and hold one identifier, for example 221F40. These only read; everything else is blocked because it could change the car."
        c.header.isNotEmpty() && !ADDRESS.matches(c.header) -> "The address must look like 7E0 or 18DA10F1."
        c.reply.isNotEmpty() && !ADDRESS.matches(c.reply) -> "The reply address must look like 7E8 or 18DAF110."
        c.low != null && c.high != null && c.low > c.high -> "The lowest good value is above the highest."
        else -> Formula.parse(c.formula).exceptionOrNull()?.let { "Formula: ${it.message}" }
    }

    fun inRange(c: MakerCode, value: Double): Boolean? =
        if (c.low == null && c.high == null) null else (c.low == null || value >= c.low) && (c.high == null || value <= c.high)

    data class Import(val codes: List<MakerCode>, val refused: List<String>)

    /**
     * Reads the extra-PID file format used by Torque and others:
     * Name, ShortName, ModeAndPID, Equation, Min Value, Max Value, Units, Header. Their min and max only set the
     * scale of a gauge and say nothing about good or bad, so they are not used for judging.
     */
    fun importCsv(text: String, car: String): Import {
        val rows = csv(text.removePrefix("\uFEFF")).filter { r -> r.any { it.isNotBlank() } }
        val head = rows.firstOrNull()?.map { it.trim().lowercase().filter(Char::isLetterOrDigit) } ?: return Import(emptyList(), emptyList())
        val titled = "modeandpid" in head
        fun col(name: String, fallback: Int) = if (titled) head.indexOf(name) else fallback
        val n = col("name", 0); val p = col("modeandpid", 2); val e = col("equation", 3); val u = col("units", 6); val h = col("header", 7)
        val good = mutableListOf<MakerCode>()
        val bad = mutableListOf<String>()
        for (r in if (titled) rows.drop(1) else rows) {
            fun cell(i: Int) = r.getOrNull(i)?.trim().orEmpty()
            val header = clean(cell(h)).takeUnless { it == "AUTO" }.orEmpty()
            val c = MakerCode(car = car, name = cell(n).take(60), request = clean(cell(p)), formula = cell(e), unit = cell(u).take(12), header = header)
            val why = problem(c)
            if (why == null) good += c else bad += "${c.name.ifBlank { "Line without a name" }}: $why"
        }
        return Import(good, bad)
    }

    private fun csv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row += cell.toString(); cell.clear() }
                !quoted && (c == '\n' || c == '\r') -> { row += cell.toString(); cell.clear(); rows += row; row = mutableListOf() }
                else -> cell.append(c)
            }
            i++
        }
        row += cell.toString()
        rows += row
        return rows
    }
}

/** Keeps the codes in one small file of this app. */
class MakerCodeStore(private val file: File) {
    private val _codes = MutableStateFlow(load())
    val codes: StateFlow<List<MakerCode>> = _codes.asStateFlow()

    /** Saves new and changed codes. Importing the same file twice does not double them. */
    fun put(new: List<MakerCode>) = change { old ->
        fun key(c: MakerCode) = listOf(c.car, c.header, c.request, c.formula, c.name)
        val ids = new.map { it.id }.toSet()
        val kept = old.map { o -> if (o.id in ids) new.first { it.id == o.id } else o }
        val have = kept.map(::key).toMutableSet()
        val known = old.map { it.id }.toSet()
        kept + new.filter { it.id !in known && have.add(key(it)) }
    }

    fun remove(id: String) = change { old -> old.filterNot { it.id == id } }
    fun removeCar(car: String) = change { old -> old.filterNot { it.car == car } }

    private fun change(f: (List<MakerCode>) -> List<MakerCode>) = synchronized(this) {
        val next = f(_codes.value)
        val a = JSONArray()
        next.forEach { c ->
            a.put(JSONObject().put("id", c.id).put("car", c.car).put("name", c.name).put("request", c.request).put("header", c.header).put("reply", c.reply)
                .put("formula", c.formula).put("unit", c.unit).apply { c.low?.let { put("low", it) }; c.high?.let { put("high", it) } })
        }
        // Written beside the old file first, so a crash cannot leave half a file.
        val temp = File(file.path + ".new")
        temp.writeText(a.toString())
        if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
        _codes.update { next }
    }

    private fun load(): List<MakerCode> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            fun num(k: String) = if (o.has(k)) o.getDouble(k) else null
            MakerCode(o.getString("id"), o.getString("car"), o.getString("name"), o.getString("request"), o.optString("header"), o.optString("reply"), o.getString("formula"), o.optString("unit"), num("low"), num("high"))
        }
    }.getOrDefault(emptyList())
}

/**
 * Sends the codes to the control unit they name and puts the adapter back afterwards. Must run while live polling is
 * paused, because the address applies to every request.
 */
class MakerCodeReader(private val client: Elm327Client, private val protocol: ObdProtocol?) {

    suspend fun read(codes: List<MakerCode>): Map<String, MakerResult> {
        val out = linkedMapOf<String, MakerResult>()
        for ((target, group) in codes.groupBy { it.header to it.reply }) {
            val (header, reply) = target
            if (header.isEmpty()) { group.forEach { out[it.id] = one(it) }; continue }
            val refusal = addressProblem(header)
            if (refusal != null) { group.forEach { out[it.id] = MakerResult.Failed(refusal) }; continue }
            try {
                if (address(header, reply)) group.forEach { out[it.id] = one(it) }
                else group.forEach { out[it.id] = MakerResult.Failed("This adapter cannot switch to address $header.") }
            } finally {
                // Also when the page is closed halfway: otherwise normal readings would go to the wrong unit.
                withContext(NonCancellable) { restore() }
            }
        }
        return out
    }

    private val wide: Boolean get() = protocol?.name?.contains("29 bit") == true

    private fun addressProblem(header: String): String? = when {
        protocol?.isCan != true -> "This car does not use CAN, so a control-unit address cannot be used."
        (header.length == 3) == wide -> "This address is for another kind of car network than the connected car uses."
        else -> null
    }

    private suspend fun ok(command: String) = runCatching { client.sendRaw(command, 2_000).contains("OK", ignoreCase = true) }
        .getOrElse { if (it is CancellationException) throw it else false }

    private suspend fun address(header: String, reply: String): Boolean {
        val short = header.length == 3
        val full = if (short) header else header.takeLast(6)
        // Usual pairs: 7E0 answers from 7E8; 18DA10F1 answers from 18DAF110.
        val from = reply.ifEmpty { if (short) "%03X".format(header.toInt(16) + 8) else full.take(2) + full.substring(4, 6) + full.substring(2, 4) }
        if (!ok("ATSH$full")) return false
        ok("ATCRA" + if (short) from else "18" + from.takeLast(6))
        // Long answers need a go-ahead sent to the same unit. Old adapters do not know these commands.
        ok("ATFCSH" + if (short) full else "18$full")
        ok("ATFCSD300000")
        ok("ATFCSM1")
        return true
    }

    private suspend fun restore() {
        ok("ATFCSM0")
        if (!ok("ATCRA")) ok("ATAR")
        ok(if (wide) "ATSHDB33F1" else "ATSH7DF")
    }

    private suspend fun one(c: MakerCode): MakerResult {
        if (!MakerCodeRules.readsOnly(c.request)) return MakerResult.Failed("Blocked: this is not a reading request.")
        val formula = Formula.parse(c.formula).getOrElse { return MakerResult.Failed("Formula: ${it.message}") }
        return try {
            val sent = c.request.chunked(2).map { it.toInt(16) }
            val response = client.send(c.request, 5_000)
            if (response !is ElmResponse.Data) return MakerResult.Failed(
                if (response is ElmResponse.NoData || response is ElmResponse.NoReply) "No answer. This car may not know this code or this address."
                else response.toObdError(c.request)?.userMessage ?: "The answer could not be read.",
            )
            val all = IsoTpAssembler.messages(response.frames.map { IsoTpAssembler.Frame(it.bytes, it.raw, it.header) })
            val echo = listOf(sent[0] + 0x40) + sent.drop(1)
            val hit = all.firstOrNull { it.size > echo.size && it.take(echo.size) == echo }
                ?: return MakerResult.Failed(refusal(all.firstOrNull { it.firstOrNull() == 0x7F && it.getOrNull(2) != 0x78 }?.getOrNull(2)))
            val data = hit.copyOfRange(echo.size, hit.size)
            val raw = data.joinToString(" ") { "%02X".format(it) }
            formula.evaluate(data)?.let { MakerResult.Value(it, raw) } ?: MakerResult.Failed("The answer ($raw) does not fit this formula.")
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            MakerResult.Failed(((t as? ObdException)?.error ?: ObdError.Unknown(t.message ?: "")).userMessage)
        }
    }

    private fun refusal(code: Int?): String = when (code) {
        null -> "The car answered something else."
        0x11, 0x12, 0x31 -> "This control unit does not know this code."
        0x22 -> "Not possible right now. Try with the engine running, or with it off."
        0x33, 0x34 -> "The maker has locked this value."
        0x7E, 0x7F -> "Only available in a workshop session."
        else -> "The control unit refused (%02X).".format(code)
    }
}
