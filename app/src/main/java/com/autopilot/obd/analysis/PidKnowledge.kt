package com.autopilot.obd.analysis

import java.util.Locale

/** Fuel family of the active vehicle profile; drives which ranges apply. */
enum class FuelKind(val label: String) {
    PETROL("Petrol"),
    DIESEL("Diesel"),
    HYBRID("Hybrid"),
    CNG("CNG"),
    LPG("LPG"),
    ELECTRIC("Electric"),
    UNKNOWN("Not set");

    val sparkIgnition: Boolean get() = this != DIESEL && this != ELECTRIC

    companion object {
        /** Accepts free text from the vehicle profile ("Petrol", "Gasoline", "diesel"...) or PID 51 codes. */
        fun parse(text: String?): FuelKind {
            val t = text?.lowercase(Locale.US)?.trim() ?: return UNKNOWN
            return when {
                t.isEmpty() -> UNKNOWN
                "diesel" in t -> DIESEL
                "hybrid" in t -> HYBRID
                "electric" in t || t == "ev" || "bev" in t -> ELECTRIC
                "lpg" in t || "propane" in t || "autogas" in t -> LPG
                "cng" in t || "gas (" in t -> CNG
                "petrol" in t || "gasoline" in t || "gas" in t || "benzin" in t || "ethanol" in t || "flex" in t -> PETROL
                else -> UNKNOWN
            }
        }

        /** SAE J1979 PID 51 fuel type coding. */
        fun fromPid51(code: Int): FuelKind = when (code) {
            1, 2, 3, 9, 10, 11 -> PETROL
            5, 7, 12, 14 -> LPG
            4, 23 -> DIESEL
            6, 13 -> CNG
            17, 18, 19, 20, 21, 22 -> if (code == 19) DIESEL else HYBRID
            else -> UNKNOWN
        }

        /** Codes 9-14 are "bi-fuel, now running on ...": the car can switch, so they describe this moment only. */
        fun isBiFuelCode(code: Int): Boolean = code in 9..14
    }
}

/**
 * What the app currently knows about the engine's operating state. Every range is chosen against this
 * context, because "normal" depends on it: 1100 rpm is fine on a cold start but high on a warm idle.
 */
data class VehicleContext(
    val fuel: FuelKind = FuelKind.UNKNOWN,
    val engineRunning: Boolean = false,
    val coolantC: Double? = null,
    val rpm: Double? = null,
    val speedKph: Double? = null,
    val idling: Boolean = false,
    val turboDetected: Boolean = false,
    val baroKpa: Double? = null,
    val displacementL: Double? = null,
    val runTimeS: Long = 0,
    /** Commanded EGR, percent; the EGR error is meaningless while this is 0. */
    val egrCommandPct: Double? = null,
    /** The alternator has shown a clear charging voltage recently (smart-charging cars dip on purpose). */
    val chargingSeen: Boolean = false,
) {
    val warm: Boolean get() = (coolantC ?: 0.0) >= 75.0
    val cold: Boolean get() = coolantC != null && coolantC < 60.0
    val diesel: Boolean get() = fuel == FuelKind.DIESEL
    /** Petrol-only limits must not be applied to a car that may be a diesel. */
    val fuelUnknown: Boolean get() = fuel == FuelKind.UNKNOWN
    val hybrid: Boolean get() = fuel == FuelKind.HYBRID

    /** Short human description used in the info sheet, e.g. "Warm engine · idling · petrol". */
    val label: String
        get() = buildList {
            add(
                when {
                    !engineRunning -> "Engine off"
                    coolantC == null -> "Engine running"
                    warm -> "Warm engine"
                    cold -> "Cold engine"
                    else -> "Warming up"
                },
            )
            if (engineRunning) add(if (idling) "idling" else if ((speedKph ?: 0.0) > 3) "driving" else "stationary")
            add(if (fuel == FuelKind.UNKNOWN) "fuel type not set" else fuel.label.lowercase(Locale.US))
        }.joinToString(" · ")
}

