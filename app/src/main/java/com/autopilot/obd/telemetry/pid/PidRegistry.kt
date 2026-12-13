package com.autopilot.obd.telemetry.pid

import com.autopilot.obd.core.common.Units

/** Grouping used by the dashboards and the live-data explorer filters. */
enum class PidCategory(val label: String) {
    ENGINE("Engine"),
    FUEL("Fuel"),
    AIR("Air & intake"),
    ELECTRICAL("Electrical"),
    EMISSIONS("Emissions"),
    VEHICLE("Vehicle"),
    TRANSMISSION("Transmission"),
    OTHER("Other"),
}

/** Polling tier. The scheduler uses this to split fast and slow parameters. */
enum class PollPriority(val weight: Int) {
    HIGH(0),
    MEDIUM(1),
    LOW(2),
}

/**
 * A single standard OBD-II parameter.
 *
 * [decoder] receives the payload bytes that follow the "41 <pid>" response header, exactly as the
 * ELM327 returns them. Implementations must return null when there are not enough bytes instead of
 * inventing a value.
 *
 * Formulas follow SAE J1979 / ISO 15031-5 (mode 01). We deliberately do not invent formulas for
 * PIDs whose scaling is manufacturer-specific; those are flagged in [note].
 */
data class PidDefinition(
    val pid: Int,
    val name: String,
    val shortName: String,
    val description: String,
    val unit: String,
    val decimals: Int = 1,
    val min: Double? = null,
    val max: Double? = null,
    val category: PidCategory = PidCategory.OTHER,
    val priority: PollPriority = PollPriority.LOW,
    val intervalMs: Long = 1000L,
    val formula: String,
    val note: String? = null,
    val imperialUnit: String? = null,
    val toImperial: ((Double) -> Double)? = null,
    val decoder: (IntArray) -> Double?,
    /**
     * Set on a secondary value of a multi-value PID (e.g. the current of a wide-band O2 sensor, or
     * sensor B of PID 67). Its [pid] is then a synthetic key from [PidRegistry.channel]; it is decoded
     * from the same response as [sourcePid] and never requested on its own.
     */
    val sourcePid: Int? = null,
) {
    /** The PID actually sent to the vehicle. */
    val requestPid: Int get() = sourcePid ?: pid
    val hex: String get() = "%02X".format(requestPid) + if (sourcePid != null) "·" + (pid and 0xF) else ""
    val request: String get() = "01" + "%02X".format(requestPid)

    /** True when the vehicle reported this value's PID as supported. */
    fun supportedIn(supported: Set<Int>): Boolean = requestPid in supported
}

object PidRegistry {

    private fun byteCount(bytes: IntArray, required: Int) = bytes.size >= required

    /** Unsigned 16-bit big-endian word. */
    private fun word(bytes: IntArray, index: Int): Int = (bytes[index] and 0xFF) shl 8 or (bytes[index + 1] and 0xFF)

    /** Signed 16-bit big-endian word. */
    private fun signedWord(bytes: IntArray, index: Int): Int {
        val raw = word(bytes, index)
        return if (raw > 0x7FFF) raw - 0x10000 else raw
    }

    private fun pctA(bytes: IntArray): Double? = if (byteCount(bytes, 1)) bytes[0] * 100.0 / 255.0 else null
    private fun tempA(bytes: IntArray): Double? = if (byteCount(bytes, 1)) bytes[0] - 40.0 else null
    /**
     * Fuel trim PIDs 06..09 return a single byte A where 128 is 0% and each unit is 100/128 %.
     * Some ECUs append padding bytes; we read A and ignore anything after it.
     */
    private fun trimB(bytes: IntArray): Double? =
        if (byteCount(bytes, 1)) (bytes[0] - 128) * 100.0 / 128.0 else null

    private fun trimBank(bank: Int, shortTerm: Boolean): (IntArray) -> Double? = { bytes ->
        if (bytes.isEmpty()) null else (bytes[0] - 128) * 100.0 / 128.0
    }

