package com.autopilot.obd.analysis

import com.autopilot.obd.database.entities.TripEntity
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Kind of drive. Fuel use depends far more on the kind of drive than on the driver, so a trip is only ever
 * compared with trips of the same kind: a traffic jam against a motorway run would say nothing.
 */
enum class TripKind(val label: String, val plural: String, val rule: String) {
    SHORT("Short trip", "short trips", "under 3 km: the engine is still cold for much of it"),
    CITY("City", "city trips", "average moving speed under 25 km/h"),
    MIXED("Mixed", "mixed trips", "average moving speed 25-50 km/h"),
    HIGHWAY("Highway", "highway trips", "average moving speed 50 km/h or more"),
}

enum class Verdict { BETTER, WORSE, USUAL, NEUTRAL }

/** One figure of a trip set against the same figure on earlier trips of the same kind. */
data class MetricComparison(
    val metric: TripInsights.Metric,
    val value: Double,
    /** Earlier trips: start time and value, newest first. */
    val peers: List<Pair<Long, Double>>,
    val median: Double,
    /** Middle half of the earlier trips (25th to 75th percentile): the "usual" band. */
    val low: Double,
    val high: Double,
    val min: Double,
    val max: Double,
    val verdict: Verdict,
    /** Short text such as "9% better" or "+6 points". */
    val change: String,
)

data class TripComparison(
    val kind: TripKind,
    val peerCount: Int,
    val rows: List<MetricComparison>,
    val headline: String,
    val reasons: List<String>,
) {
    val enoughPeers: Boolean get() = peerCount >= TripInsights.MIN_PEERS
}

object TripInsights {
    const val MIN_PEERS = 3
    const val MAX_PEERS = 10

    private fun durationSec(t: TripEntity) = ((t.endedAtMs - t.startedAtMs) / 1000).coerceAtLeast(1)

    /** Distance over the time the car was not idling. Null when it barely moved. */
    fun avgSpeedKph(t: TripEntity): Double? {
        val moving = durationSec(t) - t.idleSeconds
        if (moving < 60 || t.distanceKm < 0.3) return null
        return t.distanceKm / (moving / 3600.0)
    }

    fun kind(t: TripEntity): TripKind {
        if (t.distanceKm < 3) return TripKind.SHORT
        val v = avgSpeedKph(t) ?: return TripKind.CITY
        return when {
            v < 25 -> TripKind.CITY
            v < 50 -> TripKind.MIXED
            else -> TripKind.HIGHWAY
        }
    }

    fun idleSharePct(t: TripEntity): Double = (t.idleSeconds.toDouble() / durationSec(t) * 100).coerceIn(0.0, 100.0)
    fun harshPer10Km(t: TripEntity): Double? = if (t.distanceKm >= 2) (t.harshAccelerations + t.harshBrakes) / t.distanceKm * 10 else null
    fun costPerKm(t: TripEntity): Double? = t.cost?.takeIf { t.distanceKm >= 1 }?.let { it / t.distanceKm }

    /**
     * What is compared. [betterHigher] null means the figure is context, not good or bad. A change counts only when
     * it is at least [minChange] (a fraction of the usual value when [relative], else in the figure's own units)
     * and the trip is outside the usual band of earlier trips.
     */
    enum class Metric(val label: String, val betterHigher: Boolean?, val minChange: Double, val relative: Boolean, val value: (TripEntity) -> Double?) {
        ECONOMY("Fuel economy", true, 0.06, true, { it.economy }),
        COST("Cost per km", false, 0.06, true, { costPerKm(it) }),
        ECO_SCORE("Eco score", true, 5.0, false, { it.ecoScore.toDouble() }),
        IDLE("Time idling", false, 5.0, false, { idleSharePct(it) }),
        HARSH("Harsh starts and stops", false, 1.0, false, { harshPer10Km(it) }),
        SPEED("Average speed", null, 0.15, true, { avgSpeedKph(it) }),
    }

    /** Earlier finished trips of the same car, fuel, data source and kind, newest first. */
    fun peers(trip: TripEntity, all: List<TripEntity>): List<TripEntity> {
        val kind = kind(trip)
        return all.asSequence()
            .filter { it.id != trip.id && !it.inProgress && it.vehicleId == trip.vehicleId && it.source == trip.source }
            .filter { it.fuelUnit == trip.fuelUnit && it.startedAtMs < trip.startedAtMs && kind(it) == kind }
            .sortedByDescending { it.startedAtMs }
            .take(MAX_PEERS)
            .toList()
    }

