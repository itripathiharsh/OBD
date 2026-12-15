package com.autopilot.obd.coaching

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How a gear change went. */
enum class ShiftVerdict(val label: String) {
    GOOD("Good"),
    EARLY("Too early"),
    LATE("Late"),
    /** Hard acceleration or a climb: high revs were wanted, so the change is not judged. */
    POWER("Under power"),
    DOWN("Change down"),
    RISKY_DOWN("Risky change down"),
}

data class ShiftEvent(
    val atMs: Long,
    val from: Int,
    val to: Int,
    val rpmBefore: Int,
    val rpmAfter: Int,
    val kmh: Int,
    val verdict: ShiftVerdict,
    /** For a change down: how closely engine speed matched the new gear when the clutch came up (0-1). */
    val revMatch: Double? = null,
)

/** What the skills part of the coach shows while driving. */
data class SkillLive(
    val gear: Int? = null,
    val gearCount: Int = 0,
    /** "Neutral or clutch", "Stopped", etc. when no gear is engaged. */
    val gearNote: String? = null,
    /** Advice such as "Shift up to 4th", if any applies right now. */
    val hint: String? = null,
    val lastShift: ShiftEvent? = null,
    val lateralG: Double? = null,
    val gradientPct: Double? = null,
    /** The phone's motion sensors are delivering and steady. */
    val phoneSteady: Boolean = false,
)

/**
 * Advanced driving analysis on top of [DrivingCoach]: gear detection, shift timing, clutch use, throttle
 * smoothness, anticipation before braking, and (with the phone's sensors) cornering and hills.
 *
 * Pure: every decision uses sample timestamps, so tests and replays behave like live driving.
 * Events go out through [fire], which [DrivingCoach] owns, so cool-downs, the log and voice are shared.
 */
