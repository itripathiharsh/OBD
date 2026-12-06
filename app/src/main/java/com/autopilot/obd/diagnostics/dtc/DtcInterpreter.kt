package com.autopilot.obd.diagnostics.dtc

import com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService
import kotlin.math.roundToInt

enum class Urgency(val label: String, val advice: String) {
    SAFE("Safe to drive", "No immediate risk. Get it checked at your next service."),
    SERVICE_SOON("Service soon", "Drive gently and get it looked at within the next few days."),
    STOP("Stop immediately", "Pull over safely and switch off. Driving on can cause serious engine damage."),
}

/** Plain-English reading of one trouble code. */
data class DtcExplanation(
    val code: String,
    val title: String,
    val meaning: String,
    val urgency: Urgency,
    val urgencyReason: String,
    val likelyParts: List<String>,
    /** What the freeze frame says about when the code was set, or null without one. */
    val context: String?,
    /** A diagnostic hint derived from the freeze frame (e.g. lean at idle → vacuum leak). */
    val hint: String?,
    val manufacturerSpecific: Boolean,
)

/**
 * Turns raw codes plus the freeze frame into a driver-facing verdict. Urgency is decided by what
 * the fault can physically damage: overheating, oil pressure and fuel-rail faults risk the engine
 * within minutes (stop); misfires, mixture and limp-mode faults can escalate (service soon);
 * emissions monitors and sensor heaters do not affect drivability (safe).
 */
object DtcInterpreter {

    private data class Family(
        val match: (String) -> Boolean,
        val urgency: Urgency,
        val reason: String,
        val parts: List<String>,
        val meaning: String? = null,
    )

    private fun range(prefix: Char, from: Int, to: Int): (String) -> Boolean = { c ->
        c.length == 5 && c[0] == prefix && c.substring(1).toIntOrNull(16)?.let { it in from..to } == true
    }
    private fun codes(vararg list: String): (String) -> Boolean = { it in list }

