package com.autopilot.obd.telemetry.scheduler

import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.telemetry.models.TelemetrySnapshot
import com.autopilot.obd.telemetry.pid.PidDefinition
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.telemetry.pid.PollPriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Priority-aware polling loop.
 *
 * Design rules:
 *  - Only PIDs the vehicle actually supports are polled (from PID discovery bitmaps).
 *  - HIGH priority PIDs (RPM, speed, load, coolant, voltage) are polled every cycle.
 *  - MEDIUM PIDs are interleaved, LOW PIDs are sampled on a slower rotation.
 *  - The loop adapts: when the adapter is slow (high average latency) or many PIDs are supported,
 *    the cycle budget shrinks and low-priority PIDs are sampled less often. This prevents command
 *    congestion on slow K-line vehicles and cheap clones.
 *  - Data acquisition frequency is independent of UI refresh: the [readings] state flow is updated
 *    as samples arrive, while screens use their own frame clock for animation.
 */
class TelemetryScheduler(
    private val client: Elm327Client,
    private val source: DataSource = DataSource.LIVE,
) {
    private val _readings = MutableStateFlow<Map<Int, SensorReading>>(emptyMap())
    val readings: StateFlow<Map<Int, SensorReading>> = _readings.asStateFlow()

    private val _snapshots = MutableSharedFlow<TelemetrySnapshot>(extraBufferCapacity = 32)
    val snapshots: SharedFlow<TelemetrySnapshot> = _snapshots.asSharedFlow()

    private val _schedulerStats = MutableStateFlow(SchedulerStats())
    val stats: StateFlow<SchedulerStats> = _schedulerStats.asStateFlow()

    private var job: Job? = null
    private var supported: Set<Int> = emptySet()
    private val lastSampleMs = ConcurrentHashMap<Int, Long>()
    private val consecutiveFailures = ConcurrentHashMap<Int, Int>()

    /** PIDs the user pinned; they are polled with MEDIUM priority even if normally LOW. */
    private var pinned: Set<Int> = emptySet()

    fun setPinnedPids(pids: Set<Int>) {
        pinned = pids
    }

    fun configure(supportedPids: Set<Int>, definitions: List<PidDefinition> = PidRegistry.all()) {
        supported = supportedPids.filter { PidRegistry.find(it) != null }.toSet()
        DiagnosticLog.i("Scheduler", "Configured with ${supported.size} supported PIDs")
    }

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            DiagnosticLog.i("Scheduler", "Telemetry loop started (${source.label})")
            var cycle = 0
            while (isActive) {
                val began = System.currentTimeMillis()
                try {
                    pollCycle(cycle)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    DiagnosticLog.w("Scheduler", "Polling cycle error: ${t.message}")
                    _schedulerStats.value = _schedulerStats.value.copy(lastError = t.message)
                    delay(500)
                }
                cycle++
                val elapsed = System.currentTimeMillis() - began
                val target = cycleIntervalMs()
                val sleep = (target - elapsed).coerceAtLeast(30L)
                _schedulerStats.value = _schedulerStats.value.copy(
                    cycleCount = _schedulerStats.value.cycleCount + 1,
                    lastCycleMs = elapsed,
                    targetCycleMs = target,
                )
                delay(sleep)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /**
     * Cycle budget: aim for roughly 4-6 Hz overall polling. With a slow adapter we extend the cycle
     * so we do not queue up commands faster than the ECU can answer.
     */
    private fun cycleIntervalMs(): Long {
        val latency = client.queue.stats.value.averageLatencyMs
        val supportedCount = supported.size.coerceAtLeast(1)
        val base = when {
            latency > 300 -> 900L
            latency > 180 -> 650L
            latency > 90 -> 420L
            else -> 260L
        }
        val congestion = (supportedCount / 12).coerceAtMost(3) * 60L
        return (base + congestion).coerceIn(200L, 1_500L)
    }

    private suspend fun pollCycle(cycle: Int) {
        val now = System.currentTimeMillis()
        val definitions = supported.mapNotNull { PidRegistry.find(it) }
        if (definitions.isEmpty()) {
            delay(500)
            return
        }

        val high = definitions.filter { it.priority == PollPriority.HIGH }
        val medium = definitions.filter { it.priority == PollPriority.MEDIUM || (it.pid in pinned && it.priority == PollPriority.LOW) }
        val low = definitions.filter { it.priority == PollPriority.LOW && it.pid !in pinned }

        val due = mutableListOf<PidDefinition>()
        due += high
        // Medium PIDs: at most 4 per cycle, rotating.
        val mediumSlice = if (medium.isEmpty()) emptyList() else rotate(medium, 4, cycle)
        due += mediumSlice
        // Low PIDs: one every second cycle, at most 2 per cycle.
        if (cycle % 2 == 0) {
            due += rotate(low, 2, cycle / 2)
        }

        for (definition in due.distinctBy { it.pid }) {
            val last = lastSampleMs[definition.pid] ?: 0L
            if (now - last < definition.intervalMs) continue
            pollPid(definition)
            lastSampleMs[definition.pid] = System.currentTimeMillis()
        }

        _snapshots.tryEmit(
            TelemetrySnapshot(
                timestampMs = System.currentTimeMillis(),
                readings = _readings.value,
                source = source,
            ),
        )
    }

    private fun <T> rotate(items: List<T>, count: Int, cycle: Int): List<T> {
        if (items.isEmpty()) return emptyList()
        if (items.size <= count) return items
        val start = (cycle * count) % items.size
        return (0 until count).map { items[(start + it) % items.size] }
    }

    private suspend fun pollPid(definition: PidDefinition) {
        val started = System.currentTimeMillis()
        try {
            val bytes = client.queryPid(definition.pid, timeoutMs = (definition.intervalMs + 2_500).coerceAtLeast(1_500))
            val value = definition.decoder(bytes)
            consecutiveFailures.remove(definition.pid)
            val reading = SensorReading(
                pid = definition.pid,
                name = definition.name,
                value = value,
                unit = definition.unit,
                status = if (value == null) DataStatus.ERROR else DataStatus.AVAILABLE,
                source = source,
                raw = "%02X".format(definition.pid) + " " + bytes.joinToString(" ") { "%02X".format(it) },
                timestampMs = started,
                decimals = definition.decimals,
            )
            _readings.update { it + (definition.pid to reading) }
            _schedulerStats.value = _schedulerStats.value.copy(
                successfulPolls = _schedulerStats.value.successfulPolls + 1,
                lastPollLatencyMs = started.let { System.currentTimeMillis() - it },
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val error = (t as? ObdException)?.error
            val failures = (consecutiveFailures[definition.pid] ?: 0) + 1
            consecutiveFailures[definition.pid] = failures
            val status = when {
                error is ObdError.NoData || error is ObdError.UnsupportedCommand -> DataStatus.UNSUPPORTED
                failures >= 3 -> DataStatus.ERROR
                else -> DataStatus.STALE
            }
            val existing = _readings.value[definition.pid]
            val reading = SensorReading(
                pid = definition.pid,
                name = definition.name,
                value = if (status == DataStatus.STALE) existing?.value else null,
                unit = definition.unit,
                status = status,
                source = source,
                raw = existing?.raw ?: "",
                timestampMs = existing?.timestampMs ?: started,
                decimals = definition.decimals,
            )
            _readings.update { it + (definition.pid to reading) }
            _schedulerStats.value = _schedulerStats.value.copy(
                failedPolls = _schedulerStats.value.failedPolls + 1,
                lastError = error?.userMessage ?: t.message,
            )
            // Three consecutive failures usually means the PID is not supported after all (or the link
            // dropped). Drop it from rotation instead of spamming the bus.
            if (status == DataStatus.UNSUPPORTED || failures >= 3) {
                supported = supported - definition.pid
                DiagnosticLog.w("Scheduler", "Dropping PID %02X from rotation after %d failures".format(definition.pid, failures))
            }
        }
    }

    /** Marks readings older than [staleAfterMs] as stale; called by the UI so freshness is honest. */
    fun refreshFreshness(staleAfterMs: Long = 3_000) {
        val now = System.currentTimeMillis()
        _readings.update { map ->
            map.mapValues { (_, reading) ->
                if (reading.timestampMs > 0 && now - reading.timestampMs > staleAfterMs &&
                    reading.status == DataStatus.AVAILABLE
                ) {
                    reading.copy(status = DataStatus.STALE)
                } else {
                    reading
                }
            }
        }
    }
}

data class SchedulerStats(
    val cycleCount: Long = 0,
    val successfulPolls: Long = 0,
    val failedPolls: Long = 0,
    val lastCycleMs: Long = 0,
    val targetCycleMs: Long = 0,
    val lastPollLatencyMs: Long = 0,
    val lastError: String? = null,
)