/** Result of judging one value against its range. Colours map from this in the UI. */
enum class Level(val label: String) {
    UNKNOWN("No data"),
    INFO("Reference"),
    COLD("Warming up"),
    NORMAL("Normal"),
    LOW_WATCH("Below typical"),
    HIGH_WATCH("Above typical"),
    LOW_ALERT("Too low"),
    HIGH_ALERT("Too high");

    val isAlert: Boolean get() = this == LOW_ALERT || this == HIGH_ALERT
    val isWatch: Boolean get() = this == LOW_WATCH || this == HIGH_WATCH
}

/**
 * A typical range for the current context.
 *
 * Values inside [idealLow]..[idealHigh] are normal; between ideal and alert they deserve a look; past
 * an alert limit they are outside what a healthy vehicle shows. Null limits mean "no limit on that side".
 */
data class PidRange(
    val displayMin: Double,
    val displayMax: Double,
    val idealLow: Double?,
    val idealHigh: Double?,
    val alertLow: Double? = null,
    val alertHigh: Double? = null,
    val condition: String,
    /** When false the range is shown for reference but values are not judged (e.g. throttle position). */
    val judged: Boolean = true,
) {
    fun evaluate(value: Double): Level = when {
        !judged -> Level.INFO
        alertLow != null && value < alertLow -> Level.LOW_ALERT
        alertHigh != null && value > alertHigh -> Level.HIGH_ALERT
        idealLow != null && value < idealLow -> Level.LOW_WATCH
        idealHigh != null && value > idealHigh -> Level.HIGH_WATCH
        else -> Level.NORMAL
    }
}

/** Everything the long-press sheet needs to explain a value. */
data class PidInsight(
    val pid: Int,
    val level: Level,
    val range: PidRange?,
    /** Why the value is what it is right now, in plain language, for this context. */
    val explanation: String,
    /** What to do or check if the value is outside its range. Empty when nothing to do. */
    val advice: String?,
)

/**
 * Rule-based reference ranges for standard SAE J1979 PIDs.
 *
 * These are generic engineering ranges for healthy passenger vehicles, chosen per fuel type and engine
 * state. They are not manufacturer specifications; the sheet says so. Nothing here needs a network or
 * an AI model: each judgement is a deterministic, explainable comparison.
 */
object PidKnowledge {

    private fun ch(source: Int, index: Int) = 0x1000 + source * 16 + index
    /** Oxygen sensors before the catalyst (sensor 1 of each bank) and after it; the numbering depends on the car. */
    private fun upstream(pid: Int) = com.autopilot.obd.telemetry.pid.PidRegistry.oxygenPosition(pid).second == 1
    private object UpstreamO2 { operator fun contains(pid: Int) = pid in 0x14..0x1B && upstream(pid) }
    private object DownstreamO2 { operator fun contains(pid: Int) = pid in 0x14..0x1B && !upstream(pid) }
    private object UpstreamLambda { operator fun contains(pid: Int) = pid in LAMBDA && upstream(pid) }
    private val LAMBDA = ((0x24..0x2B) + (0x34..0x3B)).toSet()

