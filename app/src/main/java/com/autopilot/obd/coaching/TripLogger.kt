package com.autopilot.obd.coaching

import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.analysis.FuelMath
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import kotlin.math.roundToInt

/**
 * Detects trips without user input. A trip starts when RPM first rises above 400 (or, on hybrids, when
 * the car drives) and ends when the car has been silent for 30 s (ignition off), when the engine has
 * been off for 5 minutes with the ignition on, or when the adapter disconnects. The long limit keeps
 * start-stop and hybrid cars, which switch the engine off at every light, in one trip.
 *
 * Trip figures are differences of the analyser's running totals between start and end, so the
 * trip uses exactly the same distance and fuel integration as the live screens.
 */
class TripLogger(private val endAfterMs: Long = 30_000, private val engineOffMs: Long = 300_000) {

    data class Active(val startedAtMs: Long, val start: DerivedMetrics, var lastRunningMs: Long, var lastHeardMs: Long = lastRunningMs, var maxSpeed: Double = 0.0)

    sealed interface Change {
        data class Started(val atMs: Long) : Change
        data class Ended(val trip: Active, val endedAtMs: Long, val end: DerivedMetrics) : Change
    }

    var active: Active? = null
        private set

    fun update(now: Long, rpm: Double?, speed: Double?, derived: DerivedMetrics): Change? {
        val running = (rpm != null && rpm > 400) || (speed ?: 0.0) > 5
        val current = active
        if (current == null) {
            if (!running) return null
            active = Active(now, derived, now)
            return Change.Started(now)
        }
        if (running) current.lastRunningMs = now
        if (rpm != null || speed != null) current.lastHeardMs = now
        speed?.let { current.maxSpeed = maxOf(current.maxSpeed, it) }
        if (now - current.lastHeardMs > endAfterMs || now - current.lastRunningMs > engineOffMs) {
            active = null
            return Change.Ended(current, current.lastRunningMs, derived)
        }
        return null
    }

    /** Ends the trip now (adapter disconnected). */
    fun finish(derived: DerivedMetrics): Change.Ended? {
        val current = active ?: return null
        active = null
        return Change.Ended(current, current.lastRunningMs, derived)
    }

    fun reset() { active = null }

    companion object {
        /** Trips shorter than this (engine started then stopped in the driveway) are not saved. */
        const val MIN_DISTANCE_KM = 0.3
        const val MIN_DURATION_MS = 120_000L
    }
}

/** Builds the post-trip report card. Pure. */
object TripReport {

    fun build(
        ended: TripLogger.Change.Ended,
        coach: CoachState,
        specs: VehicleSpecs,
        vehicleId: Long,
        vehicleName: String,
        source: String,
        healthScore: Int?,
        skills: SkillSummary? = null,
    ): TripEntity? {
        val s = ended.trip.start
        val e = ended.end
        val durationMs = ended.endedAtMs - ended.trip.startedAtMs
        val distance = (e.distanceKm - s.distanceKm).coerceAtLeast(0.0)
        if (distance < TripLogger.MIN_DISTANCE_KM && durationMs < TripLogger.MIN_DURATION_MS) return null

        // Economy uses only the kilometres during which fuel was measured. When that is less than 80% of
        // the trip, litres and cost would be too low, so they are left out instead of shown.
        val measured = e.fuelUsedL?.let { it - (s.fuelUsedL ?: 0.0) }?.takeIf { it >= 0 }
        val measuredKm = (e.fuelDistanceKm - s.fuelDistanceKm).coerceAtLeast(0.0)
        val economy = if (measured != null && measured > 0.02 && measuredKm > 0.5) measuredKm / measured else null
        val fuel = measured?.takeIf { distance < 0.5 || measuredKm >= 0.8 * distance }
        val efficiency = FuelMath.percentOfRated(economy, specs.ratedKmpl)
        val cost = if (fuel != null && specs.fuelPricePerUnit != null) fuel * specs.fuelPricePerUnit else null
        val idleWaste = coach.idleWaste.takeIf { it > 0 }

        return TripEntity(
            vehicleId = vehicleId,
            vehicleName = vehicleName,
            startedAtMs = ended.trip.startedAtMs,
            endedAtMs = ended.endedAtMs,
            distanceKm = distance,
            fuelUsed = fuel,
            fuelUnit = specs.fuelUnit,
            cost = cost,
            economy = economy,
            efficiencyPct = efficiency,
            ecoScore = coach.ecoScore,
            healthScore = healthScore,
            idleSeconds = ((e.idleMs - s.idleMs) / 1000).coerceAtLeast(0),
            idleWaste = idleWaste,
            maxSpeedKph = ended.trip.maxSpeed.takeIf { it > 0 },
            harshAccelerations = (e.harshAccelerations - s.harshAccelerations).coerceAtLeast(0),
            harshBrakes = (e.harshBrakes - s.harshBrakes).coerceAtLeast(0),
            events = coach.counts.entries.joinToString(";") { "${it.key.name}=${it.value}" },
            highlight = highlight(coach, efficiency, distance),
            tip = tip(coach, specs),
            source = source,
            skills = skills?.toJson().orEmpty(),
        )
    }