class SkillCoach(
    /** Raises a coach event; returns false if its cool-down held it back. */
    private val fire: (type: CoachEventType, now: Long, cooldownMs: Long, message: String, spoken: String) -> Boolean,
) {
    // Configuration
    var profile: GearProfile = GearProfile(emptyList())
    var guide: ShiftGuide = ShiftGuide(1_300, 1_500, 2_000, 3_000, 6_500)
    /** Shift judging and gear advice only make sense when the driver chooses the gear. */
    var manual: Boolean = false
    /** Speed and rpm are read often enough to time shifts. */
    var shiftTiming: Boolean = true
    /** Fast enough to catch the engine between gears, which rev-matching needs. */
    var revMatching: Boolean = true

    // Latest inputs
    private var rpm: Double? = null; private var rpmMs = 0L
    private var kmh: Double? = null; private var kmhMs = 0L
    private var pedal: Double? = null
    private var load: Double? = null
    private var accel = 0.0
    private var lastSpeed: Pair<Long, Double>? = null

    // Gear state
    private var gear: Int? = null
    private var candidate: Int? = null
    private var inGearAt: Reading? = null
    private var gapReading: Reading? = null
    private var leftGearMs = 0L
    private var slipSince: Long? = null
    private var neutralSince: Long? = null
    private var hintSince: Long? = null
    private var idleRpm = 850.0
    private var hint: String? = null
    private var lastShift: ShiftEvent? = null

    private data class Reading(val ms: Long, val rpm: Double, val kmh: Double, val pedal: Double?)

    // Totals for the trip
    private val shifts = ArrayDeque<ShiftEvent>()
    private val counts = HashMap<ShiftVerdict, Int>()
    private var revMatchTotal = 0
    private var revMatchGood = 0
    private val gearMs = LongArray(GearLearner.MAX_GEARS)
    private var clutchSlipMs = 0L
    private var neutralMs = 0L
    private var movingPedalMs = 0L
    private var gentlePedalMs = 0L
    private var lastPedal: Pair<Long, Double>? = null
    private var liftOffMs: Long? = null
    private var slowdown: Slowdown? = null
    private var anticipationGood = 0
    private var anticipationTotal = 0

    private class Slowdown(val startMs: Long, val startKmh: Double, var firmAtMs: Long? = null, var minKmh: Double)

    // Phone motion
    private var lateral = 0.0
    private var lateralSince: Long? = null
    private var maxLateral = 0.0
    private var sharpTurns = 0
    private var phoneMs = 0L
    private var phoneSteady = false
    private var distanceKm = 0.0
    private val altitudes = ArrayDeque<Pair<Double, Double>>()
    private var altitudeRef: Double? = null
    private var climb = 0.0
    private var hasAltitude = false
    private var gradient: Double? = null

    fun reset() {
        rpm = null; kmh = null; pedal = null; load = null; accel = 0.0; lastSpeed = null
        gear = null; candidate = null; inGearAt = null; gapReading = null; leftGearMs = 0
        slipSince = null; neutralSince = null; hintSince = null; hint = null; lastShift = null
        shifts.clear(); counts.clear(); revMatchTotal = 0; revMatchGood = 0; gearMs.fill(0)
        clutchSlipMs = 0; neutralMs = 0; movingPedalMs = 0; gentlePedalMs = 0; lastPedal = null
        liftOffMs = null; slowdown = null; anticipationGood = 0; anticipationTotal = 0
        lateral = 0.0; lateralSince = null; maxLateral = 0.0; sharpTurns = 0; phoneMs = 0; phoneSteady = false
        distanceKm = 0.0; altitudes.clear(); altitudeRef = null; climb = 0.0; hasAltitude = false; gradient = null
    }

    // ------------------------------------------------------------------ inputs

    /** Rpm is paired when the next speed arrives (speed is the coarser reading), so each moment counts once. */
    fun onRpm(ms: Long, value: Double) { rpm = value; rpmMs = ms }

    fun onSpeed(ms: Long, value: Double) {
        val previous = lastSpeed?.second
        lastSpeed?.let { (t, v) ->
            val dt = (ms - t) / 1000.0
            if (dt in 0.2..3.0) {
                accel = accel * 0.4 + ((value - v) / 3.6 / dt) * 0.6
                distanceKm += (value + v) / 2 * dt / 3600.0
            }
        }
        lastSpeed = ms to value
        kmh = value; kmhMs = ms
        trackSlowdown(ms, value, previous ?: value)
        pair(ms)
    }

    fun onPedal(ms: Long, value: Double) {
        val prev = lastPedal
        if (prev != null && (kmh ?: 0.0) > 5) {
            val dt = ms - prev.first
            if (dt in 100..1_500) {
                movingPedalMs += dt
                if (abs(value - prev.second) / (dt / 1000.0) <= GENTLE_PEDAL_RATE) gentlePedalMs += dt
            }
        }
        if (value <= 3 && (prev?.second ?: 0.0) > 5) liftOffMs = ms
        if (value > 5) liftOffMs = null
        lastPedal = ms to value
        pedal = value
    }

    fun onLoad(value: Double) { load = value }

    /**
     * Yaw rate of the car (rad/s, about the vertical axis, from the phone's gyroscope). Sideways
     * acceleration in a bend is yaw rate × speed, so this works whichever way the phone is mounted.
     */
    fun onYaw(ms: Long, yawRad: Double, steady: Boolean) {
        phoneSteady = steady
        val v = (kmh ?: 0.0) / 3.6
        if (!steady || ms - kmhMs > 3_000) { lateralSince = null; lateral = 0.0; return }
        phoneMs = ms
        lateral = abs(yawRad) * v
        if (v * 3.6 < 15) { lateralSince = null; return }
        maxLateral = maxOf(maxLateral, lateral)
        if (lateral >= SHARP_TURN_MS2) {
            val since = lateralSince ?: ms.also { lateralSince = it }
            if (ms - since >= 600) {
                val radius = v / abs(yawRad).coerceAtLeast(0.01)
                val comfortable = sqrt(COMFORT_LATERAL_MS2 * radius) * 3.6
                val fired = fire(CoachEventType.SHARP_TURN, ms, 15_000,
                    "Took a bend at ${(v * 3.6).roundToInt()} km/h, pulling %.2f g sideways. About ${comfortable.roundToInt()} km/h would be comfortable for that bend. Slow down before turning, not in the turn.".format(java.util.Locale.US, lateral / G),
                    "Slow down for bends")
                if (fired) sharpTurns++
                // One bend, one event: stay quiet until the car straightens up again.
                lateralSince = Long.MAX_VALUE / 2
            }
        } else {
            lateralSince = null
        }
    }

    /** Altitude from the phone's air-pressure sensor, metres. Only changes matter, so weather drift is harmless. */
    fun onAltitude(ms: Long, metres: Double) {
        hasAltitude = true
        altitudes.addLast(distanceKm to metres)
        while (altitudes.size > 2 && distanceKm - altitudes.first().first > GRADIENT_WINDOW_KM) altitudes.removeFirst()
        val first = altitudes.first()
        val span = distanceKm - first.first
        gradient = if (span >= GRADIENT_WINDOW_KM * 0.8) ((metres - first.second) / (span * 1000) * 100).takeIf { abs(it) < 25 } else null
        val ref = altitudeRef
        if (ref == null) altitudeRef = metres
        else if (metres - ref > 1.0) { climb += metres - ref; altitudeRef = metres }
        else if (ref - metres > 1.0) altitudeRef = metres
    }

    // ------------------------------------------------------------------ gears

    private fun pair(ms: Long) {
        val r = rpm ?: return
        val v = kmh ?: return
        // Speed and rpm are separate requests; use them together only if read close in time.
        if (abs(rpmMs - kmhMs) > PAIR_WINDOW_MS) return
        if (v < 1 && r > 400) idleRpm = idleRpm * 0.95 + r * 0.05
        val g = profile.gearOf(v, r)
        val reading = Reading(ms, r, v, pedal)
        val dt = (ms - (inGearAt?.ms ?: gapReading?.ms ?: ms)).coerceIn(0, 2_000)
        if (g != null) {
            if (g == candidate || g == gear) {
                onInGear(g, reading)
                gearMs[g - 1] += dt
            } else {
                candidate = g
            }
            slipSince = null; neutralSince = null
        } else {
            candidate = null
            if (gear != null && inGearAt != null) {
                if (leftGearMs == 0L) leftGearMs = inGearAt!!.ms
                gapReading = reading
            }
            judgeBetween(reading)
        }
        if (manual && shiftTiming) adviseUp(reading) else hint = null
    }

    private fun onInGear(g: Int, r: Reading) {
        candidate = g
        val prev = gear
        val last = inGearAt
        if (prev != null && prev != g && last != null) {
            val gapMs = r.ms - last.ms
            // A change is a few seconds at most, and only counts while moving.
            if (gapMs <= 4_000 && r.kmh >= 8 && shiftTiming) onShift(prev, g, last, r)
        }
        gear = g
        inGearAt = r
        gapReading = null
        leftGearMs = 0
    }

    private fun onShift(from: Int, to: Int, before: Reading, after: Reading) {
        val climbing = (gradient ?: 0.0) >= 4
        val verdict: ShiftVerdict
        var revMatch: Double? = null
        var message: String? = null
        if (to > from) {
            val target = upshiftTarget(from, to)
            val hard = (before.pedal ?: 0.0) >= 70 || climbing
            val pulling = (after.pedal?.let { it >= 15 } ?: ((load ?: 0.0) >= 50))
            verdict = when {
                after.rpm < guide.minPullRpm - 100 && pulling -> ShiftVerdict.EARLY
                hard -> ShiftVerdict.POWER
                before.rpm > guide.upshiftHigh + 250 -> ShiftVerdict.LATE
                else -> ShiftVerdict.GOOD
            }
            val at = profile.kmhAt(from, target.toDouble())?.roundToInt()
            message = when (verdict) {
                ShiftVerdict.EARLY -> "Changed up to ${ordinal(to)} at ${before.rpm.roundToInt()} rpm; the engine dropped to ${after.rpm.roundToInt()} rpm, below the ${guide.minPullRpm} rpm it needs to pull. Hold ${ordinal(from)} to about $target rpm${at?.let { " ($it km/h)" } ?: ""}."
                ShiftVerdict.LATE -> "Held ${ordinal(from)} to ${before.rpm.roundToInt()} rpm. Changing up at about $target rpm${at?.let { " ($it km/h)" } ?: ""} uses less fuel for the same pace."
                else -> null
            }
        } else {
            val tooHigh = after.rpm > guide.redline * 0.8
            verdict = if (tooHigh) ShiftVerdict.RISKY_DOWN else ShiftVerdict.DOWN
            if (tooHigh) message = "Changed down to ${ordinal(to)} at ${after.kmh.roundToInt()} km/h, which spun the engine to ${after.rpm.roundToInt()} rpm (redline ${guide.redline}). Slow down more before changing down."
            val gap = gapReading
            if (revMatching && gap != null && after.ms - gap.ms <= 900) {
                val target = profile.rpmIn(to, after.kmh)
                if (target != null && target > 0) {
                    revMatch = (1 - abs(gap.rpm - target) / target).coerceIn(0.0, 1.0)
                    revMatchTotal++
                    if (revMatch >= REV_MATCH_GOOD) revMatchGood++
                }
            }
        }
        val event = ShiftEvent(after.ms, from, to, before.rpm.roundToInt(), after.rpm.roundToInt(), after.kmh.roundToInt(), verdict, revMatch)
        lastShift = event
        counts[verdict] = (counts[verdict] ?: 0) + 1
        shifts.addLast(event)
        while (shifts.size > MAX_SHIFTS) shifts.removeFirst()
        if (manual && message != null) {
            when (verdict) {
                ShiftVerdict.EARLY -> fire(CoachEventType.EARLY_SHIFT, after.ms, 60_000, message, "Changed up too early")
                ShiftVerdict.LATE -> fire(CoachEventType.LATE_SHIFT, after.ms, 60_000, message, "Change up earlier")
                ShiftVerdict.RISKY_DOWN -> fire(CoachEventType.RISKY_DOWNSHIFT, after.ms, 30_000, message, "Careful, revs too high")
                else -> {}
            }
        }
    }

    /** Best rpm for a change from [from] to [to]; for a skipped gear the step is larger. */
    private fun upshiftTarget(from: Int, to: Int): Int {
        val a = profile.gears.getOrNull(from - 1)?.kmhPer1000 ?: return guide.upshiftLow
        val b = profile.gears.getOrNull(to - 1)?.kmhPer1000 ?: return guide.upshiftLow
        return (guide.minPullRpm * b / a).roundToInt().coerceIn(guide.upshiftLow, guide.upshiftHigh)
    }

    /** Readings that match no gear while moving: a shift, the clutch, or neutral. */
    private fun judgeBetween(r: Reading) {
        val g = gear
        val moving = r.kmh >= 15
        // Neutral or clutch held down: the engine falls to idle while the car rolls on.
        if (r.kmh >= 20 && r.rpm < idleRpm + 300) {
            val since = neutralSince ?: r.ms.also { neutralSince = it }
            if (r.ms - since >= 4_000) {
                neutralMs += (r.ms - (lastNeutralMs ?: since)).coerceIn(0, 2_000)
                if (manual) fire(CoachEventType.NEUTRAL_COASTING, r.ms, 120_000,
                    "Rolling at ${r.kmh.roundToInt()} km/h with the engine at idle: in neutral or with the clutch held down. That burns idle fuel and gives no engine braking. Left in gear with the pedal up, the engine uses no fuel at all.",
                    "Stay in gear when slowing")
            }
            lastNeutralMs = r.ms
            slipSince = null
            return
        }
        neutralSince = null; lastNeutralMs = null
        // Clutch slip: engine faster than the gear explains while the driver is on the pedal.
        val expected = g?.let { profile.rpmIn(it, r.kmh) }
        val slipping = moving && expected != null && r.rpm > expected * 1.08 && (r.pedal ?: 20.0) >= 5
        if (slipping) {
            val since = slipSince ?: r.ms.also { slipSince = it }
            val held = r.ms - since
            if (held >= CLUTCH_SLIP_MS) {
                clutchSlipMs += (r.ms - (lastSlipMs ?: since)).coerceIn(0, 2_000)
                if (manual) fire(CoachEventType.CLUTCH_RIDING, r.ms, 90_000,
                    "Engine at ${r.rpm.roundToInt()} rpm while ${ordinal(g)} gear needs only ${expected.roundToInt()} rpm at ${r.kmh.roundToInt()} km/h: the clutch is slipping. Lift your foot fully off the clutch. If you were not touching it, the clutch may be worn; have it checked.",
                    "Foot off the clutch")
            }
            lastSlipMs = r.ms
        } else {
            slipSince = null; lastSlipMs = null
        }
    }

    private var lastNeutralMs: Long? = null
    private var lastSlipMs: Long? = null

    /** "Shift up to Nth" when the engine is revving more than the pace needs. */
    private fun adviseUp(r: Reading) {
        val g = gear
        val p = r.pedal
        if (g == null || g >= profile.count || p == null || inGearAt?.ms != r.ms) { hintSince = null; hint = null; return }
        val target = upshiftTarget(g, g + 1)
        val nextRpm = profile.rpmIn(g + 1, r.kmh) ?: return
        val cruising = p < 35 && abs(accel) < 0.6 && (load ?: 0.0) < 65 && (gradient ?: 0.0) < 4
        if (cruising && r.rpm > target + 250 && nextRpm >= guide.minPullRpm + 150) {
            val since = hintSince ?: r.ms.also { hintSince = it }
            hint = "Shift up to ${ordinal(g + 1)}"
            if (r.ms - since >= 4_000) fire(CoachEventType.SHIFT_UP, r.ms, 45_000,
                "Cruising at ${r.kmh.roundToInt()} km/h in ${ordinal(g)} at ${r.rpm.roundToInt()} rpm. ${ordinal(g + 1).replaceFirstChar { it.uppercase() }} would turn the engine at ${nextRpm.roundToInt()} rpm, still above the ${guide.minPullRpm} rpm it needs, and use less fuel.",
                "Shift up to ${spokenOrdinal(g + 1)}")
        } else {
            hintSince = null; hint = null
        }
    }

    /** Gear to change down to when the engine is labouring, or null if none would help. */
    fun downshiftTarget(): Int? {
        val g = gear ?: return null
        val v = kmh ?: return null
        val floor = guide.luggingRpm + 200
        return (g - 1 downTo 1).firstOrNull { (profile.rpmIn(it, v) ?: 0.0) >= floor && (profile.rpmIn(it, v) ?: 0.0) < guide.redline * 0.7 }
    }

    // ------------------------------------------------------------------ anticipation

    /**
     * A slow-down from speed shows whether the driver saw it coming. Good: the pedal came up early and the
     * car slowed mostly on engine braking, or firm braking came at least [ANTICIPATION_LEAD_MS] after lifting off.
     */
    private fun trackSlowdown(ms: Long, v: Double, previous: Double) {
        // Without a pedal reading there is no way to tell when the driver lifted off.
        if (lastPedal == null) return
        val s = slowdown
        if (s == null) {
            if (accel <= -0.8 && previous >= 25) slowdown = Slowdown(ms, previous, minKmh = v)
            return
        }
        s.minKmh = minOf(s.minKmh, v)
        if (accel <= -FIRM_BRAKE_MS2 && s.firmAtMs == null) s.firmAtMs = ms
        val over = accel > -0.3 || v < 3
        if (!over) return
        slowdown = null
        if (s.startKmh - s.minKmh < 15) return
        anticipationTotal++
        val firm = s.firmAtMs
        val lift = liftOffMs
        val good = firm == null || (lift != null && firm - lift >= ANTICIPATION_LEAD_MS)
        if (good) anticipationGood++
    }

    // ------------------------------------------------------------------ outputs

    fun live(): SkillLive = SkillLive(
        gear = gear?.takeIf { inGearAt?.let { (kmhMs - it.ms) < 2_500 } == true },
        gearCount = profile.count,
        gearNote = when {
            !profile.usable -> null
            (kmh ?: 0.0) < 3 -> "Stopped"
            gear == null || inGearAt?.let { (kmhMs - it.ms) >= 2_500 } != false -> "Clutch or neutral"
            else -> null
        },
        hint = hint,
        lastShift = lastShift,
        lateralG = if (phoneSteady && phoneMs > 0) lateral / G else null,
        gradientPct = gradient,
        phoneSteady = phoneSteady,
    )

    fun summary(timeline: Boolean = true): SkillSummary {
        val judged = (counts[ShiftVerdict.GOOD] ?: 0) + (counts[ShiftVerdict.EARLY] ?: 0) + (counts[ShiftVerdict.LATE] ?: 0)
        return SkillSummary(
            gearsKnown = profile.count,
            manual = manual,
            shifts = counts.toMap(),
            judgedUpshifts = judged,
            revMatchTotal = revMatchTotal,
            revMatchGood = revMatchGood,
            clutchSlipSeconds = clutchSlipMs / 1000,
            neutralSeconds = neutralMs / 1000,
            smoothness = if (movingPedalMs >= 60_000) (gentlePedalMs * 100 / movingPedalMs).toInt() else null,
            anticipationGood = anticipationGood,
            anticipationTotal = anticipationTotal,
            sharpTurns = sharpTurns,
            maxLateralG = if (phoneMs > 0) maxLateral / G else null,
            climbM = if (hasAltitude) climb else null,
            gearSeconds = gearMs.take(profile.count).map { it / 1000 },
            timeline = if (timeline) shifts.map { TimelineMark(it.atMs, "${it.from}>${it.to}", it.verdict.name) } else emptyList(),
        )
    }

    companion object {
        const val PAIR_WINDOW_MS = 600L
        /** A pedal moving faster than this (% of travel per second) is a jab, not a squeeze. */
        const val GENTLE_PEDAL_RATE = 25.0
        const val CLUTCH_SLIP_MS = 2_500L
        const val FIRM_BRAKE_MS2 = 2.5
        const val ANTICIPATION_LEAD_MS = 2_500L
        const val REV_MATCH_GOOD = 0.85
        /** About 0.36 g: beyond this most passengers brace themselves. */
        const val SHARP_TURN_MS2 = 3.5
        /** About 0.25 g: a bend taken comfortably. */
        const val COMFORT_LATERAL_MS2 = 2.5
        const val G = 9.81
        const val GRADIENT_WINDOW_KM = 0.1
        const val MAX_SHIFTS = 400

        fun ordinal(n: Int?): String = when (n) {
            null -> "this"
            1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"
            else -> "${n}th"
        }

        fun spokenOrdinal(n: Int): String = when (n) {
            1 -> "first"; 2 -> "second"; 3 -> "third"; 4 -> "fourth"; 5 -> "fifth"; 6 -> "sixth"; 7 -> "seventh"
            else -> "gear $n"
        }
    }
}

