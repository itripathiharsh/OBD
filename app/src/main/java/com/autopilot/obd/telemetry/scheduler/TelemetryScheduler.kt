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
import kotlinx.coroutines.sync.withLock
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
    /** True while the link is being rebuilt. Polling then would mix requests into the adapter's setup. */
    private val isPaused: () -> Boolean = { false },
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
                if (isPaused()) { delay(200); continue }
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
                val sleep = (target - elapsed).coerceAtLeast(MIN_GAP_MS)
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
     * Minimum gap between cycles. Throughput is dominated by adapter round trips (one command at a
     * time), so we never add idle time on top of them; the work budget below bounds each cycle.
     */
    private fun cycleIntervalMs(): Long = MIN_GAP_MS

    /** Zero budget = one command per iteration, re-ranked every time, so RPM and speed are revisited as often as the adapter allows. */
    private val cycleBudgetMs = 0L

    /** Earliest time a PID that failed may be retried, so one bad answer never removes it for good. */
    private val retryAt = ConcurrentHashMap<Int, Long>()

    /** When RPM last rose above 400; drives the fast voltage rate around engine start (see [PollTiers]). */
    @Volatile private var engineStartedAtMs: Long? = null

    private fun currentRpm(): Double? = _readings.value[0x0C]?.takeIf { it.status == DataStatus.AVAILABLE }?.value

    private fun effectiveIntervalMs(definition: PidDefinition, now: Long = System.currentTimeMillis()): Long =
        PollTiers.intervalMs(definition.pid, currentRpm(), engineStartedAtMs, now, definition.pid in pinned)

    private fun weight(definition: PidDefinition): Double = PollTiers.weight(definition.pid, definition.pid in pinned)

    private fun trackEngineState(pid: Int, value: Double?) {
        if (pid != 0x0C || value == null) return
        if (value > 400) { if (engineStartedAtMs == null) engineStartedAtMs = System.currentTimeMillis() }
        else if (value < 100) engineStartedAtMs = null
    }

    private suspend fun pollCycle(cycle: Int) {
        val now = System.currentTimeMillis()
        val definitions = supported.mapNotNull { PidRegistry.find(it) }
        if (definitions.isEmpty()) {
            delay(500)
            return
        }

        // Most overdue (weighted by importance) first; stop when this cycle's time budget is spent.
        val due = definitions
            .filter { (retryAt[it.pid] ?: 0L) <= now }
            .map { it to ((now - (lastSampleMs[it.pid] ?: 0L)).toDouble() / effectiveIntervalMs(it, now)) }
            .filter { it.second >= 1.0 }
            .sortedByDescending { (definition, overdue) -> overdue * weight(definition) }

        val began = System.currentTimeMillis()
        for ((definition, _) in due) {
            if (System.currentTimeMillis() - began > cycleBudgetMs) break
            pollPid(definition)
            lastSampleMs[definition.pid] = System.currentTimeMillis()
        }
        if (due.isEmpty()) delay(40)

        _snapshots.tryEmit(
            TelemetrySnapshot(
                timestampMs = System.currentTimeMillis(),
                readings = _readings.value,
                source = source,
            ),
        )
    }



    /** Held for each poll; [exclusive] takes it so a caller can change adapter settings (e.g. headers) safely. */
    private val gate = kotlinx.coroutines.sync.Mutex()

    suspend fun <T> exclusive(block: suspend () -> T): T = gate.withLock { block() }

    private suspend fun pollPid(definition: PidDefinition) = gate.withLock { pollPidLocked(definition) }

    private suspend fun pollPidLocked(definition: PidDefinition) {
        if (isPaused()) return
        val started = System.currentTimeMillis()
        try {
            val bytes = client.queryPid(definition.pid, timeoutMs = if (definition.priority == PollPriority.HIGH) 1_500L else 2_500L)
            val value = definition.decoder(bytes)
            consecutiveFailures.remove(definition.pid)
            retryAt.remove(definition.pid)
            val reading = SensorReading(
                pid = definition.pid,
                name = definition.name,
                value = value,
                unit = definition.unit,
                status = when {
                    value != null -> DataStatus.AVAILABLE
                    // "A0; ..." values sit behind a sensor-fitted bit: null means not fitted, not an error.
                    // PID 83 also answers "fitted, but no result yet" while the sensor warms up.
                    definition.pid == 0x83 && bytes.isNotEmpty() && bytes[0] and 0x11 == 0x11 -> DataStatus.UNAVAILABLE
                    SUPPORT_BIT.containsMatchIn(definition.formula) -> DataStatus.UNSUPPORTED
                    else -> DataStatus.ERROR
                },
                source = source,
                raw = "%02X".format(definition.pid) + " " + bytes.joinToString(" ") { "%02X".format(it) },
                timestampMs = started,
                decimals = definition.decimals,
            )
            trackEngineState(definition.pid, value)
            // Secondary values of a multi-value PID come from the same answer: no extra requests.
            val extra = PidRegistry.children(definition.pid).associate { child ->
                val v = child.decoder(bytes)
                child.pid to reading.copy(
                    pid = child.pid, name = child.name, value = v, unit = child.unit, decimals = child.decimals,
                    // A null here means the vehicle did not fit that sensor (its support bit is clear).
                    status = if (v == null) DataStatus.UNSUPPORTED else DataStatus.AVAILABLE,
                )
            }
            _readings.update { it + (definition.pid to reading) + extra }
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
                error is ObdError.UnsupportedCommand -> DataStatus.UNSUPPORTED
                error is ObdError.NoData -> DataStatus.UNAVAILABLE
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
            // Values that share this answer failed with it.
            val children = PidRegistry.children(definition.pid).mapNotNull { _readings.value[it.pid] }
                .filter { it.status.isUsable }
                .associate { it.pid to it.copy(status = status, value = if (status == DataStatus.STALE) it.value else null) }
            _readings.update { it + (definition.pid to reading) + children }
            _schedulerStats.value = _schedulerStats.value.copy(
                failedPolls = _schedulerStats.value.failedPolls + 1,
                lastError = error?.userMessage ?: t.message,
            )
            // Never remove a PID permanently from one bad answer: engine-off, a busy bus or a dropped
            // frame all return NO DATA temporarily. Back off instead, so the bus is not spammed.
            val backoff = when {
                status == DataStatus.UNSUPPORTED -> 60_000L
                failures >= 6 -> 15_000L
                failures >= 3 -> 5_000L
                else -> 1_000L
            }
            retryAt[definition.pid] = System.currentTimeMillis() + backoff
            if (failures == 3) {
                DiagnosticLog.w("Scheduler", "PID %02X failing (%d in a row); retrying every %d s".format(definition.pid, failures, backoff / 1000))
            }
        }
    }

    /** Marks readings older than [staleAfterMs] as stale; called every 2 s by the session. */
    fun refreshFreshness(staleAfterMs: Long = 3_000) {
        val now = System.currentTimeMillis()
        _readings.update { map ->
            map.mapValues { (_, reading) ->
                // Slow-tier PIDs are only refreshed every 10 s; stale means three missed refreshes.
                val limit = maxOf(staleAfterMs, 3 * PollTiers.tierOf(reading.pid).intervalMs)
                if (reading.timestampMs > 0 && now - reading.timestampMs > limit &&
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

private const val MIN_GAP_MS = 5L
private val SUPPORT_BIT = Regex("""^A\d\b""")
