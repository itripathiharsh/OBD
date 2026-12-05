package com.autopilot.obd.obd.commands

import com.autopilot.obd.core.logging.DiagnosticLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

data class QueueStats(
    val completed: Long = 0,
    val failures: Long = 0,
    val timeouts: Long = 0,
    val averageLatencyMs: Long = 0,
    val lastLatencyMs: Long = 0,
    val queued: Int = 0,
    val peakQueued: Int = 0,
)

/**
 * Serialises every command sent to a single ELM327 serial link.
 *
 * A serial ELM327 can only process one request at a time; sending a second command while the first
 * is still waiting for the ECU corrupts responses. Every transport funnels through here, with a hard
 * per-command timeout so a silent adapter can never wedge the polling loop.
 *
 * The queue is intentionally simple (mutex, FIFO) because adaptive scheduling happens in the
 * telemetry scheduler, not here. [stats] exposes latency so the scheduler can back off when the
 * adapter is slow.
 */
class CommandQueue(
    private val defaultTimeoutMs: Long = 4_000,
    private val onTimeout: (() -> Unit)? = null,
) {
    private val mutex = Mutex()
    private val _stats = MutableStateFlow(QueueStats())
    val stats: StateFlow<QueueStats> = _stats.asStateFlow()

    var currentTimeoutMs: Long = defaultTimeoutMs
        set(value) {
            field = value.coerceIn(500L, 30_000L)
        }

    private var queued = 0
    private var peakQueued = 0
    private var latencySum = 0L
    private var latencySamples = 0L

    /**
     * Runs [block] with exclusive access to the adapter.
     *
     * Throws [TimeoutCancellationException] when the command exceeds [timeoutMs]; callers map that to
     * [com.autopilot.obd.core.errors.ObdError.Timeout].
     */
    suspend fun <T> execute(
        command: String,
        timeoutMs: Long = currentTimeoutMs,
        block: suspend () -> T,
    ): T {
        queued++
        peakQueued = maxOf(peakQueued, queued)
        _stats.value = _stats.value.copy(queued = queued, peakQueued = peakQueued)
        val start = System.currentTimeMillis()
        try {
            return mutex.withLock {
                val result = withTimeout(timeoutMs) { block() }
                val elapsed = System.currentTimeMillis() - start
                recordLatency(elapsed)
                result
            }
        } catch (t: TimeoutCancellationException) {
            onTimeout?.invoke()
            _stats.value = _stats.value.copy(timeouts = _stats.value.timeouts + 1, failures = _stats.value.failures + 1)
            DiagnosticLog.w("CommandQueue", "Timeout after ${timeoutMs}ms: $command")
            throw t
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            _stats.value = _stats.value.copy(failures = _stats.value.failures + 1)
            DiagnosticLog.w("CommandQueue", "Command failed: $command (${t.message})")
            throw t
        } finally {
            queued--
            _stats.value = _stats.value.copy(queued = queued)
        }
    }

    private fun recordLatency(elapsed: Long) {
        latencySum += elapsed
        latencySamples++
        _stats.value = _stats.value.copy(
            completed = _stats.value.completed + 1,
            lastLatencyMs = elapsed,
            averageLatencyMs = if (latencySamples == 0L) elapsed else latencySum / latencySamples,
        )
    }

    /** Called by the connection manager when a fresh link is established. */
    fun resetStats() {
        latencySum = 0
        latencySamples = 0
        queued = 0
        peakQueued = 0
        _stats.value = QueueStats()
    }
}