    // Ranges below use the hex value of the 4 digits after the letter (P0300 = 0x0300).
    private val families = listOf(
        Family(codes("P0217", "P1299"), Urgency.STOP, "The engine is overheating.",
            listOf("Coolant level / leak", "Radiator fan or fan relay", "Thermostat or water pump"),
            "The engine control unit saw a dangerously high coolant temperature."),
        Family(codes("P0218"), Urgency.STOP, "The gearbox is overheating.",
            listOf("Transmission fluid level", "Transmission cooler", "Torque converter")),
        Family(codes("P0524", "P0521", "P0522", "P0523", "P0520"), Urgency.STOP, "Low or unreliable oil pressure can destroy the engine in minutes.",
            listOf("Engine oil level", "Oil pressure sensor or switch", "Oil pump"),
            "The oil pressure reading is low or implausible."),
        Family(codes("P0087", "P0088", "P0093"), Urgency.STOP, "Fuel rail pressure is out of range; the engine may cut out or a leak may be present.",
            listOf("Fuel filter", "High-pressure fuel pump", "Rail pressure sensor / regulator")),
        Family(range('P', 0x0300, 0x0312), Urgency.SERVICE_SOON, "Misfires send unburnt fuel into the catalytic converter. If the check-engine light is flashing, stop.",
            listOf("Spark plug", "Ignition coil", "Fuel injector"),
            "One or more cylinders are not firing properly."),
        Family(codes("P0171", "P0174", "P2187", "P2189"), Urgency.SERVICE_SOON, "A lean mixture runs hot and can damage valves and the catalyst over time.",
            listOf("Vacuum / intake leak", "Dirty MAF sensor", "Weak fuel pump or clogged injectors"),
            "The engine is getting too much air or too little fuel; the ECU is adding fuel to compensate."),
        Family(codes("P0172", "P0175", "P2188", "P2190"), Urgency.SERVICE_SOON, "A rich mixture wastes fuel and can clog the catalyst.",
            listOf("Leaking injector", "Faulty MAF or O2 sensor", "Fuel pressure regulator"),
            "The engine is getting too much fuel; the ECU is removing fuel to compensate."),
        Family(codes("P0335", "P0336", "P0340", "P0341", "P0016", "P0017"), Urgency.SERVICE_SOON, "Crank/cam signal faults can make the engine stall or not restart.",
            listOf("Crankshaft position sensor", "Camshaft position sensor", "Timing belt/chain stretch")),
        Family({ c -> c in setOf("P2101", "P2111", "P2112", "P2135", "P2138", "P0638") || range('P', 0x0120, 0x0123)(c) || range('P', 0x0220, 0x0229)(c) },
            Urgency.SERVICE_SOON, "Throttle faults usually put the car in limp mode with reduced power.",
            listOf("Throttle body (clean or replace)", "Accelerator pedal sensor", "Wiring to the throttle")),
        Family(codes("P0562", "P0563", "P0620", "P0622"), Urgency.SERVICE_SOON, "Charging-system faults can leave you with a flat battery.",
            listOf("Alternator / regulator", "Battery", "Battery terminals and earth strap")),
        Family(range('P', 0x0700, 0x0799), Urgency.SERVICE_SOON, "Gearbox faults can cause harsh shifts or limp mode.",
            listOf("Transmission fluid", "Shift solenoid", "Speed sensor")),
        Family(codes("P2463", "P2002", "P244A", "P244B", "P2452", "P2453"), Urgency.SERVICE_SOON, "A blocked particulate filter raises back-pressure and can lead to limp mode.",
            listOf("DPF (regeneration drive or cleaning)", "DPF pressure sensor / hoses", "EGR valve")),
        Family(range('P', 0x0400, 0x0409), Urgency.SAFE, "EGR faults mostly affect emissions; drivability may suffer slightly.",
            listOf("EGR valve (carbon)", "EGR passages", "EGR position sensor")),
        Family(codes("P0420", "P0421", "P0430", "P0431"), Urgency.SAFE, "Emissions-only fault; the car drives normally.",
            listOf("Catalytic converter", "Downstream O2 sensor", "Exhaust leak before the sensor"),
            "The catalytic converter is not cleaning the exhaust as well as it should."),
        Family(range('P', 0x0440, 0x0457), Urgency.SAFE, "Fuel-vapour (EVAP) leak; no effect on how the car drives.",
            listOf("Fuel cap seal", "EVAP purge valve", "EVAP hoses / canister"),
            "The fuel-vapour recovery system has a leak or a faulty valve."),
        Family({ c -> range('P', 0x0030, 0x0067)(c) || range('P', 0x0130, 0x0167)(c) }, Urgency.SAFE, "Oxygen-sensor faults raise consumption slightly but are not urgent.",
            listOf("Oxygen sensor", "O2 sensor heater fuse/wiring", "Exhaust leak near the sensor")),
        Family(codes("P0128", "P0125"), Urgency.SAFE, "The engine warms up too slowly: higher consumption, weak cabin heat.",
            listOf("Thermostat (stuck open)", "Coolant temperature sensor", "Low coolant"),
            "The engine takes too long to reach its normal temperature."),
        Family(range('P', 0x0115, 0x0119), Urgency.SERVICE_SOON, "Without a valid coolant reading the fan and fuelling may misbehave.",
            listOf("Coolant temperature sensor", "Sensor connector", "Low coolant")),
        Family({ c -> c.startsWith("B00") }, Urgency.SERVICE_SOON, "Airbag/restraint fault: the airbag may not deploy in a crash.",
            listOf("Airbag clock spring", "Seat-belt pretensioner", "Seat connector under the seat")),
        Family({ c -> c.startsWith("C") }, Urgency.SERVICE_SOON, "Chassis (ABS/stability) fault: normal brakes work, but ABS may be off.",
            listOf("Wheel speed sensor", "ABS ring / tone wheel", "ABS module wiring")),
        Family({ c -> c.startsWith("U") }, Urgency.SERVICE_SOON, "Modules cannot talk to each other; related systems may misbehave.",
            listOf("Battery voltage / earths", "CAN wiring or connector", "The module named in the code")),
    )

