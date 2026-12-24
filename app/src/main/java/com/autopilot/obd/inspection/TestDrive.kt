package com.autopilot.obd.inspection

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.telemetry.pid.PidRegistry
import kotlin.math.abs
import kotlin.math.max

/** Progress shown while driving. */
data class DriveProgress(
    val inspectionId: Long = 0,
    val active: Boolean = false,
    val finishing: Boolean = false,
    val distanceKm: Double = 0.0,
    val maxSpeedKph: Double = 0.0,
    val maxCoolantC: Double? = null,
    val enough: Boolean = false,
)

/**
 * Watches the car during the buyer's test drive.
 *
 * A short crawl proves nothing, so "good" results need [MIN_KM] and [MIN_SPEED]. Faults count from the first metre.
 *
 * Clutch slip: at steady high load in one gear, rpm and speed rise together. When rpm runs away from speed while
 * the load never drops, the clutch may be slipping. A gear change always drops the load first, so it resets the
 * watch. This works only for manual gearboxes and is reported as a sign, never as a proven fault.
 *
 * Timestamps are in the time base of [AnalysisSnapshot].
 */
class TestDrive(val startedAtMs: Long, internal val codesBefore: Set<String>?, internal val manual: Boolean?) {
    var distanceKm = 0.0; private set
    var maxSpeedKph = 0.0; private set
    var maxCoolantC: Double? = null; private set
    var slips = 0; private set
    var loadSeen = false; private set
    private var lastDistance: Double? = null

    private var steadyRatio: Double? = null
    private var steadySince = 0L
    private var slipSince: Long? = null
    private var counted = false

    val enough: Boolean get() = distanceKm >= MIN_KM && maxSpeedKph >= MIN_SPEED

    /**
     * Follows a wanted and a measured value. Both come from one answer of the car. A short gap is normal while a
     * turbo or pump builds up, so only [NEEDED] readings in a row count.
     */
    internal class Follow {
        var samples = 0
        var worst = 0.0
        private val last = ArrayDeque<Double>()
        fun add(gap: Double) {
            samples++
            last.addLast(gap)
            if (last.size > NEEDED) last.removeFirst()
            if (last.size == NEEDED) worst = max(worst, last.min())
        }
        fun interrupt() = last.clear()
        private companion object { const val NEEDED = 3 }
    }

    internal val rail = Follow()
    internal val boost = Follow()
    internal val egr = Follow()

    /** Fuel, turbo and EGR values of this moment. Missing ones are simply not in the map. */
    fun pressures(v: Map<Int, Double>, loadPct: Double?, rpm: Double?) {
        fun short(want: Double, got: Double) = (want - got) / want * 100
        val railWant = v[0x6D]
        val railGot = v[PidRegistry.channel(0x6D, 1)]
        if (railWant != null && railGot != null && railWant > 20_000 && (loadPct ?: 0.0) >= 50) rail.add(short(railWant, railGot)) else rail.interrupt()
        val boostWant = v[0x70]
        val boostGot = v[PidRegistry.channel(0x70, 1)]
        if (boostWant != null && boostGot != null && boostWant > 120 && (loadPct ?: 0.0) >= 60 && (rpm ?: 0.0) >= 1_500) boost.add(short(boostWant, boostGot)) else boost.interrupt()
        val egrWant = v[0x69] ?: v[0x2C]
        // PID 2D is the gap as a share of the wanted position; PID 69 gives both positions.
        val egrGap = if (v[0x69] != null) v[PidRegistry.channel(0x69, 1)]?.let { abs(it - v.getValue(0x69)) } else v[0x2D]?.let { e -> egrWant?.let { abs(e * it / 100) } }
        if (egrWant != null && egrGap != null && egrWant > 10) egr.add(egrGap) else egr.interrupt()
    }

    private fun follow(id: String, f: Follow, what: String, limit: Limit, action: String, short: String): Check {
        val worst = "%.0f%%".format(f.worst)
        val s = limit.judge(f.worst, f.samples, enough)
        return when {
            s == CheckStatus.PROBLEM || s == CheckStatus.WATCH -> CarChecks.make(id, s, "$what $worst off target for several seconds.", action)
            s == CheckStatus.GOOD -> CarChecks.make(id, s, "Follows what the engine computer asks for.")
            !enough -> CarChecks.make(id, s, short)
            else -> CarChecks.make(id, s, "Too few readings under load. Accelerate harder or climb a slope, where it is safe.")
        }
    }

    /** Only for cars that report both values: mostly newer diesels and turbo engines. */
    private fun followChecks(supported: Set<Int>, short: String) = listOfNotNull(
        if (0x6D in supported) follow(CarChecks.DRIVE_RAIL, rail, "Fuel pressure stayed", Limit.RAIL, "Can be a clogged fuel filter, a worn high-pressure pump or leaking injectors. Expensive on diesels: have it tested.", short) else null,
        if (0x70 in supported) follow(CarChecks.DRIVE_BOOST, boost, "Turbo pressure stayed", Limit.BOOST, "Can be a leaking hose, a sticking turbo control or a worn turbo. Have it tested.", short) else null,
        if (hasEgr(supported)) follow(CarChecks.DRIVE_EGR, egr, "The EGR valve stayed", Limit.EGR, "Usually a sticking or sooted-up valve. Ask for a cleaning or replacement quote.", short) else null,
    )

    /** Null values mean "no fresh reading". */
    fun sample(nowMs: Long, sessionDistanceKm: Double, speedKph: Double?, rpm: Double?, coolantC: Double?, loadPct: Double?) {
        // The session counter restarts after a reconnect. Add only forward steps.
        lastDistance?.let { if (sessionDistanceKm > it) distanceKm += sessionDistanceKm - it }
        lastDistance = sessionDistanceKm
        speedKph?.let { maxSpeedKph = max(maxSpeedKph, it) }
        coolantC?.let { maxCoolantC = max(maxCoolantC ?: it, it) }
        slip(nowMs, speedKph, rpm, loadPct)
    }

