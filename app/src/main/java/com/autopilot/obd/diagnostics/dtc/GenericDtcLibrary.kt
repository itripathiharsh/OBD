package com.autopilot.obd.diagnostics.dtc

/** Offline reference entry for a generic (SAE J2012) code. */
data class DtcInfo(
    val code: String,
    val summary: String,
    val category: String,
    val symptoms: List<String>,
    val causes: List<String>,
    val inspection: List<String>,
    val severity: Severity,
    val notes: String? = null,
)

enum class Severity(val label: String, val order: Int) {
    INFO("Information", 0),
    LOW("Low", 1),
    MEDIUM("Medium", 2),
    HIGH("High", 3),
    CRITICAL("Critical", 4),
}

/**
 * Curated offline description database for the most common generic codes.
 *
 * Scope note: these are standard SAE definitions. Manufacturer-specific codes (second digit 1 or
 * higher) are intentionally *not* described here — the app labels them as needing OEM information
 * instead of guessing.
 */
object GenericDtcLibrary {

    private val entries: Map<String, DtcInfo> = buildList {
        add(
            DtcInfo(
                "P0100", "Mass or Volume Air Flow Circuit Malfunction", "Fuel & air metering",
                listOf("Rough idle", "Hesitation on acceleration", "Poor fuel economy"),
                listOf("Contaminated MAF sensor", "Wiring fault to the MAF", "Intake leak after the MAF"),
                listOf("Inspect MAF connector and wiring", "Clean the MAF hot wire with MAF cleaner", "Check for unmetered air leaks"),
                Severity.MEDIUM,
            ),
        )
        add(dtc("P0101", "Mass Air Flow Circuit Range/Performance", "Fuel & air metering", Severity.MEDIUM,
            "MAF reading is outside the range the ECU expects for the measured load.",
            listOf("Dirty MAF element", "Split intake hose", "Clogged air filter"),
            listOf("Compare MAF g/s at idle with specification", "Smoke-test the intake")))
        add(dtc("P0102", "Mass Air Flow Circuit Low Input", "Fuel & air metering", Severity.MEDIUM,
            "MAF signal is below the minimum expected value.",
            listOf("Failed MAF sensor", "Open circuit in the signal wire", "Poor connector contact")))
        add(dtc("P0103", "Mass Air Flow Circuit High Input", "Fuel & air metering", Severity.MEDIUM,
            "MAF signal is above the maximum expected value.",
            listOf("Short to voltage on the signal wire", "Sensor failure")))
        add(dtc("P0106", "Manifold Absolute Pressure Circuit Range/Performance", "Fuel & air metering", Severity.MEDIUM,
            "MAP sensor output does not agree with throttle/load expectations.",
            listOf("Blocked or leaking MAP vacuum hose", "Faulty MAP sensor", "Carbon build-up on the sensor port")))
        add(dtc("P0107", "Manifold Absolute Pressure Circuit Low Input", "Fuel & air metering", Severity.MEDIUM,
            "MAP voltage below the expected minimum.",
            listOf("Open ground circuit", "Failed MAP sensor")))
        add(dtc("P0108", "Manifold Absolute Pressure Circuit High Input", "Fuel & air metering", Severity.MEDIUM,
            "MAP voltage above the expected maximum.",
            listOf("Signal wire shorted to voltage", "Failed MAP sensor")))
        add(dtc("P0112", "Intake Air Temperature Circuit Low Input", "Fuel & air metering", Severity.LOW,
            "IAT sensor reports an implausibly hot intake charge (low resistance).",
            listOf("Signal wire shorted to ground", "Failed IAT sensor")))
        add(dtc("P0113", "Intake Air Temperature Circuit High Input", "Fuel & air metering", Severity.LOW,
            "IAT sensor reports an implausibly cold intake charge (high resistance).",
            listOf("Open IAT circuit", "Failed IAT sensor")))
        add(dtc("P0115", "Engine Coolant Temperature Circuit Malfunction", "Cooling", Severity.MEDIUM,
            "The ECU cannot read the coolant temperature sensor.",
            listOf("Failed ECT sensor", "Open or shorted wiring", "Corroded connector")))
        add(dtc("P0117", "Engine Coolant Temperature Circuit Low Input", "Cooling", Severity.HIGH,
            "Coolant temperature signal is too low (sensor reading hot).",
            listOf("Sensor short to ground", "Failed ECT sensor"),
            notes = "A false cold reading can make the ECU over-fuel and delay closed-loop operation."))
        add(dtc("P0118", "Engine Coolant Temperature Circuit High Input", "Cooling", Severity.HIGH,
            "Coolant temperature signal is too high (sensor reading cold).",
            listOf("Open circuit", "Failed ECT sensor", "Low coolant level affecting sensor exposure")))
        add(dtc("P0120", "Throttle Position Sensor Circuit Malfunction", "Throttle", Severity.MEDIUM,
            "The ECU cannot validate the throttle position signal.",
            listOf("Worn TPS track", "Wiring fault", "Carbon build-up in the throttle body")))
        add(dtc("P0121", "Throttle Position Sensor Range/Performance", "Throttle", Severity.MEDIUM,
            "TPS voltage does not track pedal/throttle demand.",
            listOf("Dirty throttle body", "TPS wear", "Pedal sensor mismatch")))
        add(dtc("P0122", "Throttle Position Sensor Low Input", "Throttle", Severity.MEDIUM,
            "TPS voltage below the minimum.",
            listOf("Open reference voltage", "Failed TPS")))
        add(dtc("P0123", "Throttle Position Sensor High Input", "Throttle", Severity.MEDIUM,
            "TPS voltage above the maximum.",
            listOf("Short to voltage", "Failed TPS")))
        add(dtc("P0125", "Insufficient Coolant Temperature for Closed Loop", "Cooling", Severity.MEDIUM,
            "The engine did not reach operating temperature in the expected time.",
            listOf("Stuck-open thermostat", "Coolant loss", "Failed ECT sensor")))
        add(dtc("P0128", "Coolant Thermostat Below Regulating Temperature", "Cooling", Severity.MEDIUM,
            "Coolant temperature rises too slowly; the thermostat is likely stuck open.",
            listOf("Failed thermostat", "Low coolant", "Temperature sensor bias"),
            notes = "Very common in winter climates. Fuel economy and heater performance suffer."))
        add(dtc("P0130", "O2 Sensor Circuit Malfunction (Bank 1 Sensor 1)", "Emissions", Severity.MEDIUM,
            "Upstream oxygen sensor response is outside the expected range.",
            listOf("Aged O2 sensor", "Exhaust leak before the sensor", "Wiring fault")))
        add(dtc("P0131", "O2 Sensor Circuit Low Voltage (B1S1)", "Emissions", Severity.MEDIUM,
            "Upstream O2 sensor stays lean (low voltage).",
            listOf("Lean mixture from a vacuum leak", "Sensor contamination", "Exhaust leak")))
        add(dtc("P0132", "O2 Sensor Circuit High Voltage (B1S1)", "Emissions", Severity.MEDIUM,
            "Upstream O2 sensor stays rich (high voltage).",
            listOf("Rich mixture", "Leaking injector", "Sensor contamination")))
        add(dtc("P0133", "O2 Sensor Circuit Slow Response (B1S1)", "Emissions", Severity.MEDIUM,
            "The upstream sensor switches too slowly; the ECU cannot trim fuel precisely.",
            listOf("Aged sensor", "Contamination from coolant or oil", "Exhaust leak")))
        add(dtc("P0135", "O2 Sensor Heater Circuit Malfunction (B1S1)", "Emissions", Severity.MEDIUM,
            "The sensor's heater circuit is open or shorted, delaying closed-loop operation.",
            listOf("Failed heater element", "Blown fuse", "Wiring fault")))
        add(dtc("P0137", "O2 Sensor Circuit Low Voltage (B1S2)", "Emissions", Severity.LOW,
            "Downstream sensor voltage is persistently low.",
            listOf("Sensor failure", "Exhaust leak near the sensor")))
        add(dtc("P0141", "O2 Sensor Heater Circuit (B1S2)", "Emissions", Severity.LOW,
            "Downstream sensor heater circuit fault.",
            listOf("Heater failure", "Fuse or wiring fault")))
        add(dtc("P0171", "System Too Lean (Bank 1)", "Fuel trim", Severity.HIGH,
            "The ECU has added more than roughly 20% long-term fuel to keep Bank 1 stoichiometric.",
            listOf("Unmetered air leak after the MAF", "Weak fuel pump or clogged filter", "Dirty MAF", "Leaking intake gasket", "Low fuel pressure"),
            listOf("Smoke-test the intake", "Compare LTFT B1/B2", "Check fuel pressure and MAF g/s"),
            notes = "If both banks are lean, suspect a shared air leak or fuel supply problem."))
        add(dtc("P0172", "System Too Rich (Bank 1)", "Fuel trim", Severity.HIGH,
            "The ECU has removed more than roughly 20% fuel on Bank 1.",
            listOf("Leaking injector", "High fuel pressure", "Restricted air filter", "MAF over-reporting"),
            listOf("Check LTFT B1", "Inspect injector balance", "Verify fuel pressure")))
        add(dtc("P0174", "System Too Lean (Bank 2)", "Fuel trim", Severity.HIGH,
            "Bank 2 is running lean beyond the adaptive limit.",
            listOf("Intake leak on the Bank 2 side", "Fuel supply issue", "Leaking intake manifold gasket")))
        add(dtc("P0175", "System Too Rich (Bank 2)", "Fuel trim", Severity.HIGH,
            "Bank 2 is running rich beyond the adaptive limit.",
            listOf("Leaking Bank 2 injector", "MAF over-reporting", "Fuel pressure too high")))
        add(dtc("P0200", "Injector Circuit Malfunction", "Fuel injection", Severity.HIGH,
            "The ECU detected a fault in an injector circuit.",
            listOf("Open injector coil", "Wiring fault", "ECU driver failure")))
        for ((n, cyl) in listOf(1 to 1, 2 to 2, 3 to 3, 4 to 4, 5 to 5, 6 to 6, 7 to 7, 8 to 8)) {
            add(dtc("P020$n", "Injector Circuit Malfunction - Cylinder $cyl", "Fuel injection", Severity.HIGH,
                "Cylinder $cyl injector circuit is open or shorted.",
                listOf("Failed injector", "Wiring/connector issue", "ECU driver fault")))
        }
        add(dtc("P0300", "Random/Multiple Cylinder Misfire Detected", "Misfire", Severity.HIGH,
            "The crankshaft speed signal shows misfires that are not isolated to one cylinder.",
            listOf("Worn spark plugs", "Vacuum leak", "Low fuel pressure", "Ignition coil failure", "Mechanical fault"),
            listOf("Check misfire counters per cylinder", "Inspect plugs and coils", "Check fuel trims and compression"),
            notes = "Do not clear this code repeatedly; raw fuel in the catalyst can destroy it."))
        for ((n, cyl) in listOf(1 to 1, 2 to 2, 3 to 3, 4 to 4, 5 to 5, 6 to 6, 7 to 7, 8 to 8)) {
            add(dtc("P030$n", "Cylinder $cyl Misfire Detected", "Misfire", Severity.HIGH,
                "Misfires isolated to cylinder $cyl.",
                listOf("Spark plug or coil on cylinder $cyl", "Injector fault", "Valve or compression issue")))
        }
        add(dtc("P0325", "Knock Sensor 1 Circuit Malfunction", "Engine control", Severity.MEDIUM,
            "The knock sensor circuit is open or shorted, so the ECU cannot protect against detonation.",
            listOf("Failed knock sensor", "Shielded wiring damage", "Loose sensor")))
        add(dtc("P0335", "Crankshaft Position Sensor A Circuit Malfunction", "Ignition", Severity.CRITICAL,
            "The ECU is missing the crank position signal. The engine may stall or not start.",
            listOf("Failed crank sensor", "Reluctor ring damage", "Wiring fault", "Connector corrosion"),
            notes = "If the engine stalls and restarts when hot, the crank sensor is a prime suspect."))
        add(dtc("P0340", "Camshaft Position Sensor A Circuit Malfunction", "Ignition", Severity.HIGH,
            "Camshaft position signal missing or invalid; variable valve timing and injection timing are affected.",
            listOf("Failed cam sensor", "Timing chain stretch", "Wiring fault")))
        add(dtc("P0420", "Catalyst System Efficiency Below Threshold (Bank 1)", "Emissions", Severity.MEDIUM,
            "The downstream O2 sensor follows the upstream sensor too closely: catalyst conversion is degraded.",
            listOf("Aged catalyst", "Exhaust leak before the sensor", "Upstream O2 sensor slow", "Misfire or rich running that damaged the catalyst"),
            listOf("Verify no other engine codes exist", "Compare upstream and downstream O2 signals", "Check for exhaust leaks"),
            notes = "A catalyst code with no other faults present usually means the converter itself is aging."))
        add(dtc("P0430", "Catalyst System Efficiency Below Threshold (Bank 2)", "Emissions", Severity.MEDIUM,
            "Bank 2 catalyst efficiency is below the threshold.",
            listOf("Aged Bank 2 catalyst", "Exhaust leak", "Misfire history")))
        add(dtc("P0440", "Evaporative Emission System Malfunction", "EVAP", Severity.MEDIUM,
            "The EVAP self-test failed without isolating a specific component.",
            listOf("Loose or faulty fuel cap", "Leaking EVAP hose", "Vent or purge valve fault")))
        add(dtc("P0442", "Evaporative Emission System Leak Detected (Small Leak)", "EVAP", Severity.LOW,
            "A small vapour leak (roughly 0.5 mm equivalent) was detected in the EVAP system.",
            listOf("Fuel cap seal", "Cracked EVAP line", "Purge valve not sealing")))
        add(dtc("P0455", "Evaporative Emission System Leak Detected (Gross Leak)", "EVAP", Severity.MEDIUM,
            "A large vapour leak was detected.",
            listOf("Missing/faulty fuel cap", "Disconnected EVAP hose", "Charcoal canister damage")))
        add(dtc("P0456", "Evaporative Emission System Leak Detected (Very Small Leak)", "EVAP", Severity.LOW,
            "A very small EVAP leak was detected.",
            listOf("Fuel cap gasket", "Small hose crack", "Canister vent valve seepage")))
        add(dtc("P0451", "Evaporative Emission System Pressure Sensor Range/Performance", "EVAP", Severity.LOW,
            "EVAP pressure sensor output is implausible.",
            listOf("Faulty tank pressure sensor", "Wiring")))
        add(dtc("P0500", "Vehicle Speed Sensor Malfunction", "Vehicle speed", Severity.MEDIUM,
            "The ECU is not receiving a valid vehicle speed signal.",
            listOf("Failed wheel speed or VSS sensor", "Wiring fault", "ABS module fault"),
            notes = "Speedometer may still work if the cluster reads a different sensor."))
        add(dtc("P0505", "Idle Control System Malfunction", "Idle", Severity.MEDIUM,
            "Idle speed cannot be maintained within limits.",
            listOf("Carboned throttle body", "Failed idle air control valve", "Vacuum leak")))
        add(dtc("P0507", "Idle Control System RPM Higher Than Expected", "Idle", Severity.MEDIUM,
            "Idle speed is above the target range.",
            listOf("Vacuum leak", "Throttle body contamination", "IAC valve sticking open")))
        add(dtc("P0562", "System Voltage Low", "Electrical", Severity.HIGH,
            "The ECU recorded supply voltage below its operating limit.",
            listOf("Weak battery", "Failing alternator", "Corroded ground straps", "High load at idle")))
        add(dtc("P0563", "System Voltage High", "Electrical", Severity.HIGH,
            "The ECU recorded supply voltage above its operating limit.",
            listOf("Overcharging alternator", "Voltage regulator fault", "Poor battery connection")))
        add(dtc("P0600", "Serial Communication Link Malfunction", "Network", Severity.MEDIUM,
            "A serial data link used by the ECU failed.",
            listOf("CAN wiring fault", "Module power/ground issue", "Failed module")))
        add(dtc("P0601", "Internal Control Module Memory Check Sum Error", "Internal", Severity.CRITICAL,
            "The ECU's own memory test failed.",
            listOf("ECU internal failure", "Interrupted reprogramming"),
            notes = "This can be a terminal fault for the module. Seek a specialist."))
        add(dtc("P0606", "ECM/PCM Processor Fault", "Internal", Severity.CRITICAL,
            "The engine control module detected an internal processor fault.",
            listOf("ECU internal failure", "Voltage spikes"),
            notes = "Often requires module replacement or reprogramming."))
        add(dtc("P0700", "Transmission Control System Malfunction", "Transmission", Severity.HIGH,
            "The transmission control module has stored its own fault and requested the MIL.",
            listOf("See TCM-specific codes", "Low fluid", "Solenoid fault"),
            notes = "Generic mode does not read TCM codes; a transmission-capable tool is required."))
        add(dtc("P0715", "Input/Turbine Speed Sensor Circuit Malfunction", "Transmission", Severity.HIGH,
            "The transmission input speed signal is missing or erratic.",
            listOf("Failed speed sensor", "Wiring", "Valve body issue")))
        add(dtc("P0740", "Torque Converter Clutch Circuit Malfunction", "Transmission", Severity.HIGH,
            "The torque converter clutch circuit is electrically faulty.",
            listOf("Failed solenoid", "Wiring", "Low fluid")))
        add(dtc("P1000", "OBD Readiness Tests Not Complete", "Ready status", Severity.INFO,
            "Readiness monitors have not finished since the last clear.",
            listOf("Codes were recently cleared", "Battery was disconnected"),
            notes = "Not a fault. Drive cycles are required before an emissions test."))
        add(dtc("P1133", "Heated O2 Sensor Insufficient Switching (B1S1)", "Emissions", Severity.MEDIUM,
            "Upstream sensor switching is not frequent enough for closed-loop control.",
            listOf("Aged O2 sensor", "Exhaust leak", "Mixture issue")))
        add(dtc("P1153", "Heated O2 Sensor Insufficient Switching (B2S1)", "Emissions", Severity.MEDIUM,
            "Bank 2 upstream sensor is switching too slowly.",
            listOf("Aged O2 sensor", "Exhaust leak")))
        add(dtc("P2004", "Intake Manifold Runner Control Stuck Open (Bank 1)", "Air intake", Severity.MEDIUM,
            "The intake runner control flap did not reach the closed position.",
            listOf("Carbon build-up", "Vacuum actuator failure", "Position sensor fault")))
        add(dtc("P2015", "Intake Manifold Runner Position Sensor Range/Performance (Bank 1)", "Air intake", Severity.MEDIUM,
            "Runner position feedback does not match the commanded position.",
            listOf("Sticking flap", "Sensor fault", "Linkage wear")))
        add(dtc("P2187", "System Too Lean at Idle (Bank 1)", "Fuel trim", Severity.HIGH,
            "Bank 1 is lean specifically at idle, which points to a vacuum leak.",
            listOf("Intake gasket leak", "PCV hose", "Brake booster leak")))
        add(dtc("P2188", "System Too Rich at Idle (Bank 1)", "Fuel trim", Severity.HIGH,
            "Bank 1 is rich specifically at idle.",
            listOf("Leaking injector at idle", "EVAP purge stuck open", "High fuel pressure")))
        add(dtc("P2453", "Diesel Particulate Filter Pressure Sensor Range/Performance", "Diesel aftertreatment", Severity.MEDIUM,
            "The DPF differential pressure sensor reading is implausible.",
            listOf("Blocked sensor ports", "Failed sensor", "Wiring")))
        add(dtc("P2463", "Diesel Particulate Filter Restriction - Soot Accumulation", "Diesel aftertreatment", Severity.HIGH,
            "The DPF is loaded with soot beyond the regeneration limit.",
            listOf("Frequent short trips preventing regeneration", "Faulty sensor", "EGR issue"),
            notes = "A forced regeneration may be required by a workshop."))
    }.associateBy { it.code }

    fun lookup(code: String): DtcInfo? = entries[code.uppercase()]

    fun all(): List<DtcInfo> = entries.values.sortedBy { it.code }

    fun hasGenericDefinition(code: String): Boolean = entries.containsKey(code.uppercase())

    private fun dtc(
        code: String,
        summary: String,
        category: String,
        severity: Severity,
        detail: String,
        causes: List<String>,
        inspection: List<String> = emptyList(),
        notes: String? = null,
    ) = DtcInfo(
        code = code,
        summary = summary,
        category = category,
        symptoms = listOf(detail),
        causes = causes,
        inspection = inspection.ifEmpty { listOf("Inspect the wiring and connector for the affected circuit", "Compare live data against expected values") },
        severity = severity,
        notes = notes,
    )
}
