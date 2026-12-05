package com.autopilot.obd.telemetry.models

import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.SensorReading

/** Immutable view of all known readings at one instant. */
data class TelemetrySnapshot(
    val timestampMs: Long,
    val readings: Map<Int, SensorReading>,
    val source: DataSource,
) {
    fun value(pid: Int): Double? = readings[pid]?.value

    companion object {
        val Empty = TelemetrySnapshot(0, emptyMap(), DataSource.LIVE)
    }
}

/** Rolling buffer used for charts and CSV export without hammering the database. */
class TelemetryBuffer(private val capacityPerPid: Int = 900) {

    private val series = LinkedHashMap<Int, ArrayDeque<Pair<Long, Double>>>()

    @Synchronized
    fun append(readings: Collection<SensorReading>) {
        for (reading in readings) {
            val value = reading.value ?: continue
            val deque = series.getOrPut(reading.pid) { ArrayDeque(capacityPerPid) }
            deque.addLast(reading.timestampMs to value)
            while (deque.size > capacityPerPid) deque.removeFirst()
        }
    }

    @Synchronized
    fun series(pid: Int): List<Pair<Long, Double>> = series[pid]?.toList() ?: emptyList()

    @Synchronized
    fun all(): Map<Int, List<Pair<Long, Double>>> = series.mapValues { it.value.toList() }

    @Synchronized
    fun clear() = series.clear()

    @Synchronized
    fun size(): Int = series.values.sumOf { it.size }

    /** Returns the window between [fromMs] and now, useful for the CSV time-range export. */
    @Synchronized
    fun window(fromMs: Long): Map<Int, List<Pair<Long, Double>>> =
        series.mapValues { (_, deque) -> deque.filter { it.first >= fromMs } }
}
