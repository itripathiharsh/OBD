package com.autopilot.obd.telemetry.repository

import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.database.dao.SupportedPidDao
import com.autopilot.obd.database.dao.TelemetryDao
import com.autopilot.obd.database.entities.SupportedPidEntity
import com.autopilot.obd.database.entities.TelemetryEntity
import com.autopilot.obd.telemetry.pid.PidRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Buffered telemetry persistence.
 *
 * High-frequency sensor updates must not become high-frequency database writes: the scheduler emits
 * several readings per second per PID. [TelemetryWriter] batches samples and writes at most once per
 * [flushIntervalMs], and it samples (rather than logs every value) per PID.
 */
class TelemetryRepository(
    private val telemetryDao: TelemetryDao,
    private val supportedPidDao: SupportedPidDao,
    private val scope: CoroutineScope,
) {
    private val writer = TelemetryWriter(telemetryDao, scope)

    fun start(vehicleId: Long) = writer.start(vehicleId)
    suspend fun stop() = writer.stop()

    fun offer(reading: SensorReading) = writer.offer(reading)

    suspend fun saveSupportedPids(vehicleId: Long, pids: Set<Int>) {
        supportedPidDao.deleteFor(vehicleId)
        if (pids.isEmpty()) return
        val now = System.currentTimeMillis()
        supportedPidDao.insertAll(
            pids.mapNotNull { pid ->
                val definition = PidRegistry.find(pid) ?: return@mapNotNull null
                SupportedPidEntity(
                    vehicleId = vehicleId,
                    pid = pid,
                    name = definition.name,
                    unit = definition.unit,
                    category = definition.category.label,
                    discoveredMs = now,
                )
            },
        )
    }

    suspend fun supportedPidEntities(vehicleId: Long): List<SupportedPidEntity> =
        supportedPidDao.forVehicle(vehicleId)

    suspend fun samplesInRange(vehicleId: Long, fromMs: Long, toMs: Long): List<TelemetryEntity> =
        telemetryDao.range(vehicleId, fromMs, toMs)

    suspend fun pruneOlderThan(beforeMs: Long): Int = telemetryDao.deleteOlderThan(beforeMs)

    suspend fun count(): Int = telemetryDao.count()

    companion object {
        /** Raw telemetry retention: 30 days. Diagnostic scans are retained far longer. */
        const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000
        /** One stored sample per PID per interval keeps history useful without huge databases. */
        const val SAMPLE_INTERVAL_MS = 1_000L
    }
}

class TelemetryWriter(
    private val dao: TelemetryDao,
    private val scope: CoroutineScope,
) {
    private val channel = Channel<SensorReading>(capacity = 512)
    private val lastWrite = ConcurrentHashMap<Int, Long>()
    private var job: kotlinx.coroutines.Job? = null

    @Volatile
    private var vehicleId: Long = 0

    fun start(vehicleId: Long) {
        this.vehicleId = vehicleId
        if (job?.isActive == true) return
        job = scope.launch {
            val batch = mutableListOf<TelemetryEntity>()
            var lastFlush = System.currentTimeMillis()
            try {
                while (isActive) {
                    val reading = withTimeoutOrNull(FLUSH_INTERVAL_MS) { channel.receive() }
                    if (reading != null) enqueue(reading, batch)
                    val now = System.currentTimeMillis()
                    if (batch.isNotEmpty() && (batch.size >= 48 || now - lastFlush >= FLUSH_INTERVAL_MS)) {
                        runCatching { dao.insertAll(batch.toList()) }
                        batch.clear()
                        lastFlush = now
                    }
                }
            } finally {
                // Persist what was buffered even when the writer is cancelled by stop().
                // Drain whatever is still queued so the final seconds of a session are not lost.
                withContext(NonCancellable) {
                    while (true) {
                        val pending = channel.tryReceive().getOrNull() ?: break
                        enqueue(pending, batch)
                    }
                    if (batch.isNotEmpty()) runCatching { dao.insertAll(batch.toList()) }
                    batch.clear()
                }
            }
        }
    }

    private fun enqueue(reading: SensorReading, batch: MutableList<TelemetryEntity>): Boolean {
        val value = reading.value ?: return false
        if (reading.status != DataStatus.AVAILABLE && reading.status != DataStatus.STALE) return false
        if (vehicleId == 0L) return false
        val last = lastWrite[reading.pid] ?: 0L
        if (reading.timestampMs - last < TelemetryRepository.SAMPLE_INTERVAL_MS) return false
        lastWrite[reading.pid] = reading.timestampMs
        batch += TelemetryEntity(
            vehicleId = vehicleId,
            pid = reading.pid,
            value = value,
            unit = reading.unit,
            status = reading.status.name,
            source = reading.source.name,
            timestampMs = reading.timestampMs,
        )
        return true
    }

    fun offer(reading: SensorReading) {
        channel.trySend(reading)
    }

    suspend fun stop() {
        val running = job
        job = null
        running?.cancelAndJoin()
        lastWrite.clear()
    }

    private companion object {
        const val FLUSH_INTERVAL_MS = 2_000L
    }
}