    fun range(pid: Int, ctx: VehicleContext): PidRange? {
        val running = ctx.engineRunning
        return when (pid) {
            0x04 -> when {
                !running -> null
                ctx.idling -> PidRange(0.0, 100.0, 12.0, if (ctx.warm) 35.0 else 45.0, alertHigh = 60.0, condition = "Idle, ${warmth(ctx)}")
                else -> PidRange(0.0, 100.0, 0.0, 100.0, condition = "Driving: varies with throttle", judged = false)
            }
            0x05 -> if (!running) {
                PidRange(-40.0, 130.0, null, null, condition = "Engine off", judged = false)
            } else if (ctx.diesel) {
                PidRange(-20.0, 130.0, 75.0, 100.0, alertHigh = 108.0, condition = "Running, diesel")
            } else {
                PidRange(-20.0, 130.0, 80.0, 105.0, alertHigh = 110.0, condition = "Running, petrol")
            }
            0x06, 0x08 -> if (running && ctx.warm) {
                PidRange(-30.0, 30.0, -10.0, 10.0, -25.0, 25.0, condition = "Warm engine, closed loop")
            } else {
                PidRange(-30.0, 30.0, -10.0, 10.0, condition = "Cold or off: open loop, not judged", judged = false)
            }
            0x07, 0x09 -> PidRange(-30.0, 30.0, -10.0, 10.0, -20.0, 20.0, condition = "Learned correction, any state")
            0x0A -> if (ctx.diesel || ctx.fuelUnknown) null else PidRange(0.0, 700.0, 250.0, 450.0, 200.0, 600.0, condition = "Port-injection petrol, running")
            0x0B -> when {
                !running -> PidRange(0.0, 255.0, null, null, condition = "Engine off: reads barometric pressure", judged = false)
                ctx.fuelUnknown -> PidRange(0.0, 300.0, null, null, condition = "Set the fuel type to judge this", judged = false)
                ctx.diesel -> {
                    // Follows outside pressure: 101 kPa at the coast, about 70 kPa at 3,000 m.
                    val b = ctx.baroKpa ?: 100.0
                    PidRange(0.0, 300.0, b - 15, b + 15, condition = "Diesel at idle (no throttle plate)", judged = ctx.idling && ctx.baroKpa != null)
                }
                ctx.idling && ctx.warm -> PidRange(0.0, 110.0, 20.0, 45.0, alertHigh = 70.0, condition = "Warm idle, petrol")
                ctx.idling -> PidRange(0.0, 110.0, 20.0, 55.0, alertHigh = 75.0, condition = "Cold idle, petrol")
                else -> PidRange(0.0, if (ctx.turboDetected) 250.0 else 110.0, null, null, condition = "Driving: varies with load", judged = false)
            }
            0x0C -> when {
                !running -> PidRange(0.0, 7000.0, null, null, condition = "Engine off", judged = false)
                ctx.idling && ctx.warm -> if (ctx.diesel) {
                    PidRange(0.0, 5000.0, 650.0, 950.0, 450.0, 1200.0, condition = "Warm idle, diesel")
                } else {
                    PidRange(0.0, 7000.0, 600.0, 950.0, 450.0, 1250.0, condition = "Warm idle, petrol")
                }
                ctx.idling -> PidRange(0.0, 7000.0, 700.0, 1500.0, 450.0, 1800.0, condition = "Cold idle (fast idle is normal)")
                ctx.hybrid -> PidRange(0.0, 7000.0, null, 4500.0, alertHigh = 6300.0, condition = "Driving, hybrid (the engine stops on purpose)")
                ctx.fuelUnknown -> PidRange(0.0, 7000.0, null, null, condition = "Set the fuel type to judge this", judged = false)
                ctx.diesel -> PidRange(0.0, 5000.0, 900.0, 3500.0, alertHigh = 4500.0, condition = "Driving, diesel")
                else -> PidRange(0.0, 7000.0, 900.0, 4500.0, alertHigh = 6300.0, condition = "Driving, petrol")
            }
            0x0D -> PidRange(0.0, 200.0, null, null, condition = "Road speed", judged = false)
            0x0E -> if (running && ctx.idling && !ctx.diesel && !ctx.fuelUnknown) {
                PidRange(-20.0, 50.0, -5.0, 25.0, condition = "Warm idle, petrol")
            } else {
                PidRange(-20.0, 50.0, null, null, condition = "Varies with load and rpm", judged = false)
            }
            0x0F -> PidRange(-20.0, 90.0, -15.0, 55.0, alertHigh = 70.0, condition = "Any state")
            0x10 -> PidRange(0.0, 200.0, null, null, condition = mafCondition(ctx), judged = false)
            0x11, 0x45, 0x47, 0x48, 0x49, 0x4A, 0x4B, 0x4C, 0x5A ->
                PidRange(0.0, 100.0, null, null, condition = "Driver input", judged = false)
            0x21 -> PidRange(0.0, 100.0, 0.0, 0.0, alertHigh = 0.5, condition = "Should stay at 0")
            0x4D -> PidRange(0.0, 600.0, 0.0, 0.0, alertHigh = 0.5, condition = "Should stay at 0")
            0x2D, ch(0x69, 2) -> if ((ctx.egrCommandPct ?: 0.0) > 5) PidRange(-100.0, 100.0, -15.0, 15.0, -30.0, 30.0, condition = "EGR commanded")
            else PidRange(-100.0, 100.0, null, null, condition = "Only meaningful while EGR is commanded", judged = false)
            0x2F -> PidRange(0.0, 100.0, 15.0, 100.0, alertLow = 8.0, condition = "Tank level")
            0x33 -> PidRange(45.0, 110.0, 54.0, 106.0, 45.0, 110.0, condition = "Sea level ≈ 101 kPa; about 55-60 kPa on the highest mountain roads")
            0x3C, 0x3D -> if (running) {
                // Cold after a start, and cool on diesels at light load: only overheating is judged.
                PidRange(0.0, 1100.0, null, 800.0, alertHigh = 900.0, condition = "Running; works above about 300 °C")
            } else {
                null
            }
            0x42 -> if (running && (ctx.chargingSeen || ctx.hybrid)) {
                PidRange(10.0, 16.0, 12.2, 15.0, 11.8, 15.5, condition = if (ctx.hybrid) "Hybrid: charged by the high-voltage battery" else "Engine running; seen charging in this drive, smart charging may dip")
            } else if (running) {
                PidRange(10.0, 16.0, 13.4, 14.8, 12.8, 15.2, condition = "Engine running (alternator charging)")
            } else {
                PidRange(10.0, 16.0, 12.4, 13.0, alertLow = 11.9, condition = "Engine off (battery resting)")
            }
            0x44 -> if (running && ctx.warm && ctx.idling && !ctx.diesel && !ctx.fuelUnknown) {
                PidRange(0.7, 1.3, 0.97, 1.03, 0.9, 1.1, condition = "Warm idle, petrol (λ = 1)")
            } else {
                PidRange(0.7, 2.0, null, null, condition = "Varies: rich under load, lean on overrun", judged = false)
            }
            0x46 -> PidRange(-30.0, 55.0, null, null, condition = "Outside air", judged = false)
            0x5B -> PidRange(0.0, 100.0, null, null, condition = "Hybrid battery: kept between about 30 and 80% by the car", judged = false)
            0x5C -> if (running && ctx.warm) {
                PidRange(0.0, 160.0, 80.0, 120.0, alertHigh = 135.0, condition = "Warm engine")
            } else {
                PidRange(-20.0, 160.0, null, null, condition = "Warming up", judged = false)
            }
            0x7C, ch(0x7C, 1) -> PidRange(0.0, 900.0, null, 700.0, alertHigh = 850.0, condition = "Regeneration runs ~550-650 °C")
            in UpstreamO2 -> PidRange(0.0, 1.1, 0.1, 0.9, condition = "Upstream sensor: should switch rapidly", judged = false)
            in DownstreamO2 -> if (running && ctx.warm && !ctx.diesel && !ctx.fuelUnknown) {
                PidRange(0.0, 1.1, 0.45, 0.9, condition = "Downstream sensor, warm: steady")
            } else {
                PidRange(0.0, 1.1, null, null, condition = "Not judged until warm", judged = false)
            }
            0x5E -> PidRange(0.0, 30.0, null, null, condition = if (ctx.idling) "Idle: about 0.5-1.5 L/h for most cars" else "Varies with load", judged = false)
            // ---- extended standard PIDs (see telemetry/pid/ExtendedPids.kt)
            in UpstreamLambda -> if (running && ctx.warm && ctx.idling && !ctx.diesel && !ctx.fuelUnknown) {
                PidRange(0.6, 1.6, 0.97, 1.03, 0.9, 1.1, condition = "Warm idle, petrol: held at λ 1.00")
            } else {
                PidRange(0.6, 1.6, null, null, condition = if (ctx.diesel) "Diesels always run lean (λ 1.3-5)" else "Varies: rich under load, lean on overrun", judged = false)
            }
            in LAMBDA -> PidRange(0.6, 1.6, null, null, condition = "Downstream / other sensor position", judged = false)
            0x3E, 0x3F -> if (running) PidRange(0.0, 1100.0, null, 800.0, alertHigh = 900.0, condition = "Running; works above about 300 °C") else null
            0x55, 0x56, 0x57, 0x58 -> if (running && ctx.warm) PidRange(-30.0, 30.0, -10.0, 10.0, -25.0, 25.0, condition = "Rear-sensor trim, warm engine") else null
            0x67, ch(0x67, 1) -> range(0x05, ctx)
            0x68, ch(0x68, 1) -> range(0x0F, ctx)
            0x66, ch(0x66, 1) -> range(0x10, ctx)
            0x6F, ch(0x6F, 1) -> {
                val b = ctx.baroKpa
                if (running && b != null) PidRange(40.0, 110.0, b - 12, b + 5, alertLow = b - 25, condition = "Before the compressor: near outside pressure") else null
            }
            0x77, ch(0x77, 1) -> if (running) PidRange(-20.0, 120.0, null, 60.0, alertHigh = 80.0, condition = "Charge air after the intercooler") else null
            0x78, 0x79, ch(0x78, 1), ch(0x78, 2), ch(0x78, 3), ch(0x79, 1), ch(0x79, 2), ch(0x79, 3) -> if (running) {
                if (ctx.diesel) PidRange(0.0, 1000.0, null, 700.0, alertHigh = 800.0, condition = "Diesel exhaust: higher during DPF regeneration")
                else PidRange(0.0, 1100.0, null, 900.0, alertHigh = 980.0, condition = "Petrol exhaust gas")
            } else null
            ch(0x75, 2), ch(0x76, 2) -> if (running) {
                if (ctx.diesel) PidRange(0.0, 1000.0, null, 750.0, alertHigh = 850.0, condition = "Turbine inlet, diesel")
                else PidRange(0.0, 1100.0, null, 950.0, alertHigh = 1000.0, condition = "Turbine inlet, petrol")
            } else null
            ch(0x75, 1), ch(0x76, 1) -> if (running) PidRange(-20.0, 220.0, null, 160.0, alertHigh = 190.0, condition = "Compressor outlet, before the intercooler") else null
            0x7A, 0x7B -> when {
                !running -> null
                ctx.idling -> PidRange(-1.0, 15.0, null, 3.0, alertHigh = 8.0, condition = "Idle: a clean filter shows a small pressure drop")
                else -> PidRange(-1.0, 60.0, null, null, condition = "Driving: rises with exhaust flow", judged = false)
            }
            0x85, 0x9B -> PidRange(0.0, 100.0, 15.0, 100.0, alertLow = 5.0, condition = "AdBlue tank")
            ch(0x9B, 1) -> PidRange(20.0, 45.0, 30.0, 35.0, 25.0, 40.0, condition = "Correct AdBlue is 32.5% urea")
            0x70, ch(0x70, 1) -> PidRange(50.0, 300.0, null, null, condition = "Absolute boost pressure (outside air ≈ 101 kPa)", judged = false)
            0x74, ch(0x74, 1) -> PidRange(0.0, 250_000.0, null, null, condition = "Turbo shaft speed", judged = false)
            else -> null
        }
    }