data class TimelineMark(val atMs: Long, val label: String, val kind: String)

/** Skills measured on one trip; saved with the trip as JSON. */
data class SkillSummary(
    val gearsKnown: Int = 0,
    val manual: Boolean = false,
    val shifts: Map<ShiftVerdict, Int> = emptyMap(),
    val judgedUpshifts: Int = 0,
    val revMatchTotal: Int = 0,
    val revMatchGood: Int = 0,
    val clutchSlipSeconds: Long = 0,
    val neutralSeconds: Long = 0,
    /** Share of pedal movement that was gentle, %; null on short trips or without a pedal reading. */
    val smoothness: Int? = null,
    val anticipationGood: Int = 0,
    val anticipationTotal: Int = 0,
    val sharpTurns: Int = 0,
    val maxLateralG: Double? = null,
    val climbM: Double? = null,
    val gearSeconds: List<Long> = emptyList(),
    val timeline: List<TimelineMark> = emptyList(),
) {
    fun count(v: ShiftVerdict) = shifts[v] ?: 0

    /** Changes up made at the right point, %; null when too few were judged. */
    val shiftAccuracy: Int?
        get() = if (manual && judgedUpshifts >= 3) count(ShiftVerdict.GOOD) * 100 / judgedUpshifts else null

    val anticipation: Int? get() = if (anticipationTotal >= 2) anticipationGood * 100 / anticipationTotal else null

    val revMatch: Int? get() = if (revMatchTotal >= 2) revMatchGood * 100 / revMatchTotal else null

    fun toJson(): String = JSONObject().apply {
        put("v", 1)
        put("gears", gearsKnown); put("manual", manual)
        put("shifts", JSONObject().apply { shifts.forEach { (k, n) -> put(k.name, n) } })
        put("judged", judgedUpshifts)
        put("rmT", revMatchTotal); put("rmG", revMatchGood)
        put("slip", clutchSlipSeconds); put("neutral", neutralSeconds)
        smoothness?.let { put("smooth", it) }
        put("antG", anticipationGood); put("antT", anticipationTotal)
        put("turns", sharpTurns)
        maxLateralG?.let { put("latG", it) }
        climbM?.let { put("climb", it) }
        put("gearS", JSONArray(gearSeconds))
        put("marks", JSONArray().apply { timeline.forEach { put(JSONArray().put(it.atMs).put(it.label).put(it.kind)) } })
    }.toString()

    companion object {
        fun fromJson(text: String?): SkillSummary? {
            if (text.isNullOrBlank()) return null
            return runCatching {
                val o = JSONObject(text)
                val sh = o.optJSONObject("shifts")
                SkillSummary(
                    gearsKnown = o.optInt("gears"),
                    manual = o.optBoolean("manual"),
                    shifts = ShiftVerdict.entries.mapNotNull { v -> sh?.optInt(v.name, 0)?.takeIf { it > 0 }?.let { v to it } }.toMap(),
                    judgedUpshifts = o.optInt("judged"),
                    revMatchTotal = o.optInt("rmT"), revMatchGood = o.optInt("rmG"),
                    clutchSlipSeconds = o.optLong("slip"), neutralSeconds = o.optLong("neutral"),
                    smoothness = if (o.has("smooth")) o.getInt("smooth") else null,
                    anticipationGood = o.optInt("antG"), anticipationTotal = o.optInt("antT"),
                    sharpTurns = o.optInt("turns"),
                    maxLateralG = if (o.has("latG")) o.getDouble("latG") else null,
                    climbM = if (o.has("climb")) o.getDouble("climb") else null,
                    gearSeconds = o.optJSONArray("gearS")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty(),
                    timeline = o.optJSONArray("marks")?.let { a ->
                        (0 until a.length()).map { i -> a.getJSONArray(i).let { m -> TimelineMark(m.getLong(0), m.getString(1), m.getString(2)) } }
                    }.orEmpty(),
                )
            }.getOrNull()
        }
    }
}

