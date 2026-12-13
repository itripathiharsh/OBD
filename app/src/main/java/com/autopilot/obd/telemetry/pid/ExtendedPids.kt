package com.autopilot.obd.telemetry.pid

import com.autopilot.obd.core.common.Units

/**
 * Standard service 01 PIDs beyond the core set: wide-band oxygen sensors, second sensors, turbo,
 * diesel after-treatment, transmission gear, odometer and more (SAE J1979 / ISO 15031-5).
 *
 * Many of these PIDs carry several values in one response and start with a byte A whose bits say
 * which values the vehicle actually fitted. Each value checks its bit and returns null when the
 * vehicle did not fit that sensor, so we never show a number the ECU did not mean.
 *
 * The first value of a PID keeps the PID number as its key. Further values use synthetic keys
 * ([PidRegistry.channel]) and are decoded from the same answer, so no extra requests are made.
 */
internal object ExtendedPids {

    private const val J1979 = "Scaling per SAE J1979 (2017). Most passenger cars report only some of these; values appear only when the ECU lists the PID as supported."

    private fun key(source: Int, index: Int) = 0x1000 + source * 16 + index
    private fun word(b: IntArray, i: Int): Int = (b[i] and 0xFF) shl 8 or (b[i + 1] and 0xFF)
    private fun signed(b: IntArray, i: Int): Int = word(b, i).let { if (it > 0x7FFF) it - 0x10000 else it }
    private fun dword(b: IntArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)
    private fun bit(b: IntArray, n: Int) = b.isNotEmpty() && (b[0] shr n) and 1 == 1
    private fun pct(x: Int) = x * 100.0 / 255.0
    private fun trim(x: Int) = (x - 128) * 100.0 / 128.0

    /** NOx: bits 0-3 say the sensor is fitted, bits 4-7 say its value is not valid yet (then FFFF). */
    private fun nox(b: IntArray, n: Int): Double? =
        if (b.size >= 3 + 2 * n && bit(b, n) && !bit(b, n + 4)) word(b, 1 + 2 * n).takeIf { it != 0xFFFF }?.toDouble() else null

    /** Value guarded by support bit [n] of byte A and by the response being at least [size] bytes. */
    private fun guarded(n: Int, size: Int, f: (IntArray) -> Double): (IntArray) -> Double? = { b -> if (b.size >= size && bit(b, n)) f(b) else null }
    private fun sized(size: Int, f: (IntArray) -> Double): (IntArray) -> Double? = { b -> if (b.size >= size) f(b) else null }

    private fun d(
        pid: Int, name: String, short: String, description: String, unit: String, decimals: Int,
        min: Double?, max: Double?, category: PidCategory, formula: String,
        priority: PollPriority = PollPriority.LOW, intervalMs: Long = 2_000L, note: String? = J1979,
        kind: Kind = Kind.PLAIN, source: Int? = null, decoder: (IntArray) -> Double?,
    ) = PidDefinition(
        pid = pid, name = name, shortName = short, description = description, unit = unit, decimals = decimals,
        min = min, max = max, category = category, priority = priority, intervalMs = intervalMs, formula = formula, note = note,
        imperialUnit = when (kind) { Kind.TEMP -> Units.FAHRENHEIT; Kind.PRESSURE -> Units.PSI; Kind.DISTANCE -> Units.MILE; Kind.PLAIN -> null },
        toImperial = when (kind) {
            Kind.TEMP -> { c -> Units.celsiusToFahrenheit(c) }
            Kind.PRESSURE -> { k -> Units.kpaToPsi(k) }
            Kind.DISTANCE -> { k -> Units.kmToMiles(k) }
            Kind.PLAIN -> null
        },
        decoder = decoder, sourcePid = source,
    )

    enum class Kind { PLAIN, TEMP, PRESSURE, DISTANCE }

    /** Two values of the same kind behind support bits 0 and 1, bytes B and C (one byte each). */
    private fun pairOfBytes(
        pid: Int, names: Pair<String, String>, shorts: Pair<String, String>, description: String, unit: String,
        min: Double, max: Double, category: PidCategory, formula: String, kind: Kind, f: (Int) -> Double, intervalMs: Long = 2_000L,
    ) = listOf(
        d(pid, names.first, shorts.first, description, unit, 0, min, max, category, "A0 = supported; $formula (B)", intervalMs = intervalMs, kind = kind, decoder = guarded(0, 2) { f(it[1]) }),
        d(key(pid, 1), names.second, shorts.second, description, unit, 0, min, max, category, "A1 = supported; $formula (C)", intervalMs = intervalMs, kind = kind, source = pid, decoder = guarded(1, 3) { f(it[2]) }),
    )

