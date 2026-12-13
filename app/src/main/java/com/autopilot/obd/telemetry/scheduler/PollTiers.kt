package com.autopilot.obd.telemetry.scheduler

/**
 * Three-tier polling plan. An ELM327 answers one request at a time (~40–120 ms each on Bluetooth
 * clones), so the adapter manages roughly 8–20 requests per second. Spending them by tier keeps
 * the driving signals fast and the slow signals cheap.
 *
 *  - Tier 1 (200 ms): RPM, speed, throttle, pedal, load. Needed for shift bar, coaching and acceleration.
 *  - Tier 2 (1 s): MAF, MAP, fuel trims, timing, baro, fuel rate and fuel-cut status (fuel flow), torque
 *    (power) and the upstream oxygen sensor (its check needs several samples a minute).
 *  - Tier 3 (10 s): coolant, intake air temp, fuel level, distance since clear. Change slowly.
 *
 * Module voltage (42) does not fit one tier: the cranking dip lasts about a second, so it is
 * polled every 250 ms while the engine is stopped or just started, and every 2 s while running
 * (the charging check needs several samples per 20 s window, which a 10 s tier would not give).
 *
 * When the adapter cannot keep up, the scheduler's overdue ranking degrades gracefully: Tier 1
 * stays most frequent and lower tiers stretch out.
 */
object PollTiers {
    enum class Tier(val intervalMs: Long, val weight: Double) {
        FAST(200, 3.0),
        MEDIUM(1_000, 2.0),
        SLOW(10_000, 1.5),
        BACKGROUND(5_000, 1.0),
    }

    val TIER1 = setOf(0x0C, 0x0D, 0x11, 0x04, 0x49)
    val TIER2 = setOf(0x10, 0x0B, 0x06, 0x07, 0x08, 0x09, 0x0E, 0x33, 0x5E, 0x44, 0x9D, 0x03, 0x62, 0x14, 0x24, 0x34)
    val TIER3 = setOf(0x05, 0x0F, 0x2F, 0x31, 0x21, 0x46, 0x5C)

    const val VOLTAGE_PID = 0x42
    const val VOLTAGE_FAST_MS = 250L
    const val VOLTAGE_RUNNING_MS = 2_000L
    /** How long after the engine starts voltage stays on the fast rate (captures the post-start recovery). */
    const val START_WINDOW_MS = 30_000L

    fun tierOf(pid: Int): Tier = when (pid) {
        in TIER1 -> Tier.FAST
        in TIER2 -> Tier.MEDIUM
        in TIER3 -> Tier.SLOW
        VOLTAGE_PID -> Tier.MEDIUM
        else -> Tier.BACKGROUND
    }

    /**
     * Interval for [pid] given the engine state. [rpm] is the latest RPM (null if unknown),
     * [engineStartedAtMs] when RPM last rose above 400 (null if the engine is not running).
     */
    fun intervalMs(pid: Int, rpm: Double?, engineStartedAtMs: Long?, now: Long, pinned: Boolean): Long {
        val base = if (pid == VOLTAGE_PID) {
            val running = rpm != null && rpm > 400
            val justStarted = engineStartedAtMs != null && now - engineStartedAtMs < START_WINDOW_MS
            if (!running || justStarted) VOLTAGE_FAST_MS else VOLTAGE_RUNNING_MS
        } else {
            tierOf(pid).intervalMs
        }
        // A pinned PID is being watched on screen, so it gets at least the 500 ms refresh.
        return if (pinned) minOf(base, 500L) else base
    }

    fun weight(pid: Int, pinned: Boolean): Double =
        if (pid == VOLTAGE_PID) 2.5 else maxOf(tierOf(pid).weight, if (pinned) 2.0 else 0.0)
}