/** One moment of a trip for the timeline chart. */
data class TimelinePoint(val atMs: Long, val kmh: Double, val rpm: Double?, val gear: Int?)

object TripTimeline {
    /**
     * Speed, rpm and gear over a trip from its sensor recording. Each speed reading is paired with the
     * rpm read nearest to it (within [SkillCoach.PAIR_WINDOW_MS]); the gear comes from the car's learned gears.
     * Thinned to at most [maxPoints] so a long drive still draws quickly.
     */
    fun build(samples: List<Triple<Int, Long, Double>>, profile: GearProfile, maxPoints: Int = 600): List<TimelinePoint> {
        val rpm = samples.filter { it.first == 0x0C }.sortedBy { it.second }
        val speed = samples.filter { it.first == 0x0D }.sortedBy { it.second }
        if (speed.isEmpty()) return emptyList()
        var j = 0
        val points = speed.map { (_, t, v) ->
            while (j + 1 < rpm.size && kotlin.math.abs(rpm[j + 1].second - t) <= kotlin.math.abs(rpm[j].second - t)) j++
            val r = rpm.getOrNull(j)?.takeIf { kotlin.math.abs(it.second - t) <= SkillCoach.PAIR_WINDOW_MS }?.third
            TimelinePoint(t, v, r, r?.let { profile.gearOf(v, it) })
        }
        if (points.size <= maxPoints) return points
        val step = points.size.toDouble() / maxPoints
        return (0 until maxPoints).map { points[(it * step).toInt()] }
    }
}