    private fun wideBandVoltage(pid: Int, sensor: Int): List<PidDefinition> {
        val label = "B${(sensor - 1) / 4 + 1}S${(sensor - 1) % 4 + 1}"
        return listOf(
            d(pid, "O2 Sensor $sensor Lambda (wide-band, $label)", "λ $label",
                "Air-fuel ratio seen by wide-band oxygen sensor $sensor as lambda: 1.00 is the chemically correct mix, below 1 rich, above 1 lean. Multiply by 14.7 for the petrol air-fuel ratio.",
                Units.RATIO, 3, 0.0, 2.0, PidCategory.EMISSIONS, "(256A + B) × 2 / 65536", PollPriority.MEDIUM, 1_000L,
                decoder = sized(2) { word(it, 0) * 2.0 / 65536.0 }),
            d(key(pid, 1), "O2 Sensor $sensor Voltage (wide-band, $label)", "O2 V $label",
                "Equivalent voltage of wide-band sensor $sensor (0-8 V scale). Useful only for comparing with a scope trace; lambda is the meaningful value.",
                Units.VOLT, 2, 0.0, 8.0, PidCategory.EMISSIONS, "(256C + D) × 8 / 65536", source = pid,
                decoder = sized(4) { word(it, 2) * 8.0 / 65536.0 }),
        )
    }

    private fun wideBandCurrent(pid: Int, sensor: Int): List<PidDefinition> {
        val label = "B${(sensor - 1) / 4 + 1}S${(sensor - 1) % 4 + 1}"
        return listOf(
            d(pid, "O2 Sensor $sensor Lambda (current type, $label)", "λ $label (I)",
                "Lambda from wide-band oxygen sensor $sensor, current-type report. 1.00 is ideal; below 1 rich, above 1 lean.",
                Units.RATIO, 3, 0.0, 2.0, PidCategory.EMISSIONS, "(256A + B) × 2 / 65536", PollPriority.MEDIUM, 1_000L,
                decoder = sized(2) { word(it, 0) * 2.0 / 65536.0 }),
            d(key(pid, 1), "O2 Sensor $sensor Pump Current ($label)", "O2 mA $label",
                "Pump current of wide-band sensor $sensor. About 0 mA at lambda 1; positive when lean, negative when rich.",
                "mA", 2, -128.0, 128.0, PidCategory.EMISSIONS, "(256C + D) / 256 − 128", source = pid,
                decoder = sized(4) { word(it, 2) / 256.0 - 128.0 }),
        )
    }

    private fun turboTemps(pid: Int, turbo: String): List<PidDefinition> = listOf(
        d(pid, "Turbo $turbo Compressor Inlet Temperature", "T$turbo comp in", "Air temperature entering turbo $turbo's compressor.", Units.CELSIUS, 0, -40.0, 215.0, PidCategory.AIR, "A0; B − 40", kind = Kind.TEMP, decoder = guarded(0, 2) { it[1] - 40.0 }),
        d(key(pid, 1), "Turbo $turbo Compressor Outlet Temperature", "T$turbo comp out", "Air temperature leaving turbo $turbo's compressor, before the intercooler. Compression heats air; 80-150 °C under boost is typical.", Units.CELSIUS, 0, -40.0, 215.0, PidCategory.AIR, "A1; C − 40", kind = Kind.TEMP, source = pid, decoder = guarded(1, 3) { it[2] - 40.0 }),
        d(key(pid, 2), "Turbo $turbo Turbine Inlet Temperature", "T$turbo turb in", "Exhaust temperature entering turbo $turbo's turbine.", Units.CELSIUS, 0, -40.0, 6513.5, PidCategory.EMISSIONS, "A2; (256D + E) / 10 − 40", kind = Kind.TEMP, source = pid, decoder = guarded(2, 5) { word(it, 3) / 10.0 - 40.0 }),
        d(key(pid, 3), "Turbo $turbo Turbine Outlet Temperature", "T$turbo turb out", "Exhaust temperature leaving turbo $turbo's turbine.", Units.CELSIUS, 0, -40.0, 6513.5, PidCategory.EMISSIONS, "A3; (256F + G) / 10 − 40", kind = Kind.TEMP, source = pid, decoder = guarded(3, 7) { word(it, 5) / 10.0 - 40.0 }),
    )

