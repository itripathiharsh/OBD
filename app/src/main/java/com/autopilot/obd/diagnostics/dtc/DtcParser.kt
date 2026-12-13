package com.autopilot.obd.diagnostics.dtc

/**
 * A decoded diagnostic trouble code.
 *
 * [system] is derived from the first two bits of byte 0 (P/C/B/U). We never assume every code is a
 * powertrain code: body, chassis and network codes can appear in generic responses on some vehicles.
 */
data class DiagnosticCode(
    val code: String,
    val system: CodeSystem,
    val type: CodeType,
    val standardDescription: String?,
    val isGenericDefinition: Boolean,
    val raw: String = "",
) {
    val displayCode: String get() = code.uppercase()
}

enum class CodeSystem(val label: String, val letter: Char) {
    POWERTRAIN("Powertrain", 'P'),
    CHASSIS("Chassis", 'C'),
    BODY("Body", 'B'),
    NETWORK("Network", 'U'),
}

/**
 * Who defines a code's meaning (SAE J2012). Powertrain: P0, P2 and P34-P39 are standard, P1 and
 * P30-P33 belong to the manufacturer. Body, chassis and network: 0 and 3 standard, 1 and 2 manufacturer.
 */
enum class CodeType(val label: String) {
    GENERIC("Standard code"),
    MANUFACTURER("Manufacturer specific"),
    ;

    companion object {
        fun of(code: String): CodeType {
            val c = code.uppercase()
            val second = c.getOrNull(1) ?: return GENERIC
            return when {
                c[0] == 'P' && second == '1' -> MANUFACTURER
                c[0] == 'P' && second == '3' && (c.getOrNull(2) ?: '4') in '0'..'3' -> MANUFACTURER
                c[0] != 'P' && second in '1'..'2' -> MANUFACTURER
                else -> GENERIC
            }
        }
    }
}

object DtcParser {

    /**
     * Parses the payload of service 03/07/0A replies.
     *
     * Accepted shapes:
     *  - `43 01 33 00 00 00 00` (3 codes per 6-byte data block, zero-padded)
     *  - `43 01 33 81 20` (paired bytes with no padding)
     *  - CAN replies with a frame counter byte: `43 02 01 33 81 20`
     *
     * The same 2-byte pair can represent different codes depending on the service, so the caller
     * supplies [service].
     */
    fun parse(service: Int, payload: IntArray, isCan: Boolean? = null): List<DiagnosticCode> =
        parseMessage(service, payload, isCan).codes

    /** [complete] is false when the module announced more codes than arrived. */
    data class Parsed(val codes: List<DiagnosticCode>, val complete: Boolean)

    /** Decodes one control unit's message. Pass each module's payload separately. */
    fun parseMessage(service: Int, payload: IntArray, isCan: Boolean? = null): Parsed {
        if (payload.isEmpty() || payload[0] != service + 0x40) return Parsed(emptyList(), false)
        var data = payload.copyOfRange(1, payload.size).toList()
        var complete = true

        // CAN replies start with a code count, so count + pairs is an odd length. Older protocols send
        // bare pairs, an even length. Without a known protocol the length decides.
        val declared = data.firstOrNull() ?: return Parsed(emptyList(), false)
        val available = (data.size - 1) / 2
        if (isCan != false && (data.size % 2 == 1 || (isCan == true && declared <= available))) {
            complete = declared <= available
            data = data.drop(1).take(minOf(declared, available) * 2)
        }

        val codes = mutableListOf<DiagnosticCode>()
        var i = 0
        while (i + 1 < data.size) {
            val a = data[i] and 0xFF
            val b = data[i + 1] and 0xFF
            i += 2
            if (a == 0 && b == 0) continue // padding
            codes += decodePair(a, b, raw = "%02X%02X".format(a, b))
        }
        return Parsed(codes.distinctBy { it.code }, complete)
    }

    /** Decodes the 2-byte DTC representation used on 2005+ (first 2 bits select the system). */
    fun decodePair(a: Int, b: Int, raw: String = ""): DiagnosticCode {
        val systemBits = (a shr 6) and 0x03
        val system = when (systemBits) {
            0 -> CodeSystem.POWERTRAIN
            1 -> CodeSystem.CHASSIS
            2 -> CodeSystem.BODY
            3 -> CodeSystem.NETWORK
            else -> CodeSystem.POWERTRAIN
        }
        val second = (a shr 4) and 0x03
        val third = a and 0x0F
        val code = "%c%d%X%02X".format(system.letter, second, third, b)
        val description = GenericDtcLibrary.lookup(code)
        return DiagnosticCode(
            code = code,
            system = system,
            type = CodeType.of(code),
            standardDescription = description?.summary,
            isGenericDefinition = description != null,
            raw = raw,
        )
    }

    /** Decodes the legacy non-CAN 2-digit body-code form (first byte 0 -> second byte is the code). */
    fun decodeLegacy(codeByte: Int): String = "P0%02X".format(codeByte)
}