    /**
     * Builds the definition for one oxygen-sensor position (PID 0x14..0x1B).
     *
     * SAE J1979 defines 0x14..0x1B as *positions* in a list declared by PID 0x13 (2 banks x 4
     * sensors) or 0x1D (4 banks x 2 sensors). These are the names for the common 2-bank layout;
     * [find] and [all] rename them when the car declared PID 1D ([fourBankOxygen]). The previous index formula stepped banks by two and produced
     * 0x16/0x17 twice, so `find()` returned the wrong sensor and two positions were never polled.
     */
    private fun oxygenSensor(bank: Int, sensor: Int): PidDefinition {
        val index = (bank - 1) * 4 + (sensor - 1)
        val pid = 0x14 + index
        return PidDefinition(
            pid = pid,
            name = "O2 Sensor $bank/$sensor Voltage",
            shortName = "O2 B${bank}S$sensor",
            description = "Output voltage of the heated oxygen sensor in bank $bank, sensor $sensor. " +
                "Values oscillating between roughly 0.1 V and 0.9 V indicate an active switching sensor on " +
                "stoichiometric petrol engines.",
            unit = Units.VOLT,
            decimals = 3,
            min = 0.0,
            max = 1.275,
            category = PidCategory.EMISSIONS,
            priority = PollPriority.MEDIUM,
            intervalMs = 1000L,
            formula = "A / 200",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0] / 200.0 else null },
        )
    }

    private val definitions: List<PidDefinition> = (listOf(
        // ------------------------------------------------------------------ Engine core
        PidDefinition(
            0x04, "Calculated Engine Load", "Load",
            "Normalised engine load calculated from airflow against the maximum the ECU expects. " +
                "Idle is typically 15-25%, cruise 25-45%, hard acceleration above 70%.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.HIGH, 250L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x05, "Engine Coolant Temperature", "Coolant",
            "Coolant temperature measured by the engine coolant temperature sensor. " +
                "Normal operating range is roughly 80-100 °C on most modern engines.",
            Units.CELSIUS, 0, -40.0, 215.0, PidCategory.ENGINE, PollPriority.HIGH, 1000L,
            formula = "A - 40",
            imperialUnit = Units.FAHRENHEIT,
            toImperial = { Units.celsiusToFahrenheit(it) },
            decoder = ::tempA,
        ),
        PidDefinition(
            0x06, "Short Term Fuel Trim Bank 1", "STFT B1",
            "Immediate fuel correction applied by the ECU to Bank 1. Positive values add fuel (lean " +
                "condition), negative values remove fuel (rich condition). Beyond ±10% sustained deserves a look.",
            Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, PollPriority.MEDIUM, 500L,
            formula = "(A - 128) * 100 / 128",
            note = "Bank 1 refers to the cylinder bank containing cylinder 1.",
            decoder = ::trimB,
        ),
        PidDefinition(
            0x07, "Long Term Fuel Trim Bank 1", "LTFT B1",
            "Learned fuel correction for Bank 1 stored by the ECU. Large values (beyond ±15%) suggest " +
                "a vacuum leak, fuel pressure problem or a biased sensor.",
            Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, PollPriority.MEDIUM, 1000L,
            formula = "(A - 128) * 100 / 128",
            decoder = ::trimB,
        ),
        PidDefinition(
            0x08, "Short Term Fuel Trim Bank 2", "STFT B2",
            "Immediate fuel correction applied to Bank 2. Only present on V-engines with two banks.",
            Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, PollPriority.MEDIUM, 500L,
            formula = "(A - 128) * 100 / 128",
            decoder = ::trimB,
        ),
        PidDefinition(
            0x09, "Long Term Fuel Trim Bank 2", "LTFT B2",
            "Learned fuel correction for Bank 2. Only present on V-engines with two banks.",
            Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, PollPriority.MEDIUM, 1000L,
            formula = "(A - 128) * 100 / 128",
            decoder = ::trimB,
        ),
        PidDefinition(
            0x0A, "Fuel Pressure (gauge)", "Fuel Press",
            "Fuel pressure relative to atmosphere as reported by the fuel pressure sensor. " +
                "Petrol port-injection systems commonly read 250-400 kPa.",
            Units.KPA, 0, 0.0, 765.0, PidCategory.FUEL, PollPriority.LOW, 1000L,
            formula = "A * 3",
            imperialUnit = Units.PSI,
            toImperial = { Units.kpaToPsi(it) },
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0] * 3.0 else null },
        ),
        PidDefinition(
            0x0B, "Intake Manifold Pressure", "MAP",
            "Absolute pressure in the intake manifold. Key-on-engine-off reads near barometric pressure; " +
                "idle vacuum on a petrol engine typically drops it to 25-45 kPa.",
            Units.KPA, 0, 0.0, 255.0, PidCategory.AIR, PollPriority.MEDIUM, 500L,
            formula = "A",
            imperialUnit = Units.PSI,
            toImperial = { Units.kpaToPsi(it) },
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x0C, "Engine RPM", "RPM",
            "Engine speed from the crankshaft position sensor, in revolutions per minute.",
            Units.RPM, 0, 0.0, 16383.75, PidCategory.ENGINE, PollPriority.HIGH, 200L,
            formula = "((A * 256) + B) / 4",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 4.0 else null },
        ),
        PidDefinition(
            0x0D, "Vehicle Speed", "Speed",
            "Road speed reported by the ECU or ABS module. This is not GPS speed and can differ " +
                "slightly after tyre or final-drive changes.",
            Units.KPH, 0, 0.0, 255.0, PidCategory.VEHICLE, PollPriority.HIGH, 250L,
            formula = "A",
            imperialUnit = Units.MPH,
            toImperial = { it * 0.621371 },
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x0E, "Timing Advance", "Timing",
            "Ignition timing advance relative to cylinder 1 top dead centre at idle.",
            Units.DEGREE, 1, -64.0, 63.5, PidCategory.ENGINE, PollPriority.MEDIUM, 1000L,
            formula = "A / 2 - 64",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0] / 2.0 - 64.0 else null },
        ),
        PidDefinition(
            0x0F, "Intake Air Temperature", "IAT",
            "Temperature of the air entering the engine, measured in the intake tract.",
            Units.CELSIUS, 0, -40.0, 215.0, PidCategory.AIR, PollPriority.MEDIUM, 1000L,
            formula = "A - 40",
            imperialUnit = Units.FAHRENHEIT,
            toImperial = { Units.celsiusToFahrenheit(it) },
            decoder = ::tempA,
        ),
        PidDefinition(
            0x10, "Mass Air Flow", "MAF",
            "Air mass entering the engine per second. On a warm idle a 1.6-2.0 L petrol engine " +
                "typically draws 2-5 g/s; a dirty MAF often under-reports.",
            Units.GPS, 2, 0.0, 655.35, PidCategory.AIR, PollPriority.MEDIUM, 500L,
            formula = "((A * 256) + B) / 100",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 100.0 else null },
        ),
        PidDefinition(
            0x11, "Throttle Position", "Throttle",
            "Throttle butterfly angle as a percentage of full travel. Idle is rarely exactly 0%.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.MEDIUM, 250L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
    ) + buildList {
        // 0x14 - 0x1B: eight oxygen sensor positions (2-bank layout: B1S1-B1S4, B2S1-B2S4).
        for (bank in 1..2) for (sensor in 1..4) add(oxygenSensor(bank, sensor))
    } + listOf(
        PidDefinition(
            0x1C, "OBD Standard", "OBD Std",
            "The emissions standard the vehicle was certified to (e.g. Euro 4, OBD-II California).",
            "", 0, 1.0, 12.0, PidCategory.EMISSIONS, PollPriority.LOW, 60_000L,
            formula = "A (enumeration)",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x1D, "Oxygen Sensors Present", "O2 Present",
            "Which oxygen sensors are fitted, on cars that use the 4-bank numbering.",
            "", 0, 0.0, 255.0, PidCategory.EMISSIONS, PollPriority.LOW, 60_000L,
            formula = "A (bitmask)",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x1F, "Engine Run Time", "Run Time",
            "Time since the engine started, as counted by the ECU. Resets when the engine stops.",
            Units.SECOND, 0, 0.0, 65535.0, PidCategory.ENGINE, PollPriority.LOW, 5000L,
            formula = "(A * 256) + B",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0).toDouble() else null },
        ),
        PidDefinition(
            0x21, "Distance With MIL On", "MIL Dist",
            "Distance travelled since the malfunction indicator lamp was illuminated.",
            Units.KILOMETER, 0, 0.0, 65535.0, PidCategory.EMISSIONS, PollPriority.LOW, 5000L,
            formula = "(A * 256) + B",
            imperialUnit = Units.MILE,
            toImperial = { Units.kmToMiles(it) },
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0).toDouble() else null },
        ),
        PidDefinition(
            0x22, "Fuel Rail Pressure (relative)", "Rail Press",
            "Fuel rail pressure relative to intake manifold pressure, used on direct-injection engines.",
            Units.KPA, 2, 0.0, 5177.265, PidCategory.FUEL, PollPriority.LOW, 1000L,
            formula = "((A * 256) + B) * 0.079",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) * 0.079 else null },
        ),
        PidDefinition(
            0x23, "Fuel Rail Gauge Pressure", "Rail Press",
            "Gauge pressure in the high-pressure fuel rail. Diesel common-rail engines commonly " +
                "read 20 000-180 000 kPa; petrol direct injection reads lower.",
            Units.KPA, 0, 0.0, 655350.0, PidCategory.FUEL, PollPriority.LOW, 1000L,
            formula = "((A * 256) + B) * 10",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) * 10.0 else null },
        ),
        PidDefinition(
            0x2C, "Commanded EGR", "EGR Cmd",
            "EGR valve opening commanded by the ECU as a percentage.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.EMISSIONS, PollPriority.LOW, 2000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x2D, "EGR Error", "EGR Err",
            "Difference between commanded and actual EGR flow. Large negative values can indicate " +
                "a clogged EGR passage.",
            Units.PERCENT, 1, -100.0, 99.2, PidCategory.EMISSIONS, PollPriority.LOW, 2000L,
            formula = "(A - 128) * 100 / 128",
            decoder = { bytes -> if (byteCount(bytes, 1)) (bytes[0] - 128) * 100.0 / 128.0 else null },
        ),
        PidDefinition(
            0x2E, "Commanded Evaporative Purge", "EVAP Purge",
            "Canister purge valve duty commanded by the ECU.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.EMISSIONS, PollPriority.LOW, 2000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x2F, "Fuel Level", "Fuel Level",
            "Fuel tank level reported by the fuel sender as a percentage of tank capacity.",
            Units.PERCENT, 0, 0.0, 100.0, PidCategory.FUEL, PollPriority.LOW, 5000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x30, "Warm-ups Since Codes Cleared", "Warm-ups",
            "Number of warm-up cycles completed since diagnostic codes were last cleared. " +
                "Readiness monitors need several of these to complete.",
            "", 0, 0.0, 255.0, PidCategory.EMISSIONS, PollPriority.LOW, 30_000L,
            formula = "A",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x31, "Distance Since Codes Cleared", "Dist Cleared",
            "Distance travelled since the diagnostic codes were last cleared.",
            Units.KILOMETER, 0, 0.0, 65535.0, PidCategory.EMISSIONS, PollPriority.LOW, 30_000L,
            formula = "(A * 256) + B",
            imperialUnit = Units.MILE,
            toImperial = { Units.kmToMiles(it) },
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0).toDouble() else null },
        ),
        PidDefinition(
            0x32, "Evaporative System Vapour Pressure", "EVAP Press",
            "Vapour pressure in the EVAP system. Negative values indicate vacuum (normal after a " +
                "purge cycle).",
            "Pa", 1, -8192.0, 8191.75, PidCategory.EMISSIONS, PollPriority.LOW, 5000L,
            formula = "signed(((A * 256) + B) / 4)",
            decoder = { bytes -> if (byteCount(bytes, 2)) signedWord(bytes, 0) / 4.0 else null },
        ),
        PidDefinition(
            0x33, "Barometric Pressure", "Baro",
            "Absolute ambient pressure used by the ECU for altitude and load calculations.",
            Units.KPA, 0, 0.0, 255.0, PidCategory.AIR, PollPriority.LOW, 10_000L,
            formula = "A",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x3C, "Catalyst Temperature Bank 1 Sensor 1", "Cat Temp",
            "Catalyst bed temperature. Normal operation is 400-900 °C; sustained higher values " +
                "may indicate a misfire or over-fuelling.",
            Units.CELSIUS, 1, -40.0, 6513.5, PidCategory.EMISSIONS, PollPriority.LOW, 5000L,
            formula = "((A * 256) + B) / 10 - 40",
            imperialUnit = Units.FAHRENHEIT,
            toImperial = { Units.celsiusToFahrenheit(it) },
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 10.0 - 40.0 else null },
        ),
        PidDefinition(
            0x3D, "Catalyst Temperature Bank 2 Sensor 1", "Cat B2 Temp",
            "Catalyst bed temperature for bank 2.",
            Units.CELSIUS, 1, -40.0, 6513.5, PidCategory.EMISSIONS, PollPriority.LOW, 5000L,
            formula = "((A * 256) + B) / 10 - 40",
            imperialUnit = Units.FAHRENHEIT,
            toImperial = { Units.celsiusToFahrenheit(it) },
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 10.0 - 40.0 else null },
        ),
        PidDefinition(
            0x42, "Control Module Voltage", "Module V",
            "Supply voltage measured by the engine control module. This is NOT a battery state-of-health " +
                "measurement: a healthy reading only tells you the module is receiving roughly 13-14.8 V " +
                "while the engine runs.",
            Units.VOLT, 2, 0.0, 65.535, PidCategory.ELECTRICAL, PollPriority.HIGH, 1000L,
            formula = "((A * 256) + B) / 1000",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 1000.0 else null },
        ),
        PidDefinition(
            0x43, "Absolute Engine Load", "Abs Load",
            "Engine load scaled against a theoretical maximum that assumes ideal air density.",
            Units.PERCENT, 1, 0.0, 2570.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "((A * 256) + B) * 100 / 255",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) * 100.0 / 255.0 else null },
        ),
        PidDefinition(
            0x44, "Commanded Equivalence Ratio", "Eq Ratio",
            "Air/fuel ratio command relative to stoichiometry. 1.0 is stoichiometric; higher is lean.",
            "", 3, 0.0, 2.0, PidCategory.FUEL, PollPriority.LOW, 1000L,
            formula = "((A * 256) + B) / 32768",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 32768.0 else null },
        ),
        PidDefinition(
            0x45, "Relative Throttle Position", "Rel Throttle",
            "Throttle position relative to the learned closed and wide-open limits.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.MEDIUM, 500L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x46, "Ambient Air Temperature", "Ambient",
            "Outside air temperature reported to the ECU. Often reads higher than the dashboard " +
                "display after heat soak in traffic.",
            Units.CELSIUS, 0, -40.0, 215.0, PidCategory.VEHICLE, PollPriority.LOW, 10_000L,
            formula = "A - 40",
            imperialUnit = Units.FAHRENHEIT,
            toImperial = { Units.celsiusToFahrenheit(it) },
            decoder = ::tempA,
        ),
        PidDefinition(
            0x47, "Absolute Throttle Position B", "Throttle B",
            "Second throttle position sensor reading (redundant track on drive-by-wire vehicles).",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x48, "Absolute Throttle Position C", "Throttle C",
            "Third throttle position sensor reading where fitted.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x49, "Accelerator Pedal Position D", "Pedal D",
            "Driver demand pedal position, primary track.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x4A, "Accelerator Pedal Position E", "Pedal E",
            "Driver demand pedal position, secondary track.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x4B, "Accelerator Pedal Position F", "Pedal F",
            "Driver demand pedal position, third track where fitted.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x4C, "Commanded Throttle Actuator", "Throttle Act",
            "Throttle actuator duty commanded by the ECU, distinct from the measured throttle plate angle.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.MEDIUM, 500L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x4D, "Time Run With MIL On", "MIL Time",
            "Minutes the malfunction indicator lamp has been illuminated since codes were last cleared.",
            Units.MINUTE, 0, 0.0, 65535.0, PidCategory.EMISSIONS, PollPriority.LOW, 30_000L,
            formula = "(A * 256) + B",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0).toDouble() else null },
        ),
        PidDefinition(
            0x4E, "Time Since Codes Cleared", "Since Clear",
            "Minutes since diagnostic codes were cleared. Readiness monitors restart from zero.",
            Units.MINUTE, 0, 0.0, 65535.0, PidCategory.EMISSIONS, PollPriority.LOW, 30_000L,
            formula = "(A * 256) + B",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0).toDouble() else null },
        ),
        PidDefinition(
            0x51, "Fuel Type", "Fuel Type",
            "Fuel type code programmed in the ECU (petrol, diesel, ethanol, CNG, hybrid...).",
            "", 0, 1.0, 23.0, PidCategory.FUEL, PollPriority.LOW, 60_000L,
            formula = "A (enumeration)",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x52, "Ethanol Fuel Percentage", "Ethanol",
            "Ethanol content of the fuel, reported by flex-fuel vehicles.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.FUEL, PollPriority.LOW, 10_000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x59, "Fuel Rail Absolute Pressure", "Rail Abs",
            "Absolute pressure in the fuel rail (diesel common-rail / GDI).",
            Units.KPA, 0, 0.0, 655350.0, PidCategory.FUEL, PollPriority.LOW, 1000L,
            formula = "((A * 256) + B) * 10",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) * 10.0 else null },
        ),
        PidDefinition(
            0x5A, "Relative Accelerator Pedal Position", "Rel Pedal",
            "Pedal position relative to the learned rest and full-travel points.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x5B, "Hybrid Battery Remaining", "Hybrid SoC",
            "Remaining state of charge of the high-voltage hybrid battery as reported by the ECU.",
            Units.PERCENT, 1, 0.0, 100.0, PidCategory.ELECTRICAL, PollPriority.LOW, 10_000L,
            formula = "A * 100 / 255",
            decoder = ::pctA,
        ),
        PidDefinition(
            0x5C, "Engine Oil Temperature", "Oil Temp",
            "Engine oil temperature. On a fully warm engine this typically sits 5-15 °C above coolant.",
            Units.CELSIUS, 0, -40.0, 215.0, PidCategory.ENGINE, PollPriority.MEDIUM, 2000L,
            formula = "A - 40",
            imperialUnit = Units.FAHRENHEIT,
            toImperial = { Units.celsiusToFahrenheit(it) },
            decoder = ::tempA,
        ),
        PidDefinition(
            0x5D, "Fuel Injection Timing", "Injection",
            "Injection timing advance relative to top dead centre.",
            Units.DEGREE, 2, -210.0, 301.992, PidCategory.FUEL, PollPriority.LOW, 2000L,
            formula = "(((A * 256) + B) / 128) - 210",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 128.0 - 210.0 else null },
        ),
        PidDefinition(
            0x5E, "Engine Fuel Rate", "Fuel Rate",
            "Instantaneous fuel consumption calculated by the ECU. Can be used with vehicle speed " +
                "to estimate economy, but the result is an estimate.",
            Units.LPH, 2, 0.0, 3212.75, PidCategory.FUEL, PollPriority.MEDIUM, 1000L,
            formula = "((A * 256) + B) / 20",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0) / 20.0 else null },
        ),
        PidDefinition(
            0x61, "Driver's Demand Engine Torque", "Demand Tq",
            "Torque requested by the driver as a percentage of the engine's reference torque.",
            Units.PERCENT, 0, -125.0, 130.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A - 125",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0] - 125.0 else null },
        ),
        PidDefinition(
            0x62, "Actual Engine Torque", "Actual Tq",
            "Actual torque delivered by the engine as a percentage of reference torque.",
            Units.PERCENT, 0, -125.0, 130.0, PidCategory.ENGINE, PollPriority.LOW, 1000L,
            formula = "A - 125",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0] - 125.0 else null },
        ),
        PidDefinition(
            0x63, "Engine Reference Torque", "Ref Tq",
            "Reference torque used to scale PIDs 61/62, in newton metres.",
            Units.NEWTON_METER, 0, 0.0, 65535.0, PidCategory.ENGINE, PollPriority.LOW, 60_000L,
            formula = "(A * 256) + B",
            decoder = { bytes -> if (byteCount(bytes, 2)) word(bytes, 0).toDouble() else null },
        ),
        PidDefinition(
            0x5F, "Emission Requirements", "Emissions Req",
            "The emissions standard the ECU was programmed to satisfy (enumeration).",
            "", 0, 1.0, 21.0, PidCategory.EMISSIONS, PollPriority.LOW, 60_000L,
            formula = "A (enumeration)",
            note = "Enumeration values follow SAE J1979; region-specific text is listed in the app.",
            decoder = { bytes -> if (byteCount(bytes, 1)) bytes[0].toDouble() else null },
        ),
        PidDefinition(
            0x7C, "Diesel Particulate Filter Temperature", "DPF Temp",
            "Inlet temperature of the diesel particulate filter. Regeneration typically begins above 500 °C.",
            Units.CELSIUS, 1, -40.0, 6513.5, PidCategory.EMISSIONS, PollPriority.LOW, 5000L,
            // Byte A says which of the bank 1/2 inlet and outlet sensors are fitted; values start at B.
            formula = "A0; (256B + C) / 10 - 40",
            imperialUnit = Units.FAHRENHEIT,
            toImperial = { Units.celsiusToFahrenheit(it) },
            decoder = { bytes -> if (byteCount(bytes, 3) && bytes[0] and 1 != 0) word(bytes, 1) / 10.0 - 40.0 else null },
        ),
    ) + ExtendedPids.definitions).sortedBy { it.requestPid * 32 + if (it.sourcePid == null) 0 else (it.pid and 0xF) }

    private val byId: Map<Int, PidDefinition> = definitions.associateBy { it.pid }

    /** The connected car numbers its oxygen sensors as 4 banks × 2 (it supports PID 1D, not 13). Set at connect. */
    @Volatile var fourBankOxygen: Boolean = false

    fun usesFourBanks(supported: Set<Int>): Boolean = 0x1D in supported && 0x13 !in supported

    /** Bank and sensor number of an oxygen sensor PID (14-1B, 24-2B, 34-3B). Sensor 1 sits before the catalyst. */
    fun oxygenPosition(pid: Int, fourBanks: Boolean = fourBankOxygen): Pair<Int, Int> {
        val index = (pid and 0xFF and 0x0F) - 4
        return if (fourBanks) index / 2 + 1 to index % 2 + 1 else index / 4 + 1 to index % 4 + 1
    }

    private val fourBankNames: Map<Int, PidDefinition> = definitions.mapNotNull { d ->
        val source = d.requestPid
        if (source !in 0x14..0x1B && source !in 0x24..0x2B && source !in 0x34..0x3B) return@mapNotNull null
        val (b, s) = oxygenPosition(source, false)
        val (bank, sensor) = oxygenPosition(source, true)
        fun String.rename() = replace("B${b}S$s", "B${bank}S$sensor").replace("Sensor $b/$s", "Sensor $bank/$sensor").replace("bank $b, sensor $s", "bank $bank, sensor $sensor")
        d.pid to d.copy(name = d.name.rename(), shortName = d.shortName.rename(), description = d.description.rename())
    }.toMap()
    private val fourBankDefinitions: List<PidDefinition> = definitions.map { fourBankNames[it.pid] ?: it }
    private val childrenOf: Map<Int, List<PidDefinition>> = definitions.filter { it.sourcePid != null }.groupBy { it.sourcePid!! }

    /** Every value the app knows, including secondary values of multi-value PIDs. */
    fun all(): List<PidDefinition> = if (fourBankOxygen) fourBankDefinitions else definitions

    /** Only the PIDs that are requested from the vehicle. */
    fun requested(): List<PidDefinition> = definitions.filter { it.sourcePid == null }

    /** Secondary values decoded from the same response as [pid]. */
    fun children(pid: Int): List<PidDefinition> = childrenOf[pid].orEmpty()

    /** Synthetic key for value [index] (1..15) of multi-value PID [source]. */
    fun channel(source: Int, index: Int): Int = 0x1000 + source * 16 + index

    fun find(pid: Int): PidDefinition? = (if (fourBankOxygen) fourBankNames[pid] else null) ?: byId[pid]

    /** Range-support query bitmaps start at these PIDs: 00, 20, 40, 60 ... */
    val supportBitmapBasePids: List<Int> = listOf(0x00, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0, 0xE0)

    /** Names used by the live-data explorer when a PID has no built-in definition. */
    fun displayName(pid: Int): String = byId[pid]?.name ?: "PID %02X".format(pid)
}
