package com.autopilot.obd.recording

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.LiveAnalyzer
import com.autopilot.obd.analysis.Sample
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.database.dao.RecordingDao
import com.autopilot.obd.database.entities.RecordingSampleEntity
import com.autopilot.obd.database.entities.RecordingSessionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Records every decoded sample between Start and Stop into Room, in batches.
 *
 * A foreground service keeps the process alive while recording, so a drive can be recorded with the
 * screen off. A dedicated [LiveAnalyzer] runs alongside, so the recording's summary is ready at Stop.
 */
class RecordingManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dao: RecordingDao,
) {
    data class State(
        val active: Boolean = false,
        val sessionId: Long? = null,
        val startedAtMs: Long = 0,
        val samples: Int = 0,
        val vehicleName: String? = null,
        val lastFinishedId: Long? = null,
        val message: String? = null,
        /** Started by a trip, not by the user. */
        val auto: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _live = MutableStateFlow<AnalysisSnapshot?>(null)
    /** Analysis of the current recording only (as opposed to the whole connection). */
    val live: StateFlow<AnalysisSnapshot?> = _live.asStateFlow()

    private val lock = Any()
    private val pending = ArrayList<RecordingSampleEntity>(256)
    private var analyzer: LiveAnalyzer? = null
    private var flushJob: Job? = null
    private val lifecycle = Mutex()
    private var lastPublish = 0L

    init {
        scope.launch { runCatching { dao.closeDangling() } }
    }

    suspend fun start(vehicleId: Long, vehicleName: String, source: String, fuel: FuelKind, displacementL: Double?, ethanolPct: Double = 0.0, auto: Boolean = false): Boolean =
        lifecycle.withLock {
            if (_state.value.active) return@withLock true
            val now = System.currentTimeMillis()
            val id = runCatching {
                dao.insertSession(
                    RecordingSessionEntity(
                        vehicleId = vehicleId,
                        vehicleName = vehicleName,
                        startedAtMs = now,
                        source = source,
                        fuelType = fuel.name,
                        displacementL = displacementL,
                        ethanolPct = ethanolPct,
                        auto = auto,
                    ),
                )
            }.getOrElse {
                _state.value = _state.value.copy(message = "Could not start recording: ${it.message}")
                return@withLock false
            }
            synchronized(lock) {
                pending.clear()
                analyzer = LiveAnalyzer(fuel, displacementL, ethanolPct)
            }
            _live.value = null
            _state.value = State(active = true, sessionId = id, startedAtMs = now, vehicleName = vehicleName, auto = auto)
            flushJob = scope.launch {
                while (isActive) {
                    delay(1_000)
                    flush(id)
                }
            }
            // A trip recording during a connection the drive service already keeps alive needs no second notification.
            // Starting from the background (widget) can be refused on some Android versions; recording still runs.
            if (!(auto && com.autopilot.obd.obd.services.DriveService.running)) {
                runCatching { ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java)) }
                    .onFailure { DiagnosticLog.w("Recording", "Foreground service not started: ${it.message}") }
            }
            RecordingWidget.refresh(context)
            DiagnosticLog.i("Recording", "Started recording $id")
            true
        }

    /** Called for every new sample; cheap and non-blocking. */
    fun offer(sample: Sample) {
        val st = _state.value
        val id = st.sessionId ?: return
        if (!st.active) return
        var snapshot: AnalysisSnapshot? = null
        synchronized(lock) {
            pending += RecordingSampleEntity(sessionId = id, pid = sample.pid, timestampMs = sample.timestampMs, value = sample.value)
            val a = analyzer ?: return
            a.ingest(sample)
            if (sample.timestampMs - lastPublish >= 1_000) {
                lastPublish = sample.timestampMs
                snapshot = a.snapshot()
            }
        }
        snapshot?.let { _live.value = it }
    }

    private suspend fun flush(id: Long) {
        val batch = synchronized(lock) {
            if (pending.isEmpty()) return
            val copy = ArrayList(pending)
            pending.clear()
            copy
        }
        runCatching { dao.insertSamples(batch) }
            .onSuccess { _state.value = _state.value.copy(samples = _state.value.samples + batch.size) }
            .onFailure { DiagnosticLog.w("Recording", "Batch write failed: ${it.message}") }
    }

    suspend fun stop(): Long? = lifecycle.withLock {
        val st = _state.value
        val id = st.sessionId ?: return@withLock null
        if (!st.active) return@withLock null
        flushJob?.cancel()
        flushJob = null
        flush(id)
        val summary = synchronized(lock) { analyzer?.snapshot().also { analyzer = null } }
        val total = runCatching { dao.sampleCount(id) }.getOrDefault(_state.value.samples)
        runCatching {
            dao.finish(
                id = id,
                endedAt = System.currentTimeMillis(),
                samples = total,
                distanceKm = summary?.derived?.distanceKm,
                fuelUsedL = summary?.derived?.fuelUsedL,
                findings = summary?.findings?.count { it.severity.rank > 0 } ?: 0,
            )
        }
        _live.value = summary
        _state.value = State(lastFinishedId = id, message = "Recording saved ($total samples)")
        context.stopService(Intent(context, RecordingService::class.java))
        RecordingWidget.refresh(context)
        DiagnosticLog.i("Recording", "Stopped recording $id with $total samples")
        id
    }

    suspend fun delete(id: Long) {
        dao.deleteSamples(id)
        dao.deleteSession(id)
        dao.unlinkTrips(id)
    }

    /**
     * Removes the sensor data of trip recordings beyond the newest [keep]. The trips themselves, with their
     * figures and health values, stay. Returns how many recordings were removed.
     */
    suspend fun pruneTripRecordings(keep: Int): Int {
        val old = dao.tripRecordingsBeyond(keep.coerceAtLeast(1))
        old.forEach { delete(it) }
        if (old.isNotEmpty()) DiagnosticLog.i("Recording", "Removed ${old.size} old trip recordings")
        return old.size
    }

    fun observeSessions() = dao.observeSessions()

    suspend fun session(id: Long) = dao.session(id)

    suspend fun samples(id: Long) = dao.samples(id)

    /** Replays a stored recording through a fresh analyzer: same rules, same result as live. */
    suspend fun analyse(id: Long): Pair<AnalysisSnapshot, Map<Int, List<Pair<Long, Double>>>>? {
        val session = dao.session(id) ?: return null
        val rows = dao.samples(id)
        val analyzer = LiveAnalyzer(FuelKind.entries.firstOrNull { it.name == session.fuelType } ?: FuelKind.UNKNOWN, session.displacementL, session.ethanolPct ?: 0.0)
        val series = HashMap<Int, MutableList<Pair<Long, Double>>>()
        for (row in rows) {
            analyzer.ingest(Sample(row.pid, row.timestampMs, row.value))
            series.getOrPut(row.pid) { ArrayList() } += row.timestampMs to row.value
        }
        return analyzer.snapshot() to series
    }
}