    private fun egt(pid: Int, bank: Int): List<PidDefinition> = (0..3).map { i ->
        d(if (i == 0) pid else key(pid, i), "Exhaust Gas Temperature Bank $bank Sensor ${i + 1}", "EGT B${bank}S${i + 1}",
            "Exhaust gas temperature at sensor ${i + 1} of bank $bank. Diesels run 200-500 °C cruising and over 600 °C during particulate-filter regeneration.",
            Units.CELSIUS, 0, -40.0, 6513.5, PidCategory.EMISSIONS, "A$i = supported; (256·byte + next) / 10 − 40",
            kind = Kind.TEMP, source = if (i == 0) null else pid, decoder = guarded(i, 3 + 2 * i) { word(it, 1 + 2 * i) / 10.0 - 40.0 })
    }

    private fun dpf(pid: Int, bank: Int): List<PidDefinition> = listOf(
        d(pid, "DPF Differential Pressure Bank $bank", "DPF ΔP B$bank",
            "Pressure drop across the diesel particulate filter. It rises as soot builds up: a few kPa at idle on a clean filter, much higher when it is loaded or blocked.",
            Units.KPA, 2, -327.68, 327.67, PidCategory.EMISSIONS, "A0; signed(256B + C) × 0.01", kind = Kind.PRESSURE, decoder = guarded(0, 3) { signed(it, 1) * 0.01 }),
        d(key(pid, 1), "DPF Inlet Pressure Bank $bank", "DPF in B$bank", "Exhaust pressure before the particulate filter.", Units.KPA, 2, 0.0, 655.35, PidCategory.EMISSIONS, "A1; (256D + E) × 0.01", kind = Kind.PRESSURE, source = pid, decoder = guarded(1, 5) { word(it, 3) * 0.01 }),
        d(key(pid, 2), "DPF Outlet Pressure Bank $bank", "DPF out B$bank", "Exhaust pressure after the particulate filter.", Units.KPA, 2, 0.0, 655.35, PidCategory.EMISSIONS, "A2; (256F + G) × 0.01", kind = Kind.PRESSURE, source = pid, decoder = guarded(2, 7) { word(it, 5) * 0.01 }),
    )