    fun compare(trip: TripEntity, all: List<TripEntity>): TripComparison {
        val kind = kind(trip)
        val peers = peers(trip, all)
        val rows = Metric.entries.mapNotNull { m -> row(m, trip, peers) }
        val economy = rows.firstOrNull { it.metric == Metric.ECONOMY } ?: rows.firstOrNull { it.metric == Metric.COST }
        return TripComparison(kind, peers.size, rows, headline(kind, peers.size, economy, rows), reasons(economy, rows))
    }

    private fun row(m: Metric, trip: TripEntity, peers: List<TripEntity>): MetricComparison? {
        val value = m.value(trip) ?: return null
        val history = peers.mapNotNull { p -> m.value(p)?.let { p.startedAtMs to it } }
        if (history.size < MIN_PEERS) return null
        val values = history.map { it.second }
        val median = TripSignalsCollector.percentile(values, 0.5)!!
        val low = TripSignalsCollector.percentile(values, 0.25)!!
        val high = TripSignalsCollector.percentile(values, 0.75)!!
        val diff = value - median
        val size = if (m.relative) (if (median != 0.0) abs(diff) / abs(median) else 0.0) else abs(diff)
        val outside = value < low || value > high
        val verdict = when {
            m.betterHigher == null -> Verdict.NEUTRAL
            size < m.minChange || !outside -> Verdict.USUAL
            (diff > 0) == m.betterHigher -> Verdict.BETTER
            else -> Verdict.WORSE
        }
        return MetricComparison(m, value, history, median, low, high, values.min(), values.max(), verdict, changeText(m, diff, median, verdict))
    }

    private fun changeText(m: Metric, diff: Double, median: Double, verdict: Verdict): String {
        if (verdict == Verdict.USUAL) return "As usual"
        val word = when (verdict) { Verdict.BETTER -> " better"; Verdict.WORSE -> " worse"; else -> "" }
        return when (m) {
            Metric.ECONOMY, Metric.COST -> "${(abs(diff) / median * 100).roundToInt()}%$word"
            Metric.SPEED -> "${if (diff >= 0) "+" else "−"}${(abs(diff) / median * 100).roundToInt()}%"
            Metric.ECO_SCORE -> "${if (diff >= 0) "+" else "−"}${abs(diff).roundToInt()} points"
            Metric.IDLE -> "${if (diff >= 0) "more" else "less"} idling"
            Metric.HARSH -> "${if (diff >= 0) "+" else "−"}%.1f per 10 km".format(abs(diff))
        }
    }

    private fun headline(kind: TripKind, peers: Int, economy: MetricComparison?, rows: List<MetricComparison>): String {
        if (peers < MIN_PEERS) {
            val need = MIN_PEERS - peers
            return "Comparisons start after $MIN_PEERS earlier ${kind.plural}. $need more to go."
        }
        val usual = "your usual ${kind.label.lowercase()} trip"
        val pct = economy?.change?.substringBefore('%')
        val cost = economy?.metric == Metric.COST
        return when (economy?.verdict) {
            Verdict.BETTER -> if (cost) "$pct% lower cost per km than $usual." else "$pct% better fuel economy than $usual."
            Verdict.WORSE -> if (cost) "$pct% higher cost per km than $usual." else "$pct% worse fuel economy than $usual."
            Verdict.USUAL -> "Fuel use as usual for a ${kind.label.lowercase()} trip."
            else -> {
                val off = rows.count { it.verdict == Verdict.WORSE }
                val good = rows.count { it.verdict == Verdict.BETTER }
                when {
                    off > 0 -> "$off figure${if (off > 1) "s" else ""} worse than usual. Fuel was not measured on enough trips to compare."
                    good > 0 -> "Better than usual on $good figure${if (good > 1) "s" else ""}."
                    else -> "A usual ${kind.label.lowercase()} trip."
                }
            }
        }
    }