    fun highlight(coach: CoachState, efficiencyPct: Double?, distanceKm: Double): String {
        val negatives = coach.counts.filterKeys { !it.positive && it != CoachEventType.TURBO_COOLDOWN }.values.sum()
        return when {
            efficiencyPct != null && efficiencyPct >= 105 -> "Beat the rated economy by ${(efficiencyPct - 100).roundToInt()}%."
            coach.coastingSeconds >= 60 -> "You coasted ${coach.coastingSeconds / 60} min on fuel cut-off: zero fuel used while rolling."
            negatives == 0 && distanceKm >= 1 -> "Smooth drive: no harsh braking, sudden throttle or over-revving."
            efficiencyPct != null && efficiencyPct >= 90 -> "Economy within ${(100 - efficiencyPct).roundToInt().coerceAtLeast(0)}% of the rated figure."
            else -> "Trip logged: %.1f km.".format(distanceKm)
        }
    }

    fun tip(coach: CoachState, specs: VehicleSpecs): String {
        val worst = coach.counts.filterKeys { it.penalty > 0 }.maxByOrNull { it.key.penalty * it.value }?.key
        return when (worst) {
            CoachEventType.COLD_REVS, CoachEventType.TURBO_COLD ->
                "Drive gently for the first few minutes: under ${(specs.effectiveRedline * 0.45).roundToInt()} rpm until the coolant passes 70 °C."
            CoachEventType.LUGGING -> "Shift down when climbing or accelerating below ${specs.luggingRpm} rpm."
            CoachEventType.OVER_REV -> "Shift up before ${(specs.effectiveRedline * 0.6).roundToInt()} rpm in normal driving."
            CoachEventType.THROTTLE_SPIKE -> "Press the throttle progressively; sudden inputs cost fuel and comfort."
            CoachEventType.HARSH_BRAKE -> "Lift off earlier and let engine braking slow the car; it uses no fuel."
            CoachEventType.IDLE_WASTE -> "Switch off when stopped for more than a minute."
            CoachEventType.EARLY_SHIFT -> "Hold each gear a little longer: change up once the engine is past about ${ShiftGuide.of(specs).upshiftLow} rpm, so it does not labour in the next gear."
            CoachEventType.LATE_SHIFT -> ShiftGuide.of(specs).let { "Change up earlier: ${it.upshiftLow}-${it.upshiftHigh} rpm is enough in normal driving." }
            CoachEventType.RISKY_DOWNSHIFT -> "Slow down before changing down, so the engine stays well under ${(specs.effectiveRedline * 0.7).roundToInt()} rpm."
            CoachEventType.CLUTCH_RIDING -> "Keep your foot off the clutch except while changing gear; resting on it wears the clutch."
            CoachEventType.NEUTRAL_COASTING -> "Stay in gear when slowing down: with the pedal up the engine uses no fuel and helps you brake."
            CoachEventType.SHARP_TURN -> "Slow down before a bend, not in it."
            else -> if (coach.idleWaste > 0.05) "Switch off when stopped for more than a minute." else "Keep it up: steady speed is the cheapest way to drive."
        }
    }
}
