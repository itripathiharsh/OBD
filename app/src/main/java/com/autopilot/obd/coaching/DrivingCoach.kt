package com.autopilot.obd.coaching

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.Sample
import com.autopilot.obd.vehicle.specs.Transmission
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import kotlin.math.max
import kotlin.math.roundToInt

/** What a tip is about; the voice can be set to speak only some kinds. */
enum class CoachCategory(val label: String) { ENGINE("Engine care"), GEARS("Gears and clutch"), ECO("Fuel saving"), SAFETY("Safety") }

/**
 * [eco]: counts towards the eco score. Safety-only events (a sharp bend) go to the safety score instead.
 */
enum class CoachEventType(val title: String, val penalty: Int, val category: CoachCategory, val positive: Boolean = false, val eco: Boolean = true) {
    COLD_REVS("Revving a cold engine", 5, CoachCategory.ENGINE),
    LUGGING("Engine lugging", 3, CoachCategory.GEARS),
    OVER_REV("High revs", 3, CoachCategory.GEARS),
    TURBO_COLD("Hard on a cold turbo", 5, CoachCategory.ENGINE),
    TURBO_COOLDOWN("Let the turbo cool", 0, CoachCategory.ENGINE),
    THROTTLE_SPIKE("Sudden throttle", 2, CoachCategory.ECO),
    HARSH_BRAKE("Harsh braking", 4, CoachCategory.SAFETY),
    IDLE_WASTE("Long idle", 2, CoachCategory.ECO),
    COASTING("Fuel-cut coasting", 0, CoachCategory.ECO, positive = true),
    EARLY_SHIFT("Changed up too early", 2, CoachCategory.GEARS),
    LATE_SHIFT("Changed up late", 1, CoachCategory.GEARS),
    RISKY_DOWNSHIFT("Risky change down", 4, CoachCategory.GEARS),
    SHIFT_UP("Shift up", 0, CoachCategory.GEARS),
    CLUTCH_RIDING("Riding the clutch", 3, CoachCategory.GEARS),
    NEUTRAL_COASTING("Rolling in neutral", 2, CoachCategory.GEARS),
    SHARP_TURN("Sharp cornering", 4, CoachCategory.SAFETY, eco = false),
}

data class CoachEvent(
    val type: CoachEventType,
    val atMs: Long,
    val message: String,
    /** Short phrase suitable for text-to-speech. */
    val spoken: String,
)

data class CoachState(
    val events: List<CoachEvent> = emptyList(),
    val counts: Map<CoachEventType, Int> = emptyMap(),
    val ecoScore: Int = 100,
    val idleSeconds: Long = 0,
    /** Fuel burned while idling longer than the threshold (L, or kg for CNG). */
    val idleWaste: Double = 0.0,
    val coastingSeconds: Long = 0,
    /** Fuel the hard stops threw away as heat in the brakes (estimate). */
    val brakingWaste: Double = 0.0,
    val live: String? = null,
    val skills: SkillLive = SkillLive(),
    /** Skills measured so far on this trip (without the timeline). */
    val skillSummary: SkillSummary = SkillSummary(),
)

/**
 * Real-time driving coach calibrated to the car's own specs (redline, torque band, aspiration,
 * gearbox). Pure: time comes from the samples, so tests and replays behave exactly like live use.
 *
 * Every rule needs its condition to hold for a short time (hysteresis) and then stays quiet for a
 * cooldown, so one moment of driving produces one message, not a stream.
 */
class DrivingCoach(private var specs: VehicleSpecs = VehicleSpecs()) {

    private var rpm: Double? = null
    private var speed: Double? = null
    private var throttle: Double? = null
    private var load: Double? = null
    private var coolant: Double? = null
    private var fuelPerHour: Double? = null
    private var hasPedal = false
    /** PID 03: 2 = closed loop (fuel flowing), 4 = open loop for load or fuel cut. */
    private var fuelStatus: Int? = null
    /** Last speed reading whose braking energy was already counted. */
    private var brakedUntil: Pair<Long, Double>? = null

    /** Lowest throttle reading seen: the closed-throttle position (PID 11 rarely reads 0%). */
    private var closedThrottle: Double? = null
    private val throttleHistory = ArrayDeque<Pair<Long, Double>>()
    private val speedHistory = ArrayDeque<Pair<Long, Double>>()

    private val heldSince = HashMap<CoachEventType, Long>()
    private val lastFired = HashMap<CoachEventType, Long>()
    private val counts = HashMap<CoachEventType, Int>()
    private val events = ArrayDeque<CoachEvent>()