    /** Possible reasons, only from what was measured. Never names a cause the data does not show. */
    private fun reasons(economy: MetricComparison?, rows: List<MetricComparison>): List<String> {
        val verdict = economy?.verdict ?: return emptyList()
        if (verdict != Verdict.WORSE && verdict != Verdict.BETTER) return emptyList()
        val worse = verdict == Verdict.WORSE
        fun r(m: Metric) = rows.firstOrNull { it.metric == m }
        val out = ArrayList<String>()
        r(Metric.IDLE)?.let { if (it.verdict == (if (worse) Verdict.WORSE else Verdict.BETTER)) out += "Idling took ${it.value.roundToInt()}% of the trip, against ${it.median.roundToInt()}% usually." }
        r(Metric.HARSH)?.let { if (it.verdict == (if (worse) Verdict.WORSE else Verdict.BETTER)) out += if (worse) "More harsh starts and stops than usual." else "Fewer harsh starts and stops than usual." }
        r(Metric.SPEED)?.let {
            val change = (it.value - it.median) / it.median
            if (worse && change <= -0.15) out += "Slower traffic: %.0f km/h on average, against %.0f km/h usually.".format(it.value, it.median)
            if (!worse && change >= 0.15) out += "Freer traffic: %.0f km/h on average, against %.0f km/h usually.".format(it.value, it.median)
        }
        if (out.isEmpty()) out += if (worse) {
            "Your driving looked as usual. AC use, extra load, low tyre pressure or fuel quality can cost this much. If it repeats on the next trips, have the car checked."
        } else {
            "No single reason shows in the data. Lighter traffic, less AC or a lighter load can do this."
        }
        return out
    }
}

// ------------------------------------------------------------------------------------------------ health trends

enum class TrendStatus { UNAVAILABLE, NOT_ENOUGH, STABLE, BETTER, WORSE, CHANGED }

data class TrendPoint(val tripId: Long, val atMs: Long, val value: Double)

data class HealthTrend(
    val signal: HealthTrends.Signal,
    /** Up to [HealthTrends.MAX_POINTS] trips, oldest first. */
    val points: List<TrendPoint>,
    val status: TrendStatus,
    /** Usual value and band from earlier trips; null until there are enough. */
    val usual: Double?,
    val low: Double?,
    val high: Double?,
    val recent: Double?,
    val message: String,
)

object HealthTrends {
    const val RECENT = 3
    const val MIN_BASELINE = 3
    const val MAX_BASELINE = 10
    const val MAX_POINTS = 20

    enum class Direction { UP_IS_WORSE, DOWN_IS_WORSE, AWAY_FROM_ZERO_IS_WORSE, ANY_CHANGE }

    /**
     * A health value tracked over trips. A change must be at least [floor] (a fraction of the usual value when
     * [relative]) and more than twice the normal trip-to-trip spread before it is reported.
     */
    enum class Signal(
        val label: String,
        val unit: String,
        val decimals: Int,
        val floor: Double,
        val relative: Boolean,
        val direction: Direction,
        val what: String,
        val value: (TripSignals) -> Double?,
    ) {
        CHARGING("Charging voltage", "V", 2, 0.30, false, Direction.DOWN_IS_WORSE,
            "The highest voltage the alternator keeps up while driving. Measured above 800 rpm.", { it.chargeV }),
        WARMUP("Warm-up time", "min", 1, 0.30, true, Direction.UP_IS_WORSE,
            "Minutes from a cold start (engine below 40 °C) until it is warm. Only cold starts count.", { it.warmupMin }),
        HOT_COOLANT("Running temperature", "°C", 0, 4.0, false, Direction.UP_IS_WORSE,
            "How hot the engine runs once warm (95th percentile of coolant temperature).", { it.hotCoolantC }),
        FUEL_TRIM("Fuel trim", "%", 1, 4.0, false, Direction.AWAY_FROM_ZERO_IS_WORSE,
            "How much the engine computer corrects the fuel, short plus long term, bank 1, warm engine. Near 0 is ideal.", { it.fuelTrimPct }),
        IDLE_ROUGH("Idle smoothness", "rpm", 0, 0.40, true, Direction.UP_IS_WORSE,
            "How much engine speed jumps between readings at a warm idle. Lower is smoother.", { it.idleRoughRpm }),
        IDLE_RPM("Idle speed", "rpm", 0, 80.0, false, Direction.ANY_CHANGE,
            "Typical engine speed at a warm idle. AC on raises it a little.", { it.idleRpm }),
    }

    fun format(s: Signal, v: Double): String = "%.${s.decimals}f %s".format(v, s.unit).replace("- ", "-")