    val definitions: List<PidDefinition> = buildList {
        add(d(key(0x7C, 1), "DPF Outlet Temperature Bank 1", "DPF out T", "Exhaust temperature after the particulate filter.", Units.CELSIUS, 1, -40.0, 6513.5, PidCategory.EMISSIONS, "A1; (256D + E) / 10 − 40", intervalMs = 5_000L, kind = Kind.TEMP, source = 0x7C, decoder = guarded(1, 5) { word(it, 3) / 10.0 - 40.0 }))
        add(d(0x03, "Fuel System Status", "Fuel Sys",
            "Whether the engine computer is using the oxygen sensor to correct the mixture. 2 = closed loop (normal when warm), 1 = open loop because cold, 4 = open loop under load or fuel cut, 8 = open loop due to a fault, 16 = closed loop with a feedback fault.",
            "", 0, 0.0, 16.0, PidCategory.FUEL, "A (fuel system 1 status code)", PollPriority.MEDIUM, 2_000L, note = null,
            decoder = sized(1) { it[0].toDouble() }))
        add(d(0x12, "Commanded Secondary Air Status", "Sec Air",
            "Where the secondary air pump sends air: 1 upstream of the catalyst (cold start), 2 downstream, 4 off / outside, 8 on for a diagnostic test.",
            "", 0, 0.0, 8.0, PidCategory.EMISSIONS, "A (bit code)", intervalMs = 5_000L, note = null, decoder = sized(1) { it[0].toDouble() }))
        add(d(0x13, "Oxygen Sensors Present (2 banks)", "O2 Fitted",
            "Bitmask of fitted oxygen sensors: bits 0-3 bank 1 sensors 1-4, bits 4-7 bank 2.", "", 0, 0.0, 255.0, PidCategory.EMISSIONS,
            "A (bitmask)", intervalMs = 60_000L, note = null, decoder = sized(1) { it[0].toDouble() }))
        add(d(0x1E, "Auxiliary Input Status (PTO)", "PTO",
            "1 when power take-off is active (e.g. a pump driven by the engine); 0 otherwise.", "", 0, 0.0, 1.0, PidCategory.VEHICLE,
            "A0", intervalMs = 10_000L, note = null, decoder = sized(1) { (it[0] and 1).toDouble() }))
        for (i in 0 until 8) addAll(wideBandVoltage(0x24 + i, i + 1))
        for (i in 0 until 8) addAll(wideBandCurrent(0x34 + i, i + 1))
        add(d(0x3E, "Catalyst Temperature Bank 1 Sensor 2", "Cat B1S2", "Catalyst temperature after (or deep inside) the bank 1 catalyst.", Units.CELSIUS, 0, -40.0, 6513.5, PidCategory.EMISSIONS, "(256A + B) / 10 − 40", intervalMs = 5_000L, kind = Kind.TEMP, note = null, decoder = sized(2) { word(it, 0) / 10.0 - 40.0 }))
        add(d(0x3F, "Catalyst Temperature Bank 2 Sensor 2", "Cat B2S2", "Catalyst temperature after the bank 2 catalyst.", Units.CELSIUS, 0, -40.0, 6513.5, PidCategory.EMISSIONS, "(256A + B) / 10 − 40", intervalMs = 5_000L, kind = Kind.TEMP, note = null, decoder = sized(2) { word(it, 0) / 10.0 - 40.0 }))
        add(d(0x4F, "Maximum Equivalence Ratio", "Max λ", "Upper end of the equivalence-ratio scale this ECU uses (scaling information).", "", 0, 0.0, 255.0, PidCategory.OTHER, "A", intervalMs = 60_000L, decoder = sized(1) { it[0].toDouble() }))
        add(d(key(0x4F, 1), "Maximum O2 Sensor Voltage", "Max O2 V", "Upper end of the oxygen-sensor voltage scale (scaling information).", Units.VOLT, 0, 0.0, 255.0, PidCategory.OTHER, "B", intervalMs = 60_000L, source = 0x4F, decoder = sized(2) { it[1].toDouble() }))
        add(d(key(0x4F, 2), "Maximum O2 Sensor Current", "Max O2 mA", "Upper end of the oxygen-sensor current scale (scaling information).", "mA", 0, 0.0, 255.0, PidCategory.OTHER, "C", intervalMs = 60_000L, source = 0x4F, decoder = sized(3) { it[2].toDouble() }))
        add(d(key(0x4F, 3), "Maximum Intake Manifold Pressure", "Max MAP", "Upper end of the manifold-pressure scale (scaling information).", Units.KPA, 0, 0.0, 2550.0, PidCategory.OTHER, "D × 10", intervalMs = 60_000L, kind = Kind.PRESSURE, source = 0x4F, decoder = sized(4) { it[3] * 10.0 }))
        add(d(0x50, "Maximum Air Flow Rate", "Max MAF", "Upper end of the mass-airflow scale (scaling information).", Units.GPS, 0, 0.0, 2550.0, PidCategory.OTHER, "A × 10", intervalMs = 60_000L, decoder = sized(1) { it[0] * 10.0 }))
        add(d(0x53, "Absolute EVAP Vapour Pressure", "EVAP Abs", "Absolute pressure in the fuel-vapour (EVAP) system.", Units.KPA, 2, 0.0, 327.675, PidCategory.EMISSIONS, "(256A + B) / 200", intervalMs = 5_000L, kind = Kind.PRESSURE, note = null, decoder = sized(2) { word(it, 0) / 200.0 }))
        add(d(0x54, "EVAP Vapour Pressure (wide range)", "EVAP Pa", "Fuel-vapour system pressure relative to atmosphere; negative during a purge or leak test.", "Pa", 0, -32768.0, 32767.0, PidCategory.EMISSIONS, "signed(256A + B)", intervalMs = 5_000L, note = null, decoder = sized(2) { signed(it, 0).toDouble() }))
        add(d(0x55, "Short Term Secondary O2 Trim Bank 1", "ST O2 Trim B1", "Fast correction from the downstream (rear) oxygen sensor loop, bank 1. Near 0% is normal.", Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, "(A − 128) × 100 / 128", note = null, decoder = sized(1) { trim(it[0]) }))
        add(d(0x56, "Long Term Secondary O2 Trim Bank 1", "LT O2 Trim B1", "Learned correction from the rear oxygen sensor, bank 1. Large values suggest an ageing front sensor or catalyst.", Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, "(A − 128) × 100 / 128", intervalMs = 5_000L, note = null, decoder = sized(1) { trim(it[0]) }))
        add(d(0x57, "Short Term Secondary O2 Trim Bank 2", "ST O2 Trim B2", "Fast rear-sensor correction, bank 2.", Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, "(A − 128) × 100 / 128", note = null, decoder = sized(1) { trim(it[0]) }))
        add(d(0x58, "Long Term Secondary O2 Trim Bank 2", "LT O2 Trim B2", "Learned rear-sensor correction, bank 2.", Units.PERCENT, 1, -100.0, 99.2, PidCategory.FUEL, "(A − 128) × 100 / 128", intervalMs = 5_000L, note = null, decoder = sized(1) { trim(it[0]) }))
        // 64: engine torque map points (percent of reference torque, PID 63).
        val torqueNames = listOf("Idle", "Point 1", "Point 2", "Point 3", "Point 4")
        torqueNames.forEachIndexed { i, n ->
            add(d(if (i == 0) 0x64 else key(0x64, i), "Engine Percent Torque $n", "Tq $n", "Engine torque at map point '$n' as a percentage of the reference torque (PID 63).", Units.PERCENT, 0, -125.0, 130.0, PidCategory.ENGINE, "${'A' + i} − 125", intervalMs = 60_000L, source = if (i == 0) null else 0x64, decoder = sized(i + 1) { it[i] - 125.0 }))
        }
        add(d(0x66, "Mass Air Flow Sensor A", "MAF A", "Airflow from MAF sensor A, at finer resolution than PID 10.", Units.GPS, 2, 0.0, 2047.97, PidCategory.AIR, "A0; (256B + C) / 32", PollPriority.MEDIUM, 1_000L, decoder = guarded(0, 3) { word(it, 1) / 32.0 }))
        add(d(key(0x66, 1), "Mass Air Flow Sensor B", "MAF B", "Airflow from the second MAF sensor (twin-intake engines).", Units.GPS, 2, 0.0, 2047.97, PidCategory.AIR, "A1; (256D + E) / 32", source = 0x66, decoder = guarded(1, 5) { word(it, 3) / 32.0 }))
        addAll(pairOfBytes(0x67, "Engine Coolant Temperature Sensor 1" to "Engine Coolant Temperature Sensor 2", "Coolant 1" to "Coolant 2",
            "Coolant temperature from each coolant sensor. Engines with two sensors (head and radiator outlet) show the thermostat working: the radiator side stays cooler until it opens.",
            Units.CELSIUS, -40.0, 215.0, PidCategory.ENGINE, "byte − 40", Kind.TEMP, { it - 40.0 }))
        addAll(pairOfBytes(0x68, "Intake Air Temperature Sensor 1" to "Intake Air Temperature Sensor 2", "IAT 1" to "IAT 2",
            "Intake air temperature from each sensor. On turbo engines sensor 2 is often after the intercooler.",
            Units.CELSIUS, -40.0, 215.0, PidCategory.AIR, "byte − 40", Kind.TEMP, { it - 40.0 }))
        add(d(0x69, "Commanded EGR A", "EGR A Cmd", "Exhaust gas recirculation valve A position the ECU asks for.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.EMISSIONS, "A0; B × 100 / 255", decoder = guarded(0, 2) { pct(it[1]) }))
        add(d(key(0x69, 1), "Actual EGR A", "EGR A Act", "Measured EGR valve A position. Should track the commanded value within a few percent.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.EMISSIONS, "A1; C × 100 / 255", source = 0x69, decoder = guarded(1, 3) { pct(it[2]) }))
        add(d(key(0x69, 2), "EGR A Error", "EGR A Err", "Difference between actual and commanded EGR A. Persistently large values mean a sticking or clogged EGR valve.", Units.PERCENT, 1, -100.0, 99.2, PidCategory.EMISSIONS, "A2; (D − 128) × 100 / 128", source = 0x69, decoder = guarded(2, 4) { trim(it[3]) }))
        add(d(0x6A, "Commanded Intake Air Flow Control A", "Air Flap Cmd", "Diesel intake throttle / air-flow flap position requested by the ECU.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.AIR, "A0; B × 100 / 255", decoder = guarded(0, 2) { pct(it[1]) }))
        add(d(key(0x6A, 1), "Relative Intake Air Flow Position A", "Air Flap Act", "Measured diesel intake flap position.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.AIR, "A1; C × 100 / 255", source = 0x6A, decoder = guarded(1, 3) { pct(it[2]) }))
        addAll(pairOfBytes(0x6B, "EGR Temperature Bank 1 Sensor 1" to "EGR Temperature Bank 1 Sensor 2", "EGR Temp 1" to "EGR Temp 2",
            "Temperature of recirculated exhaust gas (before and after the EGR cooler). A small drop across the cooler can mean it is clogged.",
            Units.CELSIUS, -40.0, 215.0, PidCategory.EMISSIONS, "byte − 40", Kind.TEMP, { it - 40.0 }))
        add(d(0x6C, "Commanded Throttle Actuator A", "Thr Act A", "Electronic throttle position the ECU commands.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.ENGINE, "A0; B × 100 / 255", PollPriority.MEDIUM, 1_000L, decoder = guarded(0, 2) { pct(it[1]) }))
        add(d(key(0x6C, 1), "Relative Throttle Position A", "Thr Rel A", "Measured throttle position relative to its learned closed position.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.ENGINE, "A1; C × 100 / 255", source = 0x6C, decoder = guarded(1, 3) { pct(it[2]) }))
        add(d(0x6D, "Commanded Fuel Rail Pressure", "Rail Cmd", "Fuel rail pressure the ECU asks the high-pressure pump for.", Units.KPA, 0, 0.0, 655350.0, PidCategory.FUEL, "A0; (256B + C) × 10", kind = Kind.PRESSURE, decoder = guarded(0, 3) { word(it, 1) * 10.0 }))
        add(d(key(0x6D, 1), "Actual Fuel Rail Pressure", "Rail Act", "Measured fuel rail pressure. It should follow the command closely; a gap under load means a weak pump or leaking injectors.", Units.KPA, 0, 0.0, 655350.0, PidCategory.FUEL, "A1; (256D + E) × 10", kind = Kind.PRESSURE, source = 0x6D, decoder = guarded(1, 5) { word(it, 3) * 10.0 }))
        add(d(key(0x6D, 2), "Fuel Temperature", "Fuel Temp", "Temperature of the fuel in the rail.", Units.CELSIUS, 0, -40.0, 215.0, PidCategory.FUEL, "A2; F − 40", kind = Kind.TEMP, source = 0x6D, decoder = guarded(2, 6) { it[5] - 40.0 }))
        add(d(0x6E, "Commanded Injection Control Pressure", "Inj P Cmd", "Injection control pressure requested (diesel HEUI systems).", Units.KPA, 0, 0.0, 655350.0, PidCategory.FUEL, "A0; (256B + C) × 10", kind = Kind.PRESSURE, decoder = guarded(0, 3) { word(it, 1) * 10.0 }))
        add(d(key(0x6E, 1), "Actual Injection Control Pressure", "Inj P Act", "Measured injection control pressure.", Units.KPA, 0, 0.0, 655350.0, PidCategory.FUEL, "A1; (256D + E) × 10", kind = Kind.PRESSURE, source = 0x6E, decoder = guarded(1, 5) { word(it, 3) * 10.0 }))
        addAll(pairOfBytes(0x6F, "Turbo Compressor Inlet Pressure A" to "Turbo Compressor Inlet Pressure B", "Turbo In A" to "Turbo In B",
            "Absolute pressure before the turbo compressor. Slightly below outside air pressure under boost; a large drop means a clogged air filter.",
            Units.KPA, 0.0, 255.0, PidCategory.AIR, "byte (kPa)", Kind.PRESSURE, { it.toDouble() }))
        add(d(0x70, "Commanded Boost Pressure A", "Boost Cmd", "Absolute boost pressure the ECU asks the turbo for.", Units.KPA, 0, 0.0, 2048.0, PidCategory.AIR, "A0; (256B + C) × 0.03125", PollPriority.MEDIUM, 1_000L, kind = Kind.PRESSURE, decoder = guarded(0, 3) { word(it, 1) * 0.03125 }))
        add(d(key(0x70, 1), "Actual Boost Pressure A", "Boost Act", "Measured absolute boost pressure. If it stays well below the command under full load, look for a boost leak or a sticking wastegate/VGT.", Units.KPA, 0, 0.0, 2048.0, PidCategory.AIR, "A1; (256D + E) × 0.03125", kind = Kind.PRESSURE, source = 0x70, decoder = guarded(1, 5) { word(it, 3) * 0.03125 }))
        add(d(0x71, "Commanded VGT A Position", "VGT Cmd", "Variable-geometry turbo vane position requested.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.AIR, "A0; B × 100 / 255", decoder = guarded(0, 2) { pct(it[1]) }))
        add(d(key(0x71, 1), "Actual VGT A Position", "VGT Act", "Measured variable-geometry vane position. A gap from the command points to sticky vanes (common with soot).", Units.PERCENT, 0, 0.0, 100.0, PidCategory.AIR, "A1; C × 100 / 255", source = 0x71, decoder = guarded(1, 3) { pct(it[2]) }))
        add(d(0x72, "Commanded Wastegate A Position", "WG Cmd", "Wastegate position requested.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.AIR, "A0; B × 100 / 255", decoder = guarded(0, 2) { pct(it[1]) }))
        add(d(key(0x72, 1), "Actual Wastegate A Position", "WG Act", "Measured wastegate position.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.AIR, "A1; C × 100 / 255", source = 0x72, decoder = guarded(1, 3) { pct(it[2]) }))
        add(d(0x73, "Exhaust Pressure Bank 1", "Exh P B1", "Exhaust back-pressure, bank 1.", Units.KPA, 2, 0.0, 655.35, PidCategory.EMISSIONS, "A0; (256B + C) × 0.01", kind = Kind.PRESSURE, decoder = guarded(0, 3) { word(it, 1) * 0.01 }))
        add(d(key(0x73, 1), "Exhaust Pressure Bank 2", "Exh P B2", "Exhaust back-pressure, bank 2.", Units.KPA, 2, 0.0, 655.35, PidCategory.EMISSIONS, "A1; (256D + E) × 0.01", kind = Kind.PRESSURE, source = 0x73, decoder = guarded(1, 5) { word(it, 3) * 0.01 }))
        add(d(0x74, "Turbocharger A Speed", "Turbo RPM", "Turbo shaft speed. Turbos idle around 10 000-30 000 rpm and can exceed 150 000 rpm under full boost.", Units.RPM, 0, 0.0, 655350.0, PidCategory.AIR, "A0; (256B + C) × 10", decoder = guarded(0, 3) { word(it, 1) * 10.0 }))
        add(d(key(0x74, 1), "Turbocharger B Speed", "Turbo B RPM", "Second turbo shaft speed.", Units.RPM, 0, 0.0, 655350.0, PidCategory.AIR, "A1; (256D + E) × 10", source = 0x74, decoder = guarded(1, 5) { word(it, 3) * 10.0 }))
        addAll(turboTemps(0x75, "A"))
        addAll(turboTemps(0x76, "B"))
        addAll(pairOfBytes(0x77, "Charge Air Cooler Temperature Bank 1 Sensor 1" to "Charge Air Cooler Temperature Bank 1 Sensor 2", "CAC Temp 1" to "CAC Temp 2",
            "Air temperature at the intercooler. After the cooler it should be close to outside air; a hot value under boost means the intercooler is not shedding heat.",
            Units.CELSIUS, -40.0, 215.0, PidCategory.AIR, "byte − 40", Kind.TEMP, { it - 40.0 }))
        addAll(egt(0x78, 1))
        addAll(egt(0x79, 2))
        addAll(dpf(0x7A, 1))
        addAll(dpf(0x7B, 2))
        add(d(0x7F, "Total Engine Run Time", "Total Run", "Engine running hours over its life, as counted by the ECU.", "h", 1, 0.0, 1_193_046.0, PidCategory.ENGINE, "A0; (B..E) seconds / 3600", intervalMs = 60_000L, decoder = guarded(0, 5) { dword(it, 1) / 3600.0 }))
        add(d(key(0x7F, 1), "Total Idle Run Time", "Total Idle", "Lifetime hours the engine spent idling.", "h", 1, 0.0, 1_193_046.0, PidCategory.ENGINE, "A1; (F..I) seconds / 3600", intervalMs = 60_000L, source = 0x7F, decoder = guarded(1, 9) { dword(it, 5) / 3600.0 }))
        add(d(key(0x7F, 2), "Total PTO Run Time", "Total PTO", "Lifetime hours with power take-off active.", "h", 1, 0.0, 1_193_046.0, PidCategory.ENGINE, "A2; (J..M) seconds / 3600", intervalMs = 60_000L, source = 0x7F, decoder = guarded(2, 13) { dword(it, 9) / 3600.0 }))
        add(d(0x83, "NOx Sensor Bank 1 Sensor 1", "NOx B1S1", "Nitrogen-oxide concentration in the exhaust, before the SCR catalyst on diesels.", "ppm", 0, 0.0, 65535.0, PidCategory.EMISSIONS, "A0; 256B + C (A4 = no result yet)", decoder = { b -> nox(b, 0) }))
        add(d(key(0x83, 1), "NOx Sensor Bank 1 Sensor 2", "NOx B1S2", "NOx concentration after the SCR catalyst. Should be far lower than sensor 1 once the system is warm.", "ppm", 0, 0.0, 65535.0, PidCategory.EMISSIONS, "A1; 256D + E", source = 0x83, decoder = { b -> nox(b, 1) }))
        add(d(0x84, "Manifold Surface Temperature", "Manifold T", "Exhaust manifold surface temperature.", Units.CELSIUS, 0, -40.0, 215.0, PidCategory.EMISSIONS, "A − 40", intervalMs = 5_000L, kind = Kind.TEMP, decoder = sized(1) { it[0] - 40.0 }))
        add(d(0x85, "NOx Reagent (AdBlue) Tank Level", "AdBlue", "Diesel exhaust fluid (AdBlue / DEF) remaining. Most diesels limit power or refuse to restart when it runs empty.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.EMISSIONS, "A2; F × 100 / 255", intervalMs = 30_000L, decoder = guarded(2, 6) { pct(it[5]) }))
        add(d(0x8D, "Throttle Position G", "Throttle G", "Additional throttle position sensor where fitted.", Units.PERCENT, 1, 0.0, 100.0, PidCategory.ENGINE, "A × 100 / 255", decoder = sized(1) { pct(it[0]) }))
        add(d(0x8E, "Engine Friction Percent Torque", "Friction Tq", "Torque the engine loses to its own friction, as a percentage of reference torque.", Units.PERCENT, 0, -125.0, 130.0, PidCategory.ENGINE, "A − 125", intervalMs = 5_000L, decoder = sized(1) { it[0] - 125.0 }))
        add(d(0x9B, "DEF (AdBlue) Tank Level", "DEF Level", "Diesel exhaust fluid tank level from the DEF sensor.", Units.PERCENT, 0, 0.0, 100.0, PidCategory.EMISSIONS, "A3; D × 100 / 255", intervalMs = 30_000L, decoder = guarded(3, 4) { pct(it[3]) }))
        add(d(key(0x9B, 1), "DEF Concentration", "DEF Conc", "Urea concentration of the AdBlue. Correct fluid is 31.8-33.2%; watered-down fluid triggers a fault.", Units.PERCENT, 1, 0.0, 63.75, PidCategory.EMISSIONS, "A1; B × 0.25", intervalMs = 30_000L, source = 0x9B, decoder = guarded(1, 2) { it[1] * 0.25 }))
        add(d(key(0x9B, 2), "DEF Tank Temperature", "DEF Temp", "AdBlue tank temperature. It freezes at −11 °C; heaters thaw it.", Units.CELSIUS, 0, -40.0, 215.0, PidCategory.EMISSIONS, "A2; C − 40", intervalMs = 30_000L, kind = Kind.TEMP, source = 0x9B, decoder = guarded(2, 3) { it[2] - 40.0 }))
        add(d(0x9D, "Engine Fuel Rate (mass)", "Fuel g/s", "Fuel mass the engine burns per second.", Units.GPS, 2, 0.0, 1310.7, PidCategory.FUEL, "(256A + B) × 0.02", PollPriority.MEDIUM, 1_000L, decoder = sized(2) { word(it, 0) * 0.02 }))
        add(d(key(0x9D, 1), "Vehicle Fuel Rate (mass)", "Veh Fuel g/s", "Fuel mass the whole vehicle burns per second (includes fuel used by the after-treatment).", Units.GPS, 2, 0.0, 1310.7, PidCategory.FUEL, "(256C + D) × 0.02", source = 0x9D, decoder = sized(4) { word(it, 2) * 0.02 }))
        add(d(0x9E, "Engine Exhaust Flow Rate", "Exh Flow", "Mass of exhaust gas leaving the engine.", "kg/h", 1, 0.0, 13107.0, PidCategory.EMISSIONS, "(256A + B) × 0.2", decoder = sized(2) { word(it, 0) * 0.2 }))
        add(d(0xA2, "Cylinder Fuel Rate", "Cyl Fuel", "Fuel injected per cylinder per stroke.", "mg/st", 2, 0.0, 2047.97, PidCategory.FUEL, "(256A + B) / 32", PollPriority.MEDIUM, 1_000L, decoder = sized(2) { word(it, 0) / 32.0 }))
        add(d(0xA4, "Transmission Gear Ratio", "Gear Ratio", "Ratio of the gear currently engaged, reported by the gearbox (e.g. 3.5 in 1st, 0.8 in top).", "", 3, 0.0, 65.535, PidCategory.TRANSMISSION, "A1 = supported; (256C + D) / 1000", PollPriority.MEDIUM, 1_000L, decoder = guarded(1, 4) { word(it, 2) / 1000.0 }))
        add(d(key(0xA4, 1), "Transmission Actual Gear", "Gear", "Gear currently engaged, reported by the gearbox (0 = neutral).", "", 0, 0.0, 15.0, PidCategory.TRANSMISSION, "A0 = supported; B bits 7-4", PollPriority.MEDIUM, 1_000L, source = 0xA4, decoder = guarded(0, 2) { (it[1] shr 4).toDouble() }))
        add(d(0xA6, "Odometer", "Odometer", "Total distance on the odometer as stored by the ECU. Only newer cars (about 2019+) report it.", Units.KILOMETER, 1, 0.0, 429_496_729.5, PidCategory.VEHICLE, "(A·2²⁴ + B·2¹⁶ + C·2⁸ + D) / 10", intervalMs = 60_000L, kind = Kind.DISTANCE, note = null, decoder = sized(4) { dword(it, 0) / 10.0 }))
    }
}