    private var idleStart: Long? = null
    private var idleMsTotal = 0L
    private var idleWaste = 0.0
    private var coastingMs = 0L
    private var brakingWaste = 0.0
    private var lastTs = 0L
    private var hardDrivingUntil = 0L
    private var cooldownReminded = false
    private var live: String? = null

    var listener: ((CoachEvent) -> Unit)? = null

    /** Gears, shifting, smoothness, anticipation, cornering and hills. */
    val skills = SkillCoach(::fire)

    fun configure(specs: VehicleSpecs) {
        this.specs = specs
        skills.guide = ShiftGuide.of(specs)
        skills.manual = specs.transmission == Transmission.MANUAL
    }

    /** Gears learned for this car. CVTs and electric cars have none to find. */
    fun setGears(profile: GearProfile) {
        skills.profile = if (specs.transmission == Transmission.CVT || specs.fuel == FuelKind.ELECTRIC) GearProfile(emptyList()) else profile
    }

    fun onYaw(atMs: Long, yawRad: Double, steady: Boolean) = skills.onYaw(atMs, yawRad, steady)
    fun onAltitude(atMs: Long, metres: Double) = skills.onAltitude(atMs, metres)
    /** Skills of the trip so far, with every gear change and tip on one timeline. */
    fun skillSummary(): SkillSummary = skills.summary().let { it.copy(timeline = (it.timeline + tripMarks).sortedBy { m -> m.atMs }) }

    /** Every tip of the trip with its time, for the trip timeline. The log above keeps only the last 50. */
    private val tripMarks = ArrayList<TimelineMark>()

    fun reset() {
        rpm = null; speed = null; throttle = null; load = null; coolant = null; fuelPerHour = null
        hasPedal = false; fuelStatus = null; brakedUntil = null
        closedThrottle = null; throttleHistory.clear(); speedHistory.clear()
        heldSince.clear(); lastFired.clear(); counts.clear(); events.clear()
        idleStart = null; idleMsTotal = 0; idleWaste = 0.0; coastingMs = 0; brakingWaste = 0.0
        lastTs = 0; hardDrivingUntil = 0; cooldownReminded = false; live = null
        skills.reset()
        tripMarks.clear()
    }

    fun onFuelRate(perHour: Double?) { fuelPerHour = perHour }

    fun onSample(s: Sample) {
        when (s.pid) {
            0x0C -> { rpm = s.value; skills.onRpm(s.timestampMs, s.value) }
            0x0D -> { onSpeed(s); speed = s.value; skills.onSpeed(s.timestampMs, s.value) }
            // The pedal shows what the driver does. The throttle plate stands in for it only on cars
            // without a pedal sensor, and not on diesels, whose plate stays open.
            0x49 -> { if (!hasPedal) { hasPedal = true; closedThrottle = null; throttleHistory.clear() }; onThrottle(s) }
            0x11 -> if (!hasPedal && specs.fuel != FuelKind.DIESEL) onThrottle(s)
            0x03 -> fuelStatus = s.value.toInt()
            0x04 -> { load = s.value; skills.onLoad(s.value) }
            0x05 -> coolant = s.value
            else -> return
        }
        if (s.pid == 0x0C || s.pid == 0x0D) evaluate(s.timestampMs)
    }

    fun state(): CoachState = CoachState(
        events = events.toList().asReversed(),
        counts = counts.toMap(),
        ecoScore = ecoScore(),
        idleSeconds = idleMsTotal / 1000,
        idleWaste = idleWaste,
        coastingSeconds = coastingMs / 1000,
        brakingWaste = brakingWaste,
        live = live,
        skills = skills.live(),
        skillSummary = skills.summary(timeline = false),
    )

    // ------------------------------------------------------------------ inputs

    /** Pedal position as % of travel above the closed-throttle reading. */
    private fun pedal(): Double? {
        val t = throttle ?: return null
        val closed = closedThrottle ?: return null
        return ((t - closed) / (100.0 - closed).coerceAtLeast(20.0) * 100.0).coerceIn(0.0, 100.0)
    }

    private fun onThrottle(s: Sample) {
        throttle = s.value
        closedThrottle = minOf(closedThrottle ?: s.value, s.value)
        val p = pedal() ?: return
        skills.onPedal(s.timestampMs, p)
        throttleHistory.addLast(s.timestampMs to p)
        while (throttleHistory.isNotEmpty() && s.timestampMs - throttleHistory.first().first > 1_000) throttleHistory.removeFirst()
        // Spec: > 25 %/s. Measured as a rise of 25 points within one second, ending above 40% pedal,
        // so feathering the pedal does not count, but stabbing it does.
        val minRecent = throttleHistory.minOf { it.second }
        if (p - minRecent > 25 && p > 40 && (speed ?: 0.0) > 3) {
            fire(CoachEventType.THROTTLE_SPIKE, s.timestampMs, 15_000,
                "Accelerator jumped ${(p - minRecent).roundToInt()}% in under a second. Smooth inputs save fuel in town.",
                "Ease onto the throttle")
        }
    }

