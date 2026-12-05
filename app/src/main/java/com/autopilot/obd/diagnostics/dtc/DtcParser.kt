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

/** SAE J2012 classification: 00 = generic, 01 = manufacturer-specific, 10/11 = reserved/other. */
enum class CodeType(val label: String) {
    GENERIC("Generic (SAE)"),
    MANUFACTURER("Manufacturer specific"),
    RESERVED("Reserved"),
    OTHER("Other"),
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
    fun parse(service: Int, payload: IntArray): List<DiagnosticCode> {
        if (payload.isEmpty()) return emptyList()
        val expected = service + 0x40
        if (payload[0] != expected) return emptyList()
        var data = payload.copyOfRange(1, payload.size).toList()

        // ISO 15765 CAN replies include a code-count byte as the first data byte for 03/07/0A.
        if (data.isNotEmpty()) {
            val declared = data[0]
            val possiblePairs = (data.size - 1) / 2
            if (declared in 0..possiblePairs.coerceAtMost(0x7F) && declared * 2 + 1 == data.size) {
                data = data.drop(1)
            } else if (declared in 1..0x7F && (data.size - 1) >= declared * 2 && (data.size - 1) == declared * 2) {
                data = data.drop(1)
            }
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
        return codes.distinctBy { it.code }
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
        val typeBits = (a shr 4) and 0x03
        val type = when (typeBits) {
            0 -> CodeType.GENERIC
            1 -> CodeType.MANUFACTURER
            2 -> CodeType.MANUFACTURER
            else -> CodeType.OTHER
        }
        val digit1 = (systemBits)
        val second = typeBits
        val third = a and 0x0F
        val code = "%c%d%X%02X".format(system.letter, second, third, b)
        val description = GenericDtcLibrary.lookup(code)
        return DiagnosticCode(
            code = code,
            system = system,
            type = type,
            standardDescription = description?.summary,
            isGenericDefinition = description != null,
            raw = raw,
        )
    }

    /** Decodes the legacy non-CAN 2-digit body-code form (first byte 0 -> second byte is the code). */
    fun decodeLegacy(codeByte: Int): String = "P0%02X".format(codeByte)
}