    fun explain(code: DiagnosticCode, frame: FreezeFrameService.Frame? = null): DtcExplanation =
        explain(code.code, code.standardDescription, frame)

    fun explain(code: String, standardDescription: String?, frame: FreezeFrameService.Frame? = null): DtcExplanation {
        val c = code.uppercase()
        val info = GenericDtcLibrary.lookup(c)
        val family = families.firstOrNull { it.match(c) }
        val oem = c.length == 5 && c[1] in "13" // P1xxx / P3xxx (and B1, C1, U1) are manufacturer-defined
        val frameForCode = frame?.takeIf { it.dtc == null || it.dtc.equals(c, ignoreCase = true) }

        var urgency = family?.urgency ?: when (info?.severity) {
            Severity.INFO, Severity.LOW -> Urgency.SAFE
            null -> Urgency.SERVICE_SOON
            else -> Urgency.SERVICE_SOON
        }
        var reason = family?.reason ?: if (info == null) "Unknown code: treat it as needing a check until a mechanic reads it." else "Fault in ${info.category.lowercase()}."
        // Freeze frame showing an overheat escalates any code to "stop".
        val coolant = frameForCode?.value(0x05)
        if (coolant != null && coolant >= 115 && urgency != Urgency.STOP) {
            urgency = Urgency.STOP
            reason = "The coolant was at ${coolant.roundToInt()} °C when this code was set: the engine was overheating."
        }

        val parts = (family?.parts ?: info?.causes.orEmpty()).take(3).ifEmpty { listOf("Needs a workshop scan with manufacturer software") }
        val meaning = family?.meaning ?: info?.summary?.let { "The car reports: ${it.lowercase()}." }
            ?: standardDescription?.let { "The car reports: ${it.lowercase()}." }
            ?: if (oem) "Manufacturer-specific code; its exact meaning needs the brand's service information." else "No description available offline."
        val title = info?.summary ?: standardDescription ?: if (oem) "Manufacturer-specific code" else "Trouble code"

        return DtcExplanation(
            code = c,
            title = title,
            meaning = meaning,
            urgency = urgency,
            urgencyReason = reason,
            likelyParts = parts,
            context = frameForCode?.let(::context),
            hint = frameForCode?.let { hint(c, it) },
            manufacturerSpecific = oem,
        )
    }

    private fun FreezeFrameService.Frame.value(pid: Int): Double? = values.firstOrNull { it.pid == pid }?.value

    private fun context(f: FreezeFrameService.Frame): String? {
        val bits = listOfNotNull(
            f.value(0x0C)?.let { "%,d rpm".format(it.roundToInt()) },
            f.value(0x0D)?.let { "${it.roundToInt()} km/h" },
            f.value(0x04)?.let { "${it.roundToInt()}% load" },
            f.value(0x05)?.let { "coolant ${it.roundToInt()} °C" },
        )
        return if (bits.isEmpty()) null else "Set at " + bits.joinToString(", ") + "."
    }

    /** Uses operating conditions to narrow the cause, the way a technician reads a freeze frame. */
    internal fun hint(code: String, f: FreezeFrameService.Frame): String? {
        val rpm = f.value(0x0C)
        val load = f.value(0x04)
        val coolant = f.value(0x05)
        val speed = f.value(0x0D)
        val idle = rpm != null && rpm < 1100 && (speed == null || speed < 5)
        val heavy = load != null && load > 70
        return when {
            code in setOf("P0171", "P0174", "P2187") && idle ->
                "Lean at idle but not under load points to a vacuum leak: air sneaking in matters most when little air is metered."
            code in setOf("P0171", "P0174") && heavy ->
                "Lean under heavy load points to fuel delivery (pump, filter, injectors) rather than a vacuum leak."
            code.startsWith("P03") && heavy ->
                "Misfire under load is typical of a weak ignition coil or worn spark plug (spark breaks down at high cylinder pressure)."
            code.startsWith("P03") && idle ->
                "Misfire at idle can come from a vacuum leak, a clogged injector or low compression on one cylinder."
            coolant != null && coolant < 60 ->
                "Set while the engine was still cold; some faults only appear during warm-up."
            else -> null
        }
    }
}