    private fun onSpeed(s: Sample) {
        speedHistory.addLast(s.timestampMs to s.value)
        while (speedHistory.size > 1 && s.timestampMs - speedHistory.first().first > 3_000) speedHistory.removeFirst()
        // Deceleration over about one second: PID 0D has 1 km/h resolution, so shorter spans are noise.
        val prev = speedHistory.lastOrNull { s.timestampMs - it.first in 900..2_500 } ?: return
        val dt = (s.timestampMs - prev.first) / 1000.0
        val accel = (s.value - prev.second) / 3.6 / dt
        // No road car brakes harder than ~1.2 g; anything beyond is a dropped or stale sample.
        if (accel < -MAX_PLAUSIBLE_DECEL) return
        if (accel <= HARSH_BRAKE_MS2 && prev.second > 20) {
            // Kinetic energy thrown away as brake heat, converted to the fuel it took to build it.
            val m = specs.effectiveMassKg
            // The one-second windows overlap, so each part of the stop is counted from where the last ended.
            val from = brakedUntil?.takeIf { it.first > prev.first } ?: prev
            brakedUntil = s.timestampMs to s.value
            val v1 = maxOf(from.second, s.value) / 3.6
            val v2 = s.value / 3.6
            val joules = 0.5 * m * (v1 * v1 - v2 * v2)
            brakingWaste += joules / (ENGINE_EFFICIENCY * energyPerUnitJ())
            fire(CoachEventType.HARSH_BRAKE, s.timestampMs, HARSH_COOLDOWN_MS,
                "Hard stop at %.1f m/s². Looking further ahead lets you lift off early and coast.".format(-accel),
                "Brake earlier and smoother")
        }
    }

    private fun energyPerUnitJ(): Double = when (specs.fuel) {
        FuelKind.DIESEL -> 35.8e6
        FuelKind.CNG -> 47.0e6
        FuelKind.LPG -> 25.0e6
        else -> 32.0e6
    }

    // ------------------------------------------------------------------ rules

