package com.autopilot.obd.obd.elm327

import com.autopilot.obd.core.errors.ObdError

/**
 * A single line of hex data returned by the adapter.
 *
 * [bytes] holds the **payload only**: when ATH1 is enabled the leading header (printed as three hex
 * characters such as `7E8`) is stripped here and kept in [header]. Older code mistakenly stored the
 * header inside [bytes] as if it were bytes, which double-shifted every payload by one byte.
 */
data class HexFrame(
    val bytes: IntArray,
    val raw: String,
    val header: String? = null,
) {
    /** Payload bytes. Retained for callers that used the old accessor. */
    val payload: IntArray get() = bytes

    fun toHex(): String = bytes.joinToString(" ") { "%02X".format(it) }

    override fun equals(other: Any?): Boolean =
        other is HexFrame && bytes.contentEquals(other.bytes) && header == other.header

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + (header?.hashCode() ?: 0)

    override fun toString(): String = raw
}

/**
 * Parsed ELM327 reply. The adapter mixes data frames and textual status messages in the same
 * stream, so the parser normalises everything into this type instead of letting screens sniff text.
 */
sealed interface ElmResponse {
    /** One or more hex frames. Multi-frame CAN payloads appear as several frames when headers are on. */
    data class Data(val frames: List<HexFrame>) : ElmResponse

    /** "NO DATA": the ECU did not answer. Not an adapter failure. */
    data object NoData : ElmResponse

    /** "STOPPED" or "<RX ERROR": request cancelled by the adapter. */
    data class Stopped(val raw: String) : ElmResponse

    /** Literal "ERROR". */
    data object Error : ElmResponse

    /** Literal "?" – command not understood. */
    data object Unsupported : ElmResponse

    /** "UNABLE TO CONNECT" – protocol negotiation failed. */
    data object UnableToConnect : ElmResponse

    /** "BUS INIT: ...ERROR", "BUS ERROR", "<DATA ERROR". */
    data class BusError(val raw: String) : ElmResponse

    /** Adapter replied with something non-hex that is not a known error (banner, SEARCHING..., etc). */
    data class Message(val raw: String) : ElmResponse

    /** Nothing came back before the timeout. */
    data object NoReply : ElmResponse

    val isData: Boolean get() = this is Data

    fun toObdError(command: String): ObdError? = when (this) {
        is Data -> null
        is NoData -> ObdError.NoData(command)
        is Stopped -> ObdError.Stopped(raw)
        is Error -> ObdError.Unknown("Adapter returned ERROR for $command", detail = "ERROR")
        is Unsupported -> ObdError.UnsupportedCommand(command)
        is UnableToConnect -> ObdError.UnableToConnect(command)
        is BusError -> ObdError.BusError(raw)
        is NoReply -> ObdError.Timeout(command)
        is Message -> null
    }
}

private val PROGRESS_PREFIX = Regex("^(BUS INIT:?\\s*\\.*\\s*OK|SEARCHING\\.*)", RegexOption.IGNORE_CASE)
private val HEX_LINE = Regex("^[0-9A-Fa-f ]+$")

/**
 * Parses raw adapter output into [ElmResponse].
 *
 * Handles: echoed commands, CR/LF and prompt characters, spaces (ATS0), headers (ATH1) and the
 * standard error keywords. It never throws on malformed data: unrecognisable lines become a
 * [ElmResponse.Message] so callers can log the adapter behaviour instead of crashing.
 */
object ElmResponseParser {

    fun parse(raw: String, echoOf: String? = null): ElmResponse {
        var text = raw.replace(">", "\r")
        if (text.isBlank()) return ElmResponse.NoReply

        var lines = text.split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        // Drop the echoed command (some clones ignore ATE0).
        if (echoOf != null) {
            val normalisedEcho = echoOf.trim().replace(" ", "").uppercase()
            lines = lines.filterIndexed { index, line ->
                !(index == 0 && line.replace(" ", "").uppercase() == normalisedEcho)
            }
        }

        val messages = mutableListOf<String>()
        val frames = mutableListOf<HexFrame>()

        // CAN multi-frame with headers off (CAF on) prints a byte-count line ("014") followed by
        // indexed segments ("0:490201…", "1:…"). Join each count+segments group into one frame.
        if (lines.any { SEGMENT_LINE.matches(it) }) {
            val grouped = assembleSegments(lines)
            if (grouped.isNotEmpty()) return ElmResponse.Data(grouped)
        }

        for (original in lines) {
            // "BUS INIT: ...OK" and "SEARCHING..." are progress text, not failures. The vehicle's answer
            // follows on the next line, or on the same line with some adapters.
            val line = PROGRESS_PREFIX.replace(original, "").trim()
            if (line.isEmpty()) { messages += original; continue }
            val upper = line.uppercase()
            when {
                upper.startsWith("NO DATA") -> return ElmResponse.NoData
                upper.startsWith("STOPPED") || upper.startsWith("<RX ERROR") ->
                    return ElmResponse.Stopped(line)
                upper == "ERROR" || upper.startsWith("ERROR") -> return ElmResponse.Error
                upper == "?" -> return ElmResponse.Unsupported
                upper.startsWith("UNABLE TO CONNECT") -> return ElmResponse.UnableToConnect
                upper.startsWith("BUS INIT") || upper.startsWith("BUS ERROR") ||
                    upper.contains("<DATA ERROR") || upper.contains("<RX ERROR") || upper.startsWith("BUS BUSY") || upper.startsWith("CAN ERROR") ||
                    upper.startsWith("FB ERROR") || upper.startsWith("BUFFER FULL") -> return ElmResponse.BusError(line)
                upper.startsWith("SEARCHING") || upper.startsWith("ELM327") -> messages += line
                else -> {
                    val frame = parseHexLine(line)
                    if (frame != null) frames += frame else messages += line
                }
            }
        }

        return when {
            frames.isNotEmpty() -> ElmResponse.Data(frames)
            messages.isNotEmpty() -> ElmResponse.Message(messages.joinToString(" | "))
            else -> ElmResponse.NoReply
        }
    }