    /** Trends from finished trips of one car (any order), using only trips from the same data source as the newest. */
    fun trends(trips: List<TripEntity>): List<HealthTrend> {
        val finished = trips.filter { !it.inProgress }.sortedBy { it.startedAtMs }
        val source = finished.lastOrNull()?.source
        val same = finished.filter { it.source == source }
        val parsed = same.map { it to TripSignals.fromJson(it.signals) }
        return Signal.entries.map { s ->
            val all = parsed.mapNotNull { (t, sig) -> s.value(sig)?.let { TrendPoint(t.id, t.startedAtMs, it) } }
            trend(s, all)
        }
    }

    fun trend(s: Signal, all: List<TrendPoint>): HealthTrend {
        val points = all.takeLast(MAX_POINTS)
        if (all.isEmpty()) return HealthTrend(s, points, TrendStatus.UNAVAILABLE, null, null, null, null,
            if (s == Signal.WARMUP) "No cold start recorded yet. It is measured when a drive starts with the engine below 40 °C." else "Your car has not reported this yet.")
        val need = RECENT + MIN_BASELINE
        if (all.size < need) {
            val left = need - all.size
            return HealthTrend(s, points, TrendStatus.NOT_ENOUGH, null, null, null, all.last().value,
                "Trends start after $need trips with this reading. $left more to go.")
        }
        val recentValues = all.takeLast(RECENT).map { it.value }
        val base = all.dropLast(RECENT).takeLast(MAX_BASELINE).map { it.value }
        val usual = TripSignalsCollector.percentile(base, 0.5)!!
        val low = TripSignalsCollector.percentile(base, 0.25)!!
        val high = TripSignalsCollector.percentile(base, 0.75)!!
        val recent = TripSignalsCollector.percentile(recentValues, 0.5)!!
        val mad = TripSignalsCollector.percentile(base.map { abs(it - usual) }, 0.5)!! * 1.4826
        val floor = if (s.relative) s.floor * abs(usual) else s.floor
        val threshold = maxOf(floor, 2 * mad, if (s == Signal.WARMUP) 1.5 else 0.0, if (s == Signal.IDLE_ROUGH) 8.0 else 0.0)
        val diff = recent - usual
        val status = when {
            abs(diff) < threshold -> TrendStatus.STABLE
            s.direction == Direction.ANY_CHANGE -> TrendStatus.CHANGED
            s.direction == Direction.UP_IS_WORSE -> if (diff > 0) TrendStatus.WORSE else TrendStatus.BETTER
            s.direction == Direction.DOWN_IS_WORSE -> if (diff < 0) TrendStatus.WORSE else TrendStatus.BETTER
            else -> if (abs(recent) > abs(usual)) TrendStatus.WORSE else TrendStatus.BETTER
        }
        return HealthTrend(s, points, status, usual, low, high, recent, message(s, status, recent, usual))
    }

    private fun message(s: Signal, status: TrendStatus, recent: Double, usual: Double): String {
        val now = format(s, recent)
        val was = format(s, usual)
        return when (status) {
            TrendStatus.STABLE -> "Steady at about $now over your last trips."
            TrendStatus.BETTER -> "Better than before: $now on the last $RECENT trips, against $was earlier."
            TrendStatus.CHANGED -> when (s) {
                Signal.IDLE_RPM -> "Idle speed is now $now, it was $was. A dirty throttle body or an air leak can change it. Check whether the AC was on."
                else -> "Now $now, it was $was."
            }
            TrendStatus.WORSE -> when (s) {
                Signal.CHARGING -> "The alternator now reaches $now, it was $was. Have the battery and alternator tested."
                Signal.WARMUP -> "A cold start now takes $now to warm up, it was $was. Colder weather does this too. If it is not colder, the thermostat may be stuck open."
                Signal.HOT_COOLANT -> "Once warm the engine now runs at $now, it was $was. Check the coolant level, the radiator fan and the radiator."
                Signal.FUEL_TRIM -> if (recent > 0) {
                    "The engine now adds $now fuel, it was $was. Common causes: an air leak, a weak fuel pump or a dirty airflow sensor."
                } else {
                    "The engine now takes away fuel ($now, it was $was). Common causes: a leaking injector or too much fuel pressure."
                }
                Signal.IDLE_ROUGH -> "Idle is rougher: $now between readings, it was $was. Spark plugs, ignition coils, injectors or engine mounts are common causes."
                Signal.IDLE_RPM -> "Now $now, it was $was."
            }
            else -> ""
        }
    }
}