    private fun evaluate(now: Long) {
        val r = rpm ?: return
        val v = speed
        val dtMs = if (lastTs == 0L) 0L else (now - lastTs).coerceIn(0, 2_000)
        lastTs = now
        val running = r > 400
        val redline = specs.effectiveRedline.toDouble()
        val p = pedal()
        val c = coolant
        live = null

        // Turbo cool-down: after hard driving, remind once when the car stops.
        val hard = (load ?: 0.0) > 70 || r > 0.55 * redline
        if (running && hard && (v ?: 0.0) > 10) { hardDrivingUntil = now + 120_000; cooldownReminded = false }

        if (!running) {
            if (specs.aspiration.forced && now < hardDrivingUntil && idleStart != null && now - idleStart!! < 30_000 && !cooldownReminded) {
                cooldownReminded = true
                fire(CoachEventType.TURBO_COOLDOWN, now, 0,
                    "Engine switched off within 30 s of hard driving. Idling 30–60 s first lets oil cool the turbo bearings.",
                    "Next time idle thirty seconds before switching off")
            }
            idleStart = null
            heldSince.clear()
            return
        }

        // Cold engine.
        if (c != null && c < 70) {
            val coldLimit = 0.45 * redline
            val cond = r > coldLimit || (p != null && p > 50)
            if (held(CoachEventType.COLD_REVS, cond, now, 1_500)) {
                if (specs.aspiration.forced) {
                    fire(CoachEventType.TURBO_COLD, now, 60_000,
                        "Coolant only ${c.roundToInt()} °C: the turbo's oil is still thick. Keep below ${coldLimit.roundToInt()} rpm until warm.",
                        "Turbo is cold, go easy")
                } else {
                    fire(CoachEventType.COLD_REVS, now, 60_000,
                        "Coolant only ${c.roundToInt()} °C. Revs above ${coldLimit.roundToInt()} rpm or heavy throttle wear a cold engine fastest.",
                        "Engine is cold, keep revs low")
                }
            }
            if (cond) live = "Engine cold (${c.roundToInt()} °C): keep under ${coldLimit.roundToInt()} rpm"
        }

        // Lugging: high load below the torque band. Not judged on automatics (the gearbox picks the gear).
        val manualish = specs.transmission == Transmission.MANUAL || specs.transmission == Transmission.AMT || specs.transmission == Transmission.UNKNOWN
        val lugRpm = specs.luggingRpm.toDouble()
        val lugging = manualish && (load ?: 0.0) > 75 && r < lugRpm && r > 600 && (v ?: 0.0) > 15
        val down = if (lugging) skills.downshiftTarget() else null
        if (held(CoachEventType.LUGGING, lugging, now, 2_000)) {
            fire(CoachEventType.LUGGING, now, 30_000,
                "Heavy load at ${r.roundToInt()} rpm, below this engine's ${lugRpm.roundToInt()} rpm comfort zone. " +
                    (down?.let { "Shift down to ${SkillCoach.ordinal(it)}." } ?: "Shift down a gear."),
                down?.let { "Shift down to ${SkillCoach.spokenOrdinal(it)}" } ?: "Shift down")
        }
        if (lugging) live = down?.let { "Shift down to ${SkillCoach.ordinal(it)}: engine labouring" } ?: "Shift down: engine labouring"

        // Over-rev: above 65% of redline for a sustained period.
        val overRev = specs.fuel != FuelKind.ELECTRIC && r > 0.65 * redline
        if (held(CoachEventType.OVER_REV, overRev, now, 3_000)) {
            fire(CoachEventType.OVER_REV, now, 30_000,
                "Held ${r.roundToInt()} rpm (redline ${redline.roundToInt()}). Shifting up earlier saves fuel and wear.",
                "Shift up")
        }
        if (overRev && live == null) live = "Shift up"
        if (live == null) live = skills.live().hint

        // Fuel-cut coasting (positive): rolling in gear with the pedal released.
        if (v != null && v > 20 && p != null && p < 2 && r > 1_200 && (fuelStatus == null || fuelStatus == 4)) coastingMs += dtMs

        // Idle.
        if (v != null && v < 1 && r > 500) {
            val start = idleStart ?: now.also { idleStart = it }
            val idleFor = now - start
            idleMsTotal += dtMs
            if (idleFor > IDLE_LIMIT_MS) {
                val rate = fuelPerHour?.takeIf { it > 0 } ?: idleRateEstimate()
                idleWaste += rate * dtMs / 3_600_000.0
                fire(CoachEventType.IDLE_WASTE, now, 300_000,
                    "Idling for over ${IDLE_LIMIT_MS / 1000} s burns about %.2f %s per hour for nothing. Switch off if waiting longer than a minute.".format(rate, specs.fuelUnit),
                    "Long idle, consider switching off")
                live = live ?: "Idling ${idleFor / 1000} s"
            }
        } else if (v != null && v >= 1) {
            idleStart = null
        }
    }

    /** Typical warm idle consumption: about 0.5 L/h per litre of displacement. */
    private fun idleRateEstimate(): Double {
        val litres = (specs.displacementCc ?: 1200) / 1000.0
        return max(0.4, 0.5 * litres) * if (specs.fuel == FuelKind.CNG) 0.75 else 1.0
    }

    private fun held(type: CoachEventType, condition: Boolean, now: Long, holdMs: Long): Boolean {
        if (!condition) { heldSince.remove(type); return false }
        val since = heldSince.getOrPut(type) { now }
        return now - since >= holdMs
    }

    private fun fire(type: CoachEventType, now: Long, cooldownMs: Long, message: String, spoken: String): Boolean {
        val last = lastFired[type]
        if (last != null && now - last < cooldownMs) return false
        lastFired[type] = now
        counts[type] = (counts[type] ?: 0) + 1
        val event = CoachEvent(type, now, message, spoken)
        events.addLast(event)
        while (events.size > 50) events.removeFirst()
        if (tripMarks.size < 300) tripMarks += TimelineMark(now, type.title, "E:" + type.name)
        listener?.invoke(event)
        return true
    }

    private fun ecoScore(): Int = CoachScoring.breakdown(counts, idleWaste, coastingMs / 1000, specs.fuelUnit).total

    companion object {
        const val IDLE_LIMIT_MS = 45_000L
        const val ENGINE_EFFICIENCY = 0.25
        const val MAX_PLAUSIBLE_DECEL = 12.0
        /** One definition of a hard stop for the coach, the trip card and the analysis screens. */
        const val HARSH_BRAKE_MS2 = -3.5
        const val HARSH_COOLDOWN_MS = 8_000L
    }
}