    /**
     * Parses one hex line, separating a leading 11-bit CAN header when ATH1 is enabled.
     *
     * The ELM327 prints the header as **three hex characters** (`7E8`), not a byte pair, so the line
     * length is odd and a naive "split every two characters" split corrupts the payload. We detect
     * the header first, then parse the remaining data in byte pairs.
     */
    private val SEGMENT_LINE = Regex("^([0-9A-Fa-f])\\s*:\\s*([0-9A-Fa-f ]+)$")
    private val COUNT_LINE = Regex("^[0-9A-Fa-f]{3}$")

    private class Segments(val expected: Int?) {
        val bytes = mutableListOf<Int>()
        val raw = StringBuilder()
        var next = 0
        val full get() = expected != null && bytes.size >= expected
        fun frame(): HexFrame? = if (bytes.isEmpty()) null else
            HexFrame(bytes = (expected?.let { bytes.take(it) } ?: bytes).toIntArray(), raw = raw.toString().trim(), header = null)
    }

    /** Rebuilds each module's message, also when two modules' lines arrive interleaved. */
    private fun assembleSegments(lines: List<String>): List<HexFrame> {
        val out = mutableListOf<Any>()
        val open = mutableListOf<Segments>()
        fun begin(expected: Int?) = Segments(expected).also { open += it; out += it }
        for (original in lines) {
            val line = PROGRESS_PREFIX.replace(original, "").trim()
            val seg = SEGMENT_LINE.matchEntire(line)
            when {
                COUNT_LINE.matches(line) -> begin(line.toInt(16)).raw.append(line).append(' ')
                seg != null -> {
                    val index = seg.groupValues[1].toInt(16)
                    val hex = seg.groupValues[2].replace(" ", "")
                    if (hex.length % 2 != 0) continue
                    val target = open.firstOrNull { !it.full && it.next == index } ?: if (index == 0) begin(null) else continue
                    for (i in hex.indices step 2) target.bytes += hex.substring(i, i + 2).toInt(16)
                    target.next = (index + 1) and 0x0F
                    target.raw.append(line).append(' ')
                }
                // A plain single-frame line from another ECU: keep it as its own frame.
                else -> parseHexLine(line)?.let { out += it }
            }
        }
        return out.mapNotNull { if (it is Segments) it.frame() else it as HexFrame }
    }

    fun parseHexLine(line: String): HexFrame? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || !HEX_LINE.matches(trimmed)) return null

        var parts = trimmed.split(' ', '\t').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null

        // With ATS0 the header and data arrive as one run: "7E8064100..." or "18DAF110064100...".
        val run = parts.joinToString("").uppercase()
        if (run.length >= 12 && run.length % 2 == 0 && run.startsWith("18DAF1")) {
            val data = IntArray((run.length - 8) / 2) { i -> run.substring(8 + i * 2, 10 + i * 2).toInt(16) }
            return HexFrame(bytes = data, raw = trimmed, header = run.take(8))
        }
        if (parts.size == 1 && run.length >= 7 && run.length % 2 == 1) parts = listOf(run.take(3), run.drop(3))

        // A 3-character first token is a header candidate (e.g. 7E8), never a payload byte.
        var header: String? = null
        var tokenIndex = 0
        val firstToken = parts.first()
        if (firstToken.length == 3) {
            val id = firstToken.toIntOrNull(16)
            if (id != null && isStandardCanId(id) && parts.size > 1) {
                header = firstToken.uppercase()
                tokenIndex = 1
            } else {
                return null
            }
        }

        // Join the payload tokens, tolerating "410C1AF8" style output with no separators.
        val payloadHex = parts.drop(tokenIndex).joinToString("").replace("\t", "")
        if (payloadHex.isEmpty() || payloadHex.length % 2 != 0) return null
        if (payloadHex.any { !it.isDigit() && it.uppercaseChar() !in 'A'..'F' }) return null
        if (!payloadHex.any { it.isDigit() }) return null

        val bytes = IntArray(payloadHex.length / 2) { i ->
            payloadHex.substring(i * 2, i * 2 + 2).toInt(16)
        }
        return HexFrame(bytes = bytes, raw = trimmed, header = header)
    }

    /**
     * Standard 11-bit OBD CAN identifiers.
     *
     * 0x7E0-0x7E7 are request IDs, 0x7E8-0x7EF the matching responses, 0x7D0-0x7DF legacy tool IDs.
     * 0x180-0x1FF appears on vehicles where the gateway uses J1939-style addressing. Anything else
     * stays payload so we never silently drop data.
     */
    private fun isStandardCanId(id: Int): Boolean =
        id in 0x7E0..0x7EF || id in 0x7D0..0x7DF || id in 0x180..0x1FF
}
