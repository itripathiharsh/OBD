package com.autopilot.obd.vehicle.vin

import java.util.Calendar

/** Result of checking a VIN string. [problems] is empty for a structurally valid VIN. */
data class VinCheck(
    val vin: String,
    val problems: List<String>,
    val maker: String?,
    val country: String?,
    val modelYear: Int?,
    /** Null when the check digit does not apply (outside North America) or cannot be computed. */
    val checkDigitOk: Boolean?,
) {
    val valid: Boolean get() = problems.isEmpty()
}

/**
 * ISO 3779 VIN helpers: structure, check digit, manufacturer (WMI) and model year.
 *
 * Only the structure is mandatory worldwide. The position-9 check digit is required in North
 * America only, so outside it a mismatch is reported but never treated as invalid. Position 10 is the
 * model year in North America only, so no year is given for other VINs: makers elsewhere use it freely.
 */
object Vin {
    private val ALLOWED = Regex("^[A-HJ-NPR-Z0-9]{17}$")
    private const val YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789"
    private val WEIGHTS = intArrayOf(8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2)

    fun normalise(input: String): String = input.uppercase().filter { !it.isWhitespace() && it != '-' }

    fun check(input: String, now: Int = Calendar.getInstance().get(Calendar.YEAR)): VinCheck {
        val vin = normalise(input)
        val problems = mutableListOf<String>()
        if (vin.length != 17) problems += "A VIN has 17 characters; this has ${vin.length}."
        val bad = vin.filter { it in "IOQ" }.toSet()
        if (bad.isNotEmpty()) problems += "VINs never use the letters I, O or Q (found ${bad.joinToString()}). Check for 1 or 0."
        if (vin.any { !it.isLetterOrDigit() }) problems += "Only letters and digits are allowed."
        val structural = problems.isEmpty() && ALLOWED.matches(vin)
        val wmi = vin.take(3)
        val northAmerica = vin.firstOrNull() in '1'..'5'
        val digitOk = if (structural) checkDigit(vin)?.let { it == vin[8] } else null
        if (structural && northAmerica && digitOk == false) {
            problems += "The check digit (position 9) does not match. One character is probably mistyped."
        }
        return VinCheck(
            vin = vin,
            problems = problems,
            maker = if (vin.length >= 3) maker(wmi) else null,
            country = vin.firstOrNull()?.let { country(vin.take(2)) },
            modelYear = if (northAmerica && vin.length >= 10) northAmericanYear(vin, now) else null,
            checkDigitOk = if (northAmerica) digitOk else null,
        )
    }

    fun checkDigit(vin: String): Char? {
        if (vin.length != 17) return null
        var sum = 0
        for (i in 0 until 17) {
            val v = transliterate(vin[i]) ?: return null
            sum += v * WEIGHTS[i]
        }
        val r = sum % 11
        return if (r == 10) 'X' else ('0' + r)
    }

    private fun transliterate(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        'A', 'J' -> 1
        'B', 'K', 'S' -> 2
        'C', 'L', 'T' -> 3
        'D', 'M', 'U' -> 4
        'E', 'N', 'V' -> 5
        'F', 'W' -> 6
        'G', 'P', 'X' -> 7
        'H', 'Y' -> 8
        'R', 'Z' -> 9
        else -> null
    }

    /** The letter repeats every 30 years; position 7 tells which cycle: a letter means 2010 or later. */
    private fun northAmericanYear(vin: String, now: Int): Int? {
        val index = YEAR_CODES.indexOf(vin[9])
        if (index < 0) return null
        return (1980 + index + if (vin[6].isLetter()) 30 else 0).takeIf { it <= now + 1 }
    }

    /** Position-10 year code. Returns the latest matching year that is at most next year. */
    fun modelYear(code: Char, now: Int = Calendar.getInstance().get(Calendar.YEAR)): Int? {
        val index = YEAR_CODES.indexOf(code.uppercaseChar())
        if (index < 0) return null
        var year = 1980 + index
        while (year + 30 <= now + 1) year += 30
        return year
    }

    fun maker(wmi: String): String? = WMI[wmi.uppercase()] ?: WMI2[wmi.take(2).uppercase()]

    private fun country(prefix: String): String? {
        val c = prefix[0]
        val d = prefix.getOrElse(1) { ' ' }
        return when (c) {
            in '1'..'5' -> if (c == '2') "Canada" else if (c == '3') "Mexico" else "United States"
            'J' -> "Japan"
            'K' -> "South Korea"
            'L' -> "China"
            'M' -> when (d) {
                in 'A'..'E' -> "India"
                in 'F'..'K' -> "Indonesia"
                in 'L'..'R' -> "Thailand"
                'Z' -> "India"
                else -> null
            }
            'S' -> if (d in 'A'..'M') "United Kingdom" else "Europe"
            'T' -> if (d in 'J'..'P') "Czech Republic" else "Europe"
            'V' -> if (d in 'F'..'R') "France" else if (d in 'S'..'W') "Spain" else "Europe"
            'W' -> "Germany"
            'Y' -> "Sweden / Finland"
            'Z' -> "Italy"
            '9' -> "Brazil"
            else -> null
        }
    }