    fun evaluate(pid: Int, value: Double?, ctx: VehicleContext): Level {
        if (value == null) return Level.UNKNOWN
        if (pid == 0x05 && ctx.engineRunning && value < (if (ctx.diesel) 75.0 else 80.0)) return Level.COLD
        return range(pid, ctx)?.evaluate(value) ?: Level.INFO
    }

    fun insight(pid: Int, value: Double?, ctx: VehicleContext): PidInsight {
        val range = range(pid, ctx)
        val level = evaluate(pid, value, ctx)
        return PidInsight(pid, level, range, explain(pid, value, ctx, level), advice(pid, level, ctx))
    }

    private fun warmth(ctx: VehicleContext) = if (ctx.warm) "warm engine" else "cold engine"

    private fun mafCondition(ctx: VehicleContext): String {
        val d = ctx.displacementL ?: return "Scales with engine size and rpm"
        return "Warm idle on a %.1f L engine: roughly %.1f-%.1f g/s".format(Locale.US, d, d * 1.2, d * 2.5)
    }

    private fun f(v: Double, d: Int = 0) = "%.${d}f".format(Locale.US, v)

    /** Plain-language reason for the current value. Deterministic: same input, same text. */
    fun explain(pid: Int, value: Double?, ctx: VehicleContext, level: Level): String {
        if (value == null) return "No value yet. The adapter has not returned this parameter in this session."
        return when (pid) {
            0x0C -> when {
                !ctx.engineRunning || value < 50 -> "Engine is not turning. RPM reads 0 with the ignition on and the engine stopped."
                ctx.idling && !ctx.warm -> "Fast idle: a cold engine idles higher (often 900-1400 rpm) to warm the catalyst and run smoothly. It drops as coolant passes ~70 °C."
                ctx.idling && level == Level.HIGH_WATCH -> "Warm idle is higher than typical. Air-conditioning, electrical load or an idle-air learn in progress can raise it; a vacuum leak or sticking throttle can too."
                ctx.idling -> "Stable warm idle. The ECU holds this speed with the throttle closed."
                else -> "Engine speed follows gear and road speed. Ratio of rpm to speed changes as the gearbox shifts."
            }
            0x05 -> when {
                !ctx.engineRunning -> "Engine off: coolant shows residual heat from the last drive or ambient temperature."
                value < 40 -> "Cold engine. The ECU enriches the mixture and raises idle until it warms up. This is expected right after a start."
                value < (if (ctx.diesel) 75 else 80) -> "Warming up. The thermostat stays closed until roughly 82-90 °C, so temperature climbs steadily while driving."
                value <= 105 -> "Normal operating temperature. The thermostat is open and regulating, and the cooling fan cycles as needed."
                value <= 110 -> "Running warm. Common in slow traffic on a hot day while the fan catches up, but watch that it comes back down."
                else -> "Above the normal operating band. Sustained values here can damage the head gasket; stop safely and let it cool."
            }
            0x04 -> when {
                !ctx.engineRunning -> "Engine off."
                ctx.idling -> "At idle the engine only needs enough air to overcome friction and accessories, so load sits low (about 15-35%)."
                else -> "Load is the share of maximum airflow the engine is using now. It rises with throttle and hills and falls when coasting."
            }
            0x06, 0x08 -> when {
                !ctx.warm -> "Short-term trim reacts to the oxygen sensor every fraction of a second. On a cold engine the ECU runs open loop, so trim is often fixed near 0%."
                value > 10 -> "The ECU is adding ${f(value, 1)}% fuel right now because the oxygen sensor sees a lean mixture."
                value < -10 -> "The ECU is removing ${f(-value, 1)}% fuel right now because the oxygen sensor sees a rich mixture."
                else -> "Small, fast corrections around 0% are normal: the ECU nudges fuel up and down to hold λ = 1."
            }
            0x07, 0x09 -> when {
                value > 10 -> "Learned correction of +${f(value, 1)}%: over time the ECU has had to add fuel. Typical causes are unmetered air (vacuum leak), low fuel pressure or a dirty MAF."
                value < -10 -> "Learned correction of ${f(value, 1)}%: the ECU is consistently removing fuel. Typical causes are leaking injectors, high fuel pressure or a biased oxygen sensor."
                else -> "The engine's learned fuel correction is small, which means air and fuel metering agree well."
            }
            0x0B -> when {
                !ctx.engineRunning -> "Engine off: no vacuum, so the sensor reads atmospheric pressure (${f(value)} kPa)."
                ctx.diesel -> "Diesels have no throttle plate, so manifold pressure sits near atmospheric at idle and rises with turbo boost."
                ctx.idling -> "The closed throttle creates vacuum. Lower kPa means stronger vacuum; a healthy petrol idle is about 25-45 kPa."
                value > (ctx.baroKpa ?: 101.0) + 5 -> "Above atmospheric: the turbo is boosting by about ${f(value - (ctx.baroKpa ?: 101.0))} kPa."
                else -> "Manifold pressure tracks throttle opening: low when coasting, close to atmospheric at full throttle."
            }
            0x42 -> when {
                ctx.engineRunning && value >= 13.4 -> "The alternator is charging. 13.6-14.7 V is normal; some cars with smart charging dip lower during cruise."
                ctx.engineRunning && value >= 12.8 -> "Lower than a typical charging voltage. Cars with smart alternators deliberately do this at times; on older cars it can mean a weak alternator."
                ctx.engineRunning -> "Below battery voltage with the engine running: the alternator is likely not charging."
                value >= 12.6 -> "Engine off: a resting battery at ${f(value, 2)} V is well charged."
                value >= 12.2 -> "Engine off: the battery is partly discharged. A drive or a charger will bring it back."
                else -> "Engine off: battery is low and may struggle to start the engine."
            }
            0x0F -> when {
                value > 55 -> "Intake air is hot. Heat soak in traffic or after a stop is common; hot air reduces power and raises knock risk."
                else -> "Intake air temperature. It sits a little above outside air when moving and climbs when standing still."
            }
            0x0E -> when {
                value < 0 && !ctx.idling -> "Ignition is retarded (after TDC). Under load this usually means the knock sensor asked the ECU to pull timing."
                else -> "Ignition timing in degrees before top dead centre. The ECU advances it at light load and retards it under heavy load or knock."
            }
            0x10 -> "Mass of air entering the engine. It rises with rpm and throttle; fuel is metered to match it."
            0x2F -> if (value < 15) "Fuel tank is low." else "Fuel tank level as reported by the sender."
            0x21 -> if (value > 0) "The car has been driven ${f(value)} km with the check-engine light on." else "No distance driven with the check-engine light on."
            0x4D -> if (value > 0) "The engine has run ${f(value)} minutes with the check-engine light on." else "No running time with the check-engine light on."
            0x3C, 0x3D -> "Catalyst temperature. It needs ~300 °C to work; sustained readings above ~900 °C usually mean misfire or a rich mixture overheating it."
            0x44 -> "Commanded air-fuel ratio, where 1.00 is chemically correct. Below 1 is rich (acceleration, cold start); above 1 is lean (overrun)."
            in UpstreamO2 -> "Upstream oxygen sensor. On a warm engine it should swing between about 0.1 V (lean) and 0.9 V (rich) several times a second."
            in DownstreamO2 -> "Downstream oxygen sensor behind the catalyst. A healthy catalyst smooths the exhaust, so this sensor stays steady (about 0.5-0.8 V)."
            0x5C -> "Engine oil temperature. Oil warms more slowly than coolant and is normally 90-120 °C when fully warm."
            0x33 -> "Barometric pressure used by the ECU to correct fuelling for altitude and weather."
            0x5E -> "Fuel being injected right now, reported directly by the ECU."
            0x03 -> when (value.toInt()) {
                0 -> "Engine off: no fuel control."
                1 -> "Open loop because the engine is cold: the ECU uses fixed fuel tables until the oxygen sensor is hot."
                2 -> "Closed loop: the ECU is reading the oxygen sensor and trimming fuel to hold the ideal mixture. This is normal on a warm engine."
                4 -> "Open loop on purpose: heavy acceleration (extra fuel for power) or fuel cut while coasting."
                8 -> "Open loop because of a system fault: the ECU does not trust the oxygen sensor. Read the codes."
                16 -> "Closed loop, but the ECU has flagged a fault in one feedback sensor."
                else -> "Fuel system status code ${value.toInt()}."
            }
            in UpstreamLambda -> "Measured air-fuel ratio as lambda. On a warm petrol idle it hovers at 1.00 (14.7:1 air to fuel); below 1 is rich, above 1 lean. Diesels always run lean."
            in LAMBDA -> "Lambda from a wide-band sensor at this position."
            0x7A, 0x7B -> "Pressure drop across the particulate filter. It grows as soot collects and falls after a regeneration burns it off."
            0x85, 0x9B -> if (value < 15) "AdBlue is low; top it up soon. Many diesels limit power when it runs out." else "AdBlue level in the tank."
            0xA6 -> "Odometer reading stored by the ECU."
            0x7F -> "Engine running hours counted by the ECU over its life."
            else -> when (level) {
                Level.NORMAL -> "Within the typical range for the current conditions."
                Level.LOW_WATCH, Level.HIGH_WATCH -> "Outside the typical band for the current conditions. One reading is not a fault; watch whether it persists."
                Level.LOW_ALERT, Level.HIGH_ALERT -> "Well outside what a healthy vehicle usually shows in these conditions."
                else -> "This parameter is shown for reference; it has no single healthy value."
            }
        }
    }

