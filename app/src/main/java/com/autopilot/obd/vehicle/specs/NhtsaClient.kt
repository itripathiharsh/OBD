package com.autopilot.obd.vehicle.specs

import com.autopilot.obd.analysis.FuelKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * NHTSA vPIC client (free, no key). Decodes VINs of vehicles sold in the US; for other markets it
 * returns empty fields with error code 7, which we surface as "not in NHTSA" rather than guessing.
 */
class NhtsaClient(private val base: String = "https://vpic.nhtsa.dot.gov/api/vehicles") {

    sealed interface Outcome {
        data class Decoded(val specs: VehicleSpecs, val note: String?) : Outcome
        data class NotCovered(val reason: String) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    suspend fun decode(vin: String): Outcome = withContext(Dispatchers.IO) {
        try {
            parseDecode(get("$base/decodevinvalues/${enc(vin)}?format=json"))
        } catch (t: Throwable) {
            Outcome.Failed(t.message ?: "Network error")
        }
    }

    suspend fun models(make: String, year: Int): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val json = MiniJson.parse(get("$base/GetModelsForMakeYear/make/${enc(make)}/modelyear/$year?format=json")) as? Map<*, *>
            (json?.get("Results") as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.get("Model_Name") as? String }.distinct().sorted()
        }.getOrDefault(emptyList())
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("User-Agent", "AutoPilot-OBD/1.0")
        try {
            if (c.responseCode != 200) throw IllegalStateException("NHTSA answered HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        /** Normalises a vPIC `decodevinvalues` body. Pure, for tests. */
        fun parseDecode(body: String): Outcome {
            val root = MiniJson.parse(body) as? Map<*, *> ?: return Outcome.Failed("Unreadable answer from NHTSA")
            val r = (root["Results"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: return Outcome.Failed("No results")
            fun s(key: String): String? = (r[key] as? String)?.trim()?.takeIf { it.isNotEmpty() && it != "Not Applicable" }
            val errors = s("ErrorCode").orEmpty().split(',').map { it.trim() }
            val make = s("Make")
            if (make == null && "7" in errors) {
                return Outcome.NotCovered("This manufacturer is not registered with NHTSA, so its VINs are not in the US database.")
            }
            if (make == null) return Outcome.NotCovered(s("ErrorText") ?: "NHTSA could not decode this VIN.")

            val electrification = s("ElectrificationLevel").orEmpty().lowercase()
            val fuel = when {
                "bev" in electrification || s("FuelTypePrimary").orEmpty().equals("Electric", true) -> FuelKind.ELECTRIC
                "hev" in electrification || "phev" in electrification -> FuelKind.HYBRID
                else -> FuelKind.parse(s("FuelTypePrimary"))
            }
            val turbo = s("Turbo")
            val other = (s("OtherEngineInfo").orEmpty() + " " + s("EngineModel").orEmpty()).lowercase()
            val aspiration = when {
                turbo.equals("Yes", true) || "turbo" in other -> Aspiration.TURBO
                "supercharg" in other -> Aspiration.SUPERCHARGED
                turbo.equals("No", true) -> Aspiration.NATURAL
                else -> Aspiration.UNKNOWN
            }
            val cc = s("DisplacementCC")?.toDoubleOrNull()?.roundToInt()
                ?: s("DisplacementL")?.toDoubleOrNull()?.let { (it * 1000).roundToInt() }
            val hp = s("EngineHP")?.toDoubleOrNull() ?: s("EngineKW")?.toDoubleOrNull()?.let { it * 1.341 }
            val kerb = s("CurbWeightLB")?.toDoubleOrNull()?.let { (it * 0.4536).roundToInt() }
            val specs = VehicleSpecs(
                vin = s("VIN")?.takeIf { it.length == 17 && '*' !in it },
                make = make.lowercase().replaceFirstChar { it.uppercase() }.let { if (make.length <= 4) make else it },
                model = s("Model"),
                year = s("ModelYear")?.toIntOrNull(),
                variant = listOfNotNull(s("Trim"), s("Series")).distinct().joinToString(" ").ifBlank { null },
                fuel = fuel,
                displacementCc = cc,
                cylinders = s("EngineCylinders")?.toIntOrNull(),
                aspiration = aspiration,
                transmission = Transmission.parse(s("TransmissionStyle")),
                maxPowerHp = hp?.let { Math.round(it * 10) / 10.0 },
                curbWeightKg = kerb,
            )
            val note = if (errors.any { it != "0" && it.isNotEmpty() }) s("ErrorText")?.substringBefore(';') else null
            return Outcome.Decoded(specs, note)
        }
    }
}

/** Minimal JSON reader (objects, arrays, strings, numbers, booleans, null). Enough for vPIC. */
object MiniJson {
    fun parse(text: String): Any? = Reader(text).run { val v = value(); v }

    private class Reader(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> num()
            }
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); i++ // ':'
                m[k] = value(); ws()
                if (s[i] == ',') { i++; continue }
                i++; return m
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++; ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l += value(); ws()
                if (s[i] == ',') { i++; continue }
                i++; return l
            }
        }
        fun str(): String {
            val b = StringBuilder()
            i++
            while (s[i] != '"') {
                val c = s[i++]
                if (c == '\\') {
                    when (val e = s[i++]) {
                        'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b'); 'f' -> b.append('\u000C')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> b.append(e)
                    }
                } else b.append(c)
            }
            i++
            return b.toString()
        }
        fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }
    }
}