    /** Manufacturer by 3-character WMI. Kept to codes we are confident about; unknown codes stay null. */
    private val WMI = mapOf(
        // India
        "MA1" to "Mahindra", "MA3" to "Maruti Suzuki", "MA6" to "Chevrolet (GM India)", "MA7" to "Mitsubishi (Hindustan Motors)",
        "MAJ" to "Ford India", "MAK" to "Honda Cars India", "MAL" to "Hyundai Motor India", "MAT" to "Tata Motors",
        "MBJ" to "Toyota Kirloskar", "MBR" to "Mercedes-Benz India", "MEE" to "Renault India", "MDH" to "Nissan India",
        "MEX" to "Skoda / Volkswagen India", "MZB" to "Kia India",
        "MZ7" to "MG Motor India", "MCA" to "Jeep / Fiat India", "MZZ" to "Citroën India",
        // Japan / Korea
        "JHM" to "Honda", "JHL" to "Honda", "JTD" to "Toyota", "JTE" to "Toyota", "JTM" to "Toyota", "JTN" to "Toyota",
        "JN1" to "Nissan", "JN8" to "Nissan", "JM1" to "Mazda", "JF1" to "Subaru", "JS2" to "Suzuki", "JS3" to "Suzuki",
        "KMH" to "Hyundai", "KNA" to "Kia", "KND" to "Kia",
        // Europe
        "WVW" to "Volkswagen", "WV1" to "Volkswagen Commercial", "WV2" to "Volkswagen", "WBA" to "BMW", "WBS" to "BMW M",
        "WDD" to "Mercedes-Benz", "WDB" to "Mercedes-Benz", "W1K" to "Mercedes-Benz", "WAU" to "Audi", "WP0" to "Porsche",
        "TMB" to "Skoda", "VF1" to "Renault", "VF3" to "Peugeot", "VF7" to "Citroën", "ZFA" to "Fiat", "YV1" to "Volvo",
        "SAL" to "Land Rover", "SAJ" to "Jaguar", "VSS" to "SEAT",
        // North America
        "1HG" to "Honda", "2HG" to "Honda", "1FA" to "Ford", "1FT" to "Ford", "1G1" to "Chevrolet", "1GC" to "Chevrolet",
        "1N4" to "Nissan", "4T1" to "Toyota", "5YJ" to "Tesla", "3VW" to "Volkswagen", "5NP" to "Hyundai", "5XY" to "Kia",
    )
    private val WMI2 = mapOf("JT" to "Toyota", "WD" to "Mercedes-Benz")
}

/** Extracts a VIN from ECU payloads. Pure functions so they can be unit-tested against captured bytes. */
object VinParser {

    /**
     * Mode 09 PID 02. CAN: `49 02 01` (NODI) then 17 ASCII bytes. Legacy K-line/J1850: five
     * 7-byte messages `49 02 nn d d d d`, the first padded with 00s, which the assembler concatenates.
     */
    fun fromMode09(payload: IntArray): String? {
        if (payload.size < 3 || payload[0] != 0x49 || payload[1] != 0x02) return null
        val data: List<Int> = if (payload.size % 7 == 0 && payload.size >= 14 &&
            (payload.indices step 7).all { payload[it] == 0x49 && payload[it + 1] == 0x02 }
        ) {
            (payload.indices step 7).map { payload.copyOfRange(it, it + 7) }
                .sortedBy { it[2] }
                .flatMap { it.drop(3) }
        } else {
            payload.drop(3)
        }
        return fromAscii(data)
    }

    /** UDS ReadDataByIdentifier F190: `62 F1 90` then ASCII. */
    fun fromUds(payload: IntArray): String? {
        if (payload.size < 4 || payload[0] != 0x62 || payload[1] != 0xF1 || payload[2] != 0x90) return null
        return fromAscii(payload.drop(3))
    }

    private fun fromAscii(bytes: List<Int>): String? {
        val text = bytes.filter { it in 0x30..0x39 || it in 0x41..0x5A }.map { it.toChar() }.joinToString("")
        val vin = if (text.length > 17) text.takeLast(17) else text
        return vin.takeIf { Vin.check(it).let { c -> c.vin.length == 17 && c.problems.none { p -> !p.startsWith("The check digit") } } }
    }
}