    private fun advice(pid: Int, level: Level, ctx: VehicleContext): String? {
        if (level != Level.LOW_WATCH && level != Level.HIGH_WATCH && !level.isAlert) return null
        return when (pid) {
            0x05 -> "Check coolant level (engine cold), the radiator fan operation and for leaks. Do not open a hot radiator cap."
            0x06, 0x07, 0x08, 0x09 -> if (level == Level.HIGH_WATCH || level == Level.HIGH_ALERT) {
                "Lean: check for vacuum leaks (hoses, intake gasket, PCV), clean the MAF sensor and check fuel pressure. If lean only at idle, a vacuum leak is most likely."
            } else {
                "Rich: check for leaking injectors, a stuck-open purge valve, high fuel pressure or a contaminated oxygen sensor."
            }
            0x0C -> if (level == Level.LOW_ALERT) "Idle this low risks stalling: check for a dirty throttle body or idle control fault." else "Switch off A/C and lights and recheck. If idle stays high, check for vacuum leaks or a throttle-body relearn."
            0x0B -> "Weak vacuum at idle points to a vacuum leak, valve-timing problem or a MAP sensor fault."
            0x42 -> if (ctx.engineRunning) "Have the alternator and battery tested; check the drive belt and battery terminals." else "Charge the battery or test it; a battery below 12.2 V at rest is losing capacity."
            0x0F -> "Let the car move to clear heat soak. If it stays high while moving, check the IAT sensor and intake routing."
            0x2F -> "Refuel soon."
            0x21, 0x4D -> "Read the stored codes in Diagnostics and get the fault looked at."
            0x3C, 0x3D -> "Look for misfire or a rich mixture: overheating destroys the catalyst."
            0x5C -> "Ease off and check oil level and grade."
            0x44 -> "Combine with fuel trims to see whether the ECU is correcting a lean or rich condition."
            in DownstreamO2 -> "A downstream sensor that copies the upstream one can mean the catalyst has lost efficiency."
            0x04 -> "High idle load: check for heavy electrical/A/C load or a dragging accessory."
            0x33 -> "An implausible baro reading usually means a sensor fault."
            else -> null
        }
    }
}
