package com.autopilot.obd.coaching

import com.autopilot.obd.database.entities.TripEntity
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.IsoFields
import kotlin.math.roundToInt

/** One trip's scores, each 0-100; null where the trip gave nothing to judge. */
data class DriverScores(
    val eco: Int,
    val safety: Int,
    val gears: Int?,
    val smoothness: Int?,
    val anticipation: Int?,
) {
    /**
     * Overall driver score: the average of the parts that apply, weighted by how much each says about
     * the driver. Parts with nothing to judge are left out rather than counted as zero.
     */
    val overall: Int
        get() {
            val parts = listOfNotNull(eco to 3.0, safety to 3.0, gears?.let { it to 1.5 }, smoothness?.let { it to 1.5 }, anticipation?.let { it to 1.0 })
            return (parts.sumOf { it.first * it.second } / parts.sumOf { it.second }).roundToInt()
        }

    companion object {
        const val HARSH_BRAKE_POINTS = 8
        const val HARSH_START_POINTS = 5
        const val SHARP_TURN_POINTS = 6

        /**
         * Safety: points off per hard stop, hard start and sharp bend, counted per 10 km so a long
         * motorway drive is not punished for its length. Trips under 10 km count each event in full.
         */
        fun safety(harshBrakes: Int, harshStarts: Int, sharpTurns: Int, km: Double): Int {
            val points = harshBrakes * HARSH_BRAKE_POINTS + harshStarts * HARSH_START_POINTS + sharpTurns * SHARP_TURN_POINTS
            return (100 - points * 10.0 / maxOf(10.0, km)).roundToInt().coerceIn(0, 100)
        }

        fun of(trip: TripEntity): DriverScores {
            val s = SkillSummary.fromJson(trip.skills)
            return DriverScores(
                eco = trip.ecoScore,
                safety = safety(trip.harshBrakes, trip.harshAccelerations, s?.sharpTurns ?: 0, trip.distanceKm),
                gears = s?.shiftAccuracy,
                smoothness = s?.smoothness,
                anticipation = s?.anticipation,
            )
        }
    }
}

/** Average scores for one calendar week. */
data class WeekScores(val label: String, val start: Long, val trips: Int, val km: Double, val overall: Int, val eco: Int, val safety: Int, val gears: Int?, val smoothness: Int?)

data class Badge(val title: String, val how: String, val earned: Boolean, val progress: String)

object DriverTrends {

    fun weeks(trips: List<TripEntity>, zone: ZoneId = ZoneId.systemDefault(), count: Int = 8): List<WeekScores> {
        val byWeek = trips.filter { it.distanceKm >= 1 }.groupBy { t ->
            val d = Instant.ofEpochMilli(t.startedAtMs).atZone(zone).toLocalDate()
            d.get(IsoFields.WEEK_BASED_YEAR) * 100 + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        }
        return byWeek.entries.sortedBy { it.key }.takeLast(count).map { (_, list) ->
            val scores = list.map { DriverScores.of(it) }
            // Each trip counts by its distance, so a 2 km hop does not weigh as much as a 60 km drive.
            fun avg(sel: (DriverScores) -> Int?): Int? {
                val pairs = list.zip(scores).mapNotNull { (t, s) -> sel(s)?.let { it to maxOf(1.0, t.distanceKm) } }
                return if (pairs.isEmpty()) null else (pairs.sumOf { it.first * it.second } / pairs.sumOf { it.second }).roundToInt()
            }
            val first = Instant.ofEpochMilli(list.minOf { it.startedAtMs }).atZone(zone).toLocalDate()
            val monday = first.minusDays((first.dayOfWeek.value - 1).toLong())
            WeekScores(
                label = "%d %s".format(monday.dayOfMonth, monday.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())),
                start = monday.atStartOfDay(zone).toInstant().toEpochMilli(),
                trips = list.size,
                km = list.sumOf { it.distanceKm },
                overall = avg { it.overall } ?: 0,
                eco = avg { it.eco } ?: 0,
                safety = avg { it.safety } ?: 0,
                gears = avg { it.gears },
                smoothness = avg { it.smoothness },
            )
        }
    }

    /** Badges for steady good habits, worked out from the saved trips. Nothing is sent anywhere. */
    fun badges(trips: List<TripEntity>): List<Badge> {
        val real = trips.filter { it.distanceKm >= 2 }.sortedBy { it.startedAtMs }
        val scores = real.map { it to DriverScores.of(it) }
        fun streak(test: (TripEntity, DriverScores) -> Boolean): Int {
            var best = 0; var run = 0
            scores.forEach { (t, s) -> if (test(t, s)) { run++; best = maxOf(best, run) } else run = 0 }
            return best
        }
        fun current(test: (TripEntity, DriverScores) -> Boolean): Int = scores.asReversed().takeWhile { (t, s) -> test(t, s) }.size

        val calm = streak { t, s -> t.harshBrakes == 0 && t.harshAccelerations == 0 && s.safety >= 95 }
        val smooth = streak { _, s -> (s.smoothness ?: 0) >= 85 }
        val gears = streak { _, s -> (s.gears ?: 0) >= 85 }
        val eco = streak { _, s -> s.eco >= 90 }
        val anticipation = streak { _, s -> (s.anticipation ?: 0) >= 80 }
        val km = real.sumOf { it.distanceKm }
        val weeks = weeks(trips)
        val improved = weeks.size >= 2 && weeks.last().overall - weeks[weeks.size - 2].overall >= 5
        return listOf(
            Badge("Calm driver", "5 trips in a row with no hard stops or starts", calm >= 5, "Best run: $calm, now ${current { t, s -> t.harshBrakes == 0 && t.harshAccelerations == 0 && s.safety >= 95 }}"),
            Badge("Silk feet", "5 trips in a row with pedal smoothness 85 or more", smooth >= 5, "Best run: $smooth"),
            Badge("Gear master", "5 trips in a row with 85% of changes at the right point (manual cars)", gears >= 5, "Best run: $gears"),
            Badge("Fuel saver", "5 trips in a row with eco score 90 or more", eco >= 5, "Best run: $eco"),
            Badge("Sees it coming", "5 trips in a row where 80% of slow-downs started by lifting off early", anticipation >= 5, "Best run: $anticipation"),
            Badge("Getting better", "Overall score up 5 points or more on the week before", improved, if (weeks.size >= 2) "This week ${weeks.last().overall}, last week ${weeks[weeks.size - 2].overall}" else "Needs two weeks of trips"),
            Badge("1,000 km coached", "Drive 1,000 km with the coach", km >= 1_000, "%.0f km so far".format(km)),
        )
    }
}