    private fun slip(now: Long, speed: Double?, rpm: Double?, load: Double?) {
        if (load != null) loadSeen = true
        if (manual != true || speed == null || rpm == null || load == null || speed < 30 || load < HIGH_LOAD) {
            steadyRatio = null; slipSince = null; counted = false
            return
        }
        val ratio = rpm / speed
        val base = steadyRatio
        if (base == null || ratio < base * 0.96) {
            steadyRatio = ratio; steadySince = now; slipSince = null; counted = false
            return
        }
        if (ratio <= base * 1.06) { slipSince = null; return }
        if (ratio < base * 1.15 || now - steadySince < 2_000) return
        val since = slipSince ?: now.also { slipSince = it }
        if (!counted && now - since >= 1_000) { slips++; counted = true }
    }

    fun progress(id: Long) = DriveProgress(id, true, false, distanceKm, maxSpeedKph, maxCoolantC, enough)

    fun results(a: AnalysisSnapshot, after: DtcScan?, supported: Set<Int> = emptySet()): List<Check> {
        val short = "Drove %.1f km, up to %.0f km/h. Needs at least %.0f km and %.0f km/h.".format(distanceKm, maxSpeedKph, MIN_KM, MIN_SPEED)
        return listOf(cooling(a, short), warnings(a, short), codes(after, short), slipCheck(short)) + followChecks(supported, short)
    }

    private fun cooling(a: AnalysisSnapshot, short: String): Check {
        val c = maxCoolantC ?: return CarChecks.make(CarChecks.DRIVE_COOLING, CheckStatus.NOT_AVAILABLE, "No temperature was received.")
        val r = CarChecks.temperature(CarChecks.DRIVE_COOLING, c, a.activeFindings)
        return when {
            r != null && r.status != CheckStatus.GOOD -> r
            !enough -> CarChecks.make(CarChecks.DRIVE_COOLING, CheckStatus.NOT_CHECKED, short)
            else -> r ?: CarChecks.make(CarChecks.DRIVE_COOLING, CheckStatus.NOT_CHECKED, "The engine only reached %.0f °C. Drive longer.".format(c))
        }
    }

    private fun warnings(a: AnalysisSnapshot, short: String): Check {
        val hits = CarChecks.raisedSince(a, startedAtMs)
        return when {
            hits.isNotEmpty() -> CarChecks.fromFindings(CarChecks.DRIVE_WARNINGS, hits)
            !enough -> CarChecks.make(CarChecks.DRIVE_WARNINGS, CheckStatus.NOT_CHECKED, short)
            else -> CarChecks.make(CarChecks.DRIVE_WARNINGS, CheckStatus.GOOD, "None.")
        }
    }

    private fun codes(after: DtcScan?, short: String): Check {
        fun no(text: String) = CarChecks.make(CarChecks.DRIVE_CODES, CheckStatus.NOT_CHECKED, text)
        if (after == null) return no("The scan after the drive did not work. Scan again.")
        val fresh = (after.stored + after.pending).map { it.code }.distinct() - codesBefore.orEmpty()
        return when {
            fresh.isNotEmpty() && codesBefore != null -> CarChecks.make(CarChecks.DRIVE_CODES, CheckStatus.PROBLEM, "New: ${fresh.joinToString()}.",
                "A fault came up within one drive. This can be a fault that was cleared before the sale.")
            fresh.isNotEmpty() -> CarChecks.make(CarChecks.DRIVE_CODES, CheckStatus.PROBLEM, "Found: ${fresh.joinToString()}. There was no scan before the drive to compare with.", "Get the codes explained before buying.")
            after.storedRead != CodeRead.OK -> no("The car did not answer the scan after the drive. Scan again.")
            !enough -> no(short)
            else -> CarChecks.make(CarChecks.DRIVE_CODES, CheckStatus.GOOD, "No new codes.")
        }
    }

    private fun slipCheck(short: String): Check {
        fun r(s: CheckStatus, t: String, a: String = "") = CarChecks.make(CarChecks.DRIVE_SLIP, s, t, a)
        return when {
            manual == null -> r(CheckStatus.NOT_CHECKED, "Choose manual or automatic in the car details, then drive again.")
            !manual -> r(CheckStatus.NOT_AVAILABLE, "Only measured on manual gearboxes. Judge the shifts by feel.")
            slips >= 2 -> r(CheckStatus.WATCH, "Engine speed ran ahead of road speed $slips times under load.", "Can be a worn clutch. Ask a mechanic to test it.")
            !loadSeen -> r(CheckStatus.NOT_AVAILABLE, "This car does not report engine load.")
            !enough -> r(CheckStatus.NOT_CHECKED, short)
            else -> r(CheckStatus.GOOD, "No signs seen.")
        }
    }

    /** How far a value may stay off its target, in percent. */
    enum class Limit(val watch: Int, val problem: Int) {
        RAIL(10, 20), BOOST(12, 25), EGR(15, 30);

        fun judge(worst: Double, samples: Int, enough: Boolean): CheckStatus = when {
            worst >= problem -> CheckStatus.PROBLEM
            worst >= watch -> CheckStatus.WATCH
            !enough || samples < 8 -> CheckStatus.NOT_CHECKED
            else -> CheckStatus.GOOD
        }
    }

    companion object {
        fun hasEgr(supported: Set<Int>) = 0x69 in supported || (0x2C in supported && 0x2D in supported)

        const val MIN_KM = 3.0
        const val MIN_SPEED = 40.0
        private const val HIGH_LOAD = 60.0
    }
}
