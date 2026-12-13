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
        /** Parts to check on a diesel when they differ (a diesel has no spark plugs or coils). */
        val dieselParts: List<String>? = null,
    )

    private fun range(prefix: Char, from: Int, to: Int): (String) -> Boolean = { c ->
        c.length == 5 && c[0] == prefix && c.substring(1).toIntOrNull(16)?.let { it in from..to } == true
    }
    private fun codes(vararg list: String): (String) -> Boolean = { it in list }

    // Oxygen sensors and their heaters only. P0033-35, P0039, P0045-49 (turbo), P0065-67 (injectors) and
    // P0148-49 (fuel delivery) sit in between and are much more serious.
    private val o2Codes = listOf(
        range('P', 0x0030, 0x0032), range('P', 0x0036, 0x0038), range('P', 0x0040, 0x0044),
        range('P', 0x0050, 0x0064), range('P', 0x0130, 0x0147), range('P', 0x0150, 0x0167),
    )
    private val misfire = range('P', 0x0300, 0x0312)

    // Ranges below use the hex value of the 4 digits after the letter (P0300 = 0x0300).
    private val families = listOf(
        Family(codes("P0217"), Urgency.STOP, "The engine is overheating.",
            listOf("Coolant level / leak", "Radiator fan or fan relay", "Thermostat or water pump"),
            "The engine control unit saw a dangerously high coolant temperature."),
        Family(codes("P0298"), Urgency.STOP, "The engine oil is overheating; hot oil stops protecting the bearings.",
            listOf("Engine oil level and grade", "Oil cooler", "Cooling system"),
            "The engine control unit saw a dangerously high oil temperature."),
        Family(codes("P0049"), Urgency.STOP, "The turbo spun faster than its limit. It can break up and send parts or oil into the engine.",
            listOf("Turbo wastegate or variable vanes", "Boost hoses and intercooler (leak)", "Boost pressure sensor"),
            "The turbocharger turbine overspeeded."),
        Family(codes("P0093", "P0094"), Urgency.STOP, "The car detected a fuel leak. Leaking fuel can catch fire.",
            listOf("Fuel lines and injector return pipes", "Fuel rail and connections", "Injector seals"),
            "The fuel system is losing pressure as if fuel is leaking."),
        Family(codes("P0218"), Urgency.STOP, "The gearbox is overheating.",
            listOf("Transmission fluid level", "Transmission cooler", "Torque converter")),
        Family(codes("P0524", "P0521", "P0522", "P0523", "P0520"), Urgency.STOP, "Low or unreliable oil pressure can destroy the engine in minutes.",
            listOf("Engine oil level", "Oil pressure sensor or switch", "Oil pump"),
            "The oil pressure reading is low or implausible."),
        Family(codes("P0087", "P0088"), Urgency.STOP, "Fuel rail pressure is out of range; the engine may cut out or a leak may be present.",
            listOf("Fuel filter", "High-pressure fuel pump", "Rail pressure sensor / regulator")),
        Family({ c -> c in setOf("P0039", "P0234", "P0299") || range('P', 0x0033, 0x0035)(c) || range('P', 0x0045, 0x0048)(c) || range('P', 0x0235, 0x0250)(c) },
            Urgency.SERVICE_SOON, "Turbo boost is not controlled properly. Expect low power; avoid hard acceleration until it is checked.",
            listOf("Boost hoses and intercooler (leak)", "Turbo wastegate, vanes or actuator", "Boost control solenoid or sensor"),
            "The turbocharger's boost control has a fault."),
        Family(codes("P0148", "P0149"), Urgency.SERVICE_SOON, "Fuel delivery or injection timing is wrong; the engine may lose power or stall.",
            listOf("Fuel filter", "High-pressure fuel pump", "Injectors or timing"),
            "Fuel is not being delivered as the engine control unit expects."),
        Family(range('P', 0x0065, 0x0067), Urgency.SERVICE_SOON, "The air-assisted injector circuit has a fault.",
            listOf("Air-assist valve", "Wiring and connector", "Fuse")),
        Family(range('P', 0x0480, 0x0485), Urgency.SERVICE_SOON, "The radiator fan may not run. Watch the temperature gauge, above all in slow traffic.",
            listOf("Radiator fan motor", "Fan relay and fuse", "Fan wiring"),
            "The cooling fan circuit has a fault."),
        Family(codes("P203F", "P204F", "P20E8", "P20EE"), Urgency.SERVICE_SOON, "AdBlue system fault: many diesels refuse to restart after a countdown.",
            listOf("AdBlue level and quality", "AdBlue pump or injector", "NOx sensor")),
        Family(range('P', 0x0300, 0x0312), Urgency.SERVICE_SOON, "Misfires send unburnt fuel into the catalytic converter. If the check-engine light is flashing, stop.",
            listOf("Spark plug", "Ignition coil", "Fuel injector"),
            "One or more cylinders are not firing properly.",
            dieselParts = listOf("Fuel injector", "Fuel supply (filter, air in fuel)", "Cylinder compression")),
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
        Family(codes("P244A"), Urgency.SERVICE_SOON, "Pressure across the particulate filter is too low, so the filter may be cracked, missing or misread.",
            listOf("DPF pressure sensor hoses (off or split)", "DPF pressure sensor", "Damaged or removed DPF"),
            "The exhaust passes through the particulate filter too easily."),
        Family(codes("P2002"), Urgency.SERVICE_SOON, "The particulate filter is not trapping soot as it should.",
            listOf("DPF (cracked or worn)", "DPF pressure sensor / hoses", "Exhaust leak")),
        Family(codes("P2452", "P2453", "P2454", "P2455"), Urgency.SERVICE_SOON, "Without this sensor the car cannot tell when the particulate filter is full.",
            listOf("DPF pressure sensor", "Sensor hoses (blocked or split)", "Wiring")),
        Family(codes("P2463", "P244B", "P242F", "P2458", "P2459"), Urgency.SERVICE_SOON, "A blocked particulate filter raises back-pressure and can lead to limp mode.",
            listOf("DPF (regeneration drive or cleaning)", "DPF pressure sensor / hoses", "EGR valve")),
        Family(range('P', 0x0400, 0x0409), Urgency.SAFE, "EGR faults mostly affect emissions; drivability may suffer slightly.",
            listOf("EGR valve (carbon)", "EGR passages", "EGR position sensor")),
        Family(codes("P0420", "P0421", "P0430", "P0431"), Urgency.SAFE, "Emissions-only fault; the car drives normally.",
            listOf("Catalytic converter", "Downstream O2 sensor", "Exhaust leak before the sensor"),
            "The catalytic converter is not cleaning the exhaust as well as it should."),
        Family(range('P', 0x0440, 0x0457), Urgency.SAFE, "Fuel-vapour (EVAP) leak; no effect on how the car drives.",
            listOf("Fuel cap seal", "EVAP purge valve", "EVAP hoses / canister"),
            "The fuel-vapour recovery system has a leak or a faulty valve."),
        Family({ c -> o2Codes.any { it(c) } }, Urgency.SAFE, "Oxygen-sensor faults raise consumption slightly but are not urgent.",
            listOf("Oxygen sensor", "O2 sensor heater fuse/wiring", "Exhaust leak near the sensor")),
        Family(codes("P0128", "P0125"), Urgency.SAFE, "The engine warms up too slowly: higher consumption, weak cabin heat.",
            listOf("Thermostat (stuck open)", "Coolant temperature sensor", "Low coolant"),
            "The engine takes too long to reach its normal temperature."),
        Family(range('P', 0x0115, 0x0119), Urgency.SERVICE_SOON, "Without a valid coolant reading the fan and fuelling may misbehave.",
            listOf("Coolant temperature sensor", "Sensor connector", "Low coolant")),
        Family({ c -> c.startsWith("B00") }, Urgency.SERVICE_SOON, "Airbag/restraint fault: the airbag may not deploy in a crash.",
            listOf("Airbag clock spring", "Seat-belt pretensioner", "Seat connector under the seat")),
        Family({ c -> c.startsWith("C") }, Urgency.SERVICE_SOON,
            "Chassis code: brakes, ABS, stability, steering or suspension, and this app cannot tell which. If the brake warning light is on, or the pedal or steering feels different, do not drive.",
            listOf("Brake fluid level and brake warning light", "Wheel speed sensor and wiring", "Steering or suspension sensor")),
        Family({ c -> c.startsWith("U") }, Urgency.SERVICE_SOON, "Modules cannot talk to each other; related systems may misbehave.",
            listOf("Battery voltage / earths", "CAN wiring or connector", "The module named in the code")),
    )

    fun explain(code: DiagnosticCode, frame: FreezeFrameService.Frame? = null, diesel: Boolean? = null): DtcExplanation =
        explain(code.code, code.standardDescription, frame, diesel)

    /** [diesel] null means the fuel is unknown; parts that only petrol engines have are then marked. */
    fun explain(code: String, standardDescription: String?, frame: FreezeFrameService.Frame? = null, diesel: Boolean? = null): DtcExplanation {
        val c = code.uppercase()
        val info = GenericDtcLibrary.lookup(c)
        val family = families.firstOrNull { it.match(c) }
        val oem = CodeType.of(c) == CodeType.MANUFACTURER
        val frameForCode = frame?.takeIf { it.dtc == null || it.dtc.equals(c, ignoreCase = true) }

        var urgency = family?.urgency ?: when (info?.severity) {
            Severity.INFO, Severity.LOW -> Urgency.SAFE
            null -> Urgency.SERVICE_SOON
            else -> Urgency.SERVICE_SOON
        }
        var reason = family?.reason ?: if (c == "P1299") "On Ford-group cars this means the engine overheated. If the temperature gauge is high, stop and switch off."
            else if (info == null) "This app has no details for this code: treat it as needing a check until a mechanic reads it." else "Fault in ${info.category.lowercase()}."
        // Freeze frame showing an overheat escalates any code to "stop".
        val coolant = frameForCode?.value(0x05)
        if (coolant != null && coolant >= 115 && urgency != Urgency.STOP) {
            urgency = Urgency.STOP
            reason = "The coolant was at ${coolant.roundToInt()} °C when this code was set: the engine was overheating."
        }

        val familyParts = when {
            family?.dieselParts == null || diesel == false -> family?.parts
            diesel == true -> family.dieselParts
            else -> listOf("Fuel injector", "Spark plug (petrol engines)", "Ignition coil (petrol engines)")
        }
        val parts = (familyParts ?: info?.causes.orEmpty()).take(3).ifEmpty { listOf("Needs a workshop scan with manufacturer software") }
        val meaning = family?.meaning ?: info?.summary?.let { "The car reports: ${it.lowercase()}." }
            ?: standardDescription?.let { "The car reports: ${it.lowercase()}." }
            ?: if (oem) "Manufacturer-specific code; its exact meaning needs the brand's service information."
            else "This is a standard OBD code, but this app has no description for it yet. Look it up by number or ask a mechanic."
        val title = info?.summary ?: standardDescription ?: if (oem) "Manufacturer-specific code" else "Standard code, no description in this app"

        return DtcExplanation(
            code = c,
            title = title,
            meaning = meaning,
            urgency = urgency,
            urgencyReason = reason,
            likelyParts = parts,
            context = frameForCode?.let(::context),
            hint = frameForCode?.let { hint(c, it, diesel) },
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
    internal fun hint(code: String, f: FreezeFrameService.Frame, diesel: Boolean? = null): String? {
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
            misfire(code) && heavy && diesel == true ->
                "Misfire under load on a diesel points to fuel supply or a worn injector."
            misfire(code) && heavy && diesel == false ->
                "Misfire under load is typical of a weak ignition coil or worn spark plug (spark breaks down at high cylinder pressure)."
            misfire(code) && idle ->
                if (diesel == true) "Misfire at idle on a diesel can come from a worn injector, air in the fuel or low compression."
                else "Misfire at idle can come from a vacuum leak, a clogged injector or low compression on one cylinder."
            coolant != null && coolant < 60 ->
                "Set while the engine was still cold; some faults only appear during warm-up."
            else -> null
        }
    }
}
