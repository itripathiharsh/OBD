package com.autopilot.obd.obd.services

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.TripSignalsCollector
import com.autopilot.obd.analysis.LiveAnalyzer
import com.autopilot.obd.analysis.Sample
import com.autopilot.obd.diagnostics.monitor.MonitorTestReport
import com.autopilot.obd.diagnostics.monitor.MonitorTestService
import com.autopilot.obd.diagnostics.vehicleinfo.VehicleInfoReport
import com.autopilot.obd.diagnostics.vehicleinfo.VehicleInfoService
import com.autopilot.obd.diagnostics.readiness.ReadinessDecoder
import com.autopilot.obd.communication.adapter.ConnectionManager
import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.ObdProtocol
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.database.entities.ConnectionHistoryEntity
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.DtcService
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.telemetry.models.TelemetryBuffer
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.telemetry.scheduler.SchedulerStats
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.telemetry.scheduler.TelemetryScheduler
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.vehicle.profiles.SettingsRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import com.autopilot.obd.analysis.HealthReport
import com.autopilot.obd.analysis.HealthScore
import com.autopilot.obd.coaching.CoachState
import com.autopilot.obd.coaching.DrivingCoach
import com.autopilot.obd.coaching.TripLogger
import com.autopilot.obd.coaching.TripReport
import com.autopilot.obd.coaching.VoiceCoach
import com.autopilot.obd.database.dao.SpecDao
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.vehicle.profiles.AppSettings
import com.autopilot.obd.vehicle.specs.Aspiration
import com.autopilot.obd.vehicle.specs.CatalogEntry
import com.autopilot.obd.vehicle.specs.SpecSource
import com.autopilot.obd.vehicle.specs.Transmission
import com.autopilot.obd.vehicle.specs.VehicleDnaService
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.autopilot.obd.core.common.DataStatus

/**
 * The active diagnostic session: the single owner of "what is connected right now".
 *
 * Screens observe this controller for readings, PID support, protocol and diagnostics; they never
 * touch a socket or send an ELM327 command themselves.
 */
class ObdSessionController(
    private val scope: CoroutineScope,
    private val recordingManager: com.autopilot.obd.recording.RecordingManager,
    private val connectionManager: ConnectionManager,
    private val vehicleRepository: VehicleRepository,
    private val telemetryRepository: TelemetryRepository,
    private val settings: SettingsRepository,
    private val dna: VehicleDnaService,
    private val voice: VoiceCoach? = null,
    private val specDao: SpecDao? = null,
    private val motion: com.autopilot.obd.coaching.PhoneMotion? = null,
) {
    val connectionState: StateFlow<ConnectionState> = connectionManager.state

    // ---------------------------------------------------------------- vehicle DNA, coach, trips

    private val _specs = MutableStateFlow<VehicleSpecs?>(null)
    /** Specs of the active vehicle (cached per profile; see [VehicleDnaService]). */
    val specs: StateFlow<VehicleSpecs?> = _specs.asStateFlow()

    private val coach = DrivingCoach()
    private val _coach = MutableStateFlow(CoachState())
    val coachState: StateFlow<CoachState> = _coach.asStateFlow()

    private val tripLogger = TripLogger()

    // ---------------------------------------------------------------- gears

    /** Gears of the active car, learned across all its drives. */
    private var gearLearner = com.autopilot.obd.coaching.GearLearner()
    private var gearVehicle = 0L
    private var gearsSavedAtS = 0.0
    private var gearsRefreshedMs = 0L
    private var lastRpmSample: Sample? = null
    private val _gears = MutableStateFlow(com.autopilot.obd.coaching.GearProfile(emptyList()))
    val gears: StateFlow<com.autopilot.obd.coaching.GearProfile> = _gears.asStateFlow()
    private val _gearSeconds = MutableStateFlow(0.0)
    /** Seconds of steady driving the gear learning has seen for this car. */
    val gearSeconds: StateFlow<Double> = _gearSeconds.asStateFlow()

    val phoneHasGyro: Boolean get() = motion?.hasGyro == true
    val phoneHasBarometer: Boolean get() = motion?.hasBarometer == true

    private fun loadGears(id: Long) {
        if (id == gearVehicle) return
        scope.launch {
            val stored = runCatching { specDao?.gearProfile(id) }.getOrNull()
            synchronized(ingestLock) {
                gearVehicle = id
                gearLearner = com.autopilot.obd.coaching.GearLearner(com.autopilot.obd.coaching.GearLearner.decode(stored?.histogram))
                gearsSavedAtS = gearLearner.totalSeconds()
                publishGears()
            }
        }
    }

    /** Must hold [ingestLock]. */
    private fun publishGears() {
        val profile = gearLearner.profile()
        _gears.value = profile
        _gearSeconds.value = gearLearner.totalSeconds()
        coach.setGears(profile)
    }

    private fun saveGears() {
        val id = gearVehicle
        if (id == 0L) return
        val text = synchronized(ingestLock) { gearsSavedAtS = gearLearner.totalSeconds(); com.autopilot.obd.coaching.GearLearner.encode(gearLearner.export()) }
        scope.launch { runCatching { specDao?.upsertGearProfile(com.autopilot.obd.database.entities.GearProfileEntity(id, text, System.currentTimeMillis())) } }
    }

    /** Forget the learned gears of the active car (after a gearbox or tyre-size change). */
    fun resetGears() {
        val id = gearVehicle
        synchronized(ingestLock) { gearLearner = com.autopilot.obd.coaching.GearLearner(); gearsSavedAtS = 0.0; publishGears() }
        if (id != 0L) scope.launch { runCatching { specDao?.deleteGearProfile(id) } }
    }

    /** Pairs rpm and speed read close together and feeds them to the gear learning. Must hold [ingestLock]. */
    private fun learnGears(sample: Sample) {
        if (sample.pid == 0x0C) { lastRpmSample = sample; return }
        val rpm = lastRpmSample ?: return
        if (kotlin.math.abs(sample.timestampMs - rpm.timestampMs) > com.autopilot.obd.coaching.SkillCoach.PAIR_WINDOW_MS) return
        gearLearner.add(sample.timestampMs, sample.value, rpm.value)
        val now = sample.timestampMs
        if (now - gearsRefreshedMs >= 20_000) {
            gearsRefreshedMs = now
            publishGears()
            if (gearLearner.totalSeconds() - gearsSavedAtS >= 60) saveGears()
        }
    }
    private val _lastTrip = MutableStateFlow<TripEntity?>(null)
    /** The most recent automatically logged trip in this app session (for the report card). */
    val lastTrip: StateFlow<TripEntity?> = _lastTrip.asStateFlow()
    private val _tripActive = MutableStateFlow(false)
    val tripActive: StateFlow<Boolean> = _tripActive.asStateFlow()
    private val _tripStart = MutableStateFlow<Long?>(null)
    /** Start time of the running trip (the trip's id together with the car), for the GPS route. */
    val tripStart: StateFlow<Long?> = _tripStart.asStateFlow()

    private val _health = MutableStateFlow(HealthReport(null, emptyList()))
    val health: StateFlow<HealthReport> = _health.asStateFlow()

    private val _benchmark = MutableStateFlow<AdapterBenchmark.Result?>(null)
    val benchmark: StateFlow<AdapterBenchmark.Result?> = _benchmark.asStateFlow()

    private var specsJob: Job? = null
    @Volatile private var appSettings = AppSettings()

    init {
        scope.launch { settings.settings.collect { s -> appSettings = s; voice?.enabled = s.voiceCoaching; voice?.imperial = s.unitSystem == "IMPERIAL"; voice?.muted = s.voiceMuted; if (!s.phoneSensors) motion?.stop() } }
        // A trip still marked as running belongs to an app run that Android ended.
        scope.launch { runCatching { specDao?.closeUnfinishedTrips() } }
        coach.listener = { event -> voice?.speak(event) }
    }

    /** Follows the stored specs of [id], so edits from any screen reconfigure analysis immediately. */
    private fun followSpecs(id: Long) {
        specsJob?.cancel()
        specsJob = scope.launch {
            loadGears(id)
            dna.observe(id).collect { s ->
                _specs.value = s
                configureAnalyzer(_session.value.vehicle)
                if (s != null) syncProfile(id, s)
            }
        }
    }

    /** Keeps the older vehicle-profile fields (used by reports and history) in step with the specs. */
    private suspend fun syncProfile(id: Long, s: VehicleSpecs) {
        val v = vehicleRepository.findVehicle(id) ?: return
        val autoName = v.name.startsWith("Vehicle ") || v.name == "Unidentified vehicle"
        val name = if (autoName && s.make != null && s.model != null) s.title else v.name
        val engine = s.displacementCc?.let { "$it cc" } ?: v.engine
        val fuel = s.fuel.takeIf { it != FuelKind.UNKNOWN }?.label ?: v.fuelType
        if (name != v.name || s.make != v.manufacturer || s.model != v.model || s.year != v.modelYear || fuel != v.fuelType || engine != v.engine) {
            vehicleRepository.updateProfile(id, name, s.make ?: v.manufacturer, s.model ?: v.model, s.year ?: v.modelYear, fuel, engine)
            val updated = vehicleRepository.findVehicle(id)
            if (updated != null && _session.value.vehicle?.id == id) _session.update { cur -> cur.copy(vehicle = updated) }
        }
    }

    private val _session = MutableStateFlow(SessionState())
    val session: StateFlow<SessionState> = _session.asStateFlow()

    private val _readings = MutableStateFlow<Map<Int, SensorReading>>(emptyMap())
    val readings: StateFlow<Map<Int, SensorReading>> = _readings.asStateFlow()

    private val _schedulerStats = MutableStateFlow(SchedulerStats())
    val schedulerStats: StateFlow<SchedulerStats> = _schedulerStats.asStateFlow()

    private val _capability = MutableStateFlow<AdapterCapability.Report?>(null)
    /** What the connected adapter is good enough for. Null when not connected or in the demo. */
    val capability: StateFlow<AdapterCapability.Report?> = _capability.asStateFlow()
    private var lastSpeedStamp = 0L
    private var speedGapMs: Double? = null

    /** Rolling typical gap between new speed readings, for [AdapterCapability]. */
    private fun trackSpeedGap(map: Map<Int, SensorReading>) {
        val t = map[0x0D]?.takeIf { it.status == DataStatus.AVAILABLE }?.timestampMs ?: return
        if (t <= lastSpeedStamp) return
        if (lastSpeedStamp > 0) {
            val gap = (t - lastSpeedStamp).toDouble().coerceAtMost(10_000.0)
            speedGapMs = speedGapMs?.let { it * 0.8 + gap * 0.2 } ?: gap
        }
        lastSpeedStamp = t
    }

    private fun refreshCapability() {
        val s = _session.value
        if (s.isDemo || !s.connectionState.isConnected) { _capability.value = null; return }
        val stats = _schedulerStats.value
        val report = AdapterCapability.assess(
            AdapterCapability.Input(
                firmware = s.adapterInfo?.firmware,
                initWarnings = s.warnings,
                polls = stats.successfulPolls,
                failedPolls = stats.failedPolls,
                averageLatencyMs = connectionManager.client?.averageLatencyMs(),
                speedGapMs = speedGapMs?.toLong()?.takeIf { 0x0D in s.supportedPids || s.supportedPids.isEmpty() },
                benchmark = _benchmark.value,
            ),
        )
        _capability.value = report
        val gearLevel = report.state(AdapterCapability.Feature.GEAR_SHIFTS).level
        synchronized(ingestLock) {
            coach.skills.shiftTiming = gearLevel != AdapterCapability.Level.OFF
            coach.skills.revMatching = gearLevel == AdapterCapability.Level.ON
        }
    }

    private var scheduler: TelemetryScheduler? = null
    private var telemetryJob: Job? = null
    private var statsJob: Job? = null
    private val buffer = TelemetryBuffer()
    private var vehicleId: Long = 0
    private var demoScenario: DemoScenario? = null

    val telemetryBuffer: TelemetryBuffer get() = buffer

    // ---------------------------------------------------------------- analysis

    private val analyzer = LiveAnalyzer()
    private val lastIngested = HashMap<Int, Long>()
    private var lastAnalysisPublish = 0L
    private val _analysis = MutableStateFlow(AnalysisSnapshot())

    /** Rule-based analysis of everything received since the current connection started. */
    val analysis: StateFlow<AnalysisSnapshot> = _analysis.asStateFlow()

    private val _monitorTests = MutableStateFlow<MonitorTestReport?>(null)
    val monitorTests: StateFlow<MonitorTestReport?> = _monitorTests.asStateFlow()

    private val _vehicleInfo = MutableStateFlow<VehicleInfoReport?>(null)
    val vehicleInfo: StateFlow<VehicleInfoReport?> = _vehicleInfo.asStateFlow()

    private val _driveCycle = MutableStateFlow<Readiness?>(null)
    /** PID 41: monitor status for the current drive cycle only. */
    val driveCycleReadiness: StateFlow<Readiness?> = _driveCycle.asStateFlow()

    /** Specs first (ECU / catalog / user), then the older free-text profile, then PID 51. */
    private fun configureAnalyzer(vehicle: VehicleEntity?) {
        val s = _specs.value
        val fuel = activeFuel(vehicle)
        synchronized(ingestLock) { analyzer.configure(fuel, s?.displacementL ?: parseDisplacement(vehicle?.engine), ethanolPct(s)) }
        coach.configure(effectiveSpecs())
        coach.setGears(_gears.value)
    }

    /** A bi-fuel car says which fuel it is burning right now, and that beats the stored main fuel. */
    private fun activeFuel(vehicle: VehicleEntity?): FuelKind =
        ecuFuel?.takeIf { ecuBiFuel }
            ?: _specs.value?.fuel?.takeIf { it != FuelKind.UNKNOWN }
            ?: FuelKind.parse(vehicle?.fuelType).takeIf { it != FuelKind.UNKNOWN }
            ?: ecuFuel
            ?: FuelKind.UNKNOWN

    /** Specs as they apply to the fuel in use. The price is per unit of the main fuel, so it is dropped on the other one. */
    private fun effectiveSpecs(): VehicleSpecs {
        val s = _specs.value ?: VehicleSpecs()
        val fuel = activeFuel(_session.value.vehicle)
        if (fuel == s.fuel) return s
        val sameFuel = s.fuel == FuelKind.UNKNOWN
        return s.copy(
            fuel = fuel,
            fuelPricePerUnit = s.fuelPricePerUnit.takeIf { sameFuel },
            ratedCombinedKmpl = s.ratedCombinedKmpl.takeIf { sameFuel },
            ratedCityKmpl = s.ratedCityKmpl.takeIf { sameFuel },
            ratedHighwayKmpl = s.ratedHighwayKmpl.takeIf { sameFuel },
        )
    }

    private fun ethanolPct(s: VehicleSpecs?): Double = s?.ethanolPct ?: VehicleSpecs.ASSUMED_ETHANOL_PCT

    /** PID 51 codes 9-14: the car has two fuels and can switch while driving. */
    @Volatile private var ecuBiFuel = false

    private fun onEcuFuelCode(code: Int): Boolean {
        val fuel = FuelKind.fromPid51(code).takeIf { it != FuelKind.UNKNOWN } ?: return false
        val bi = FuelKind.isBiFuelCode(code)
        if (fuel == ecuFuel && bi == ecuBiFuel) return false
        ecuFuel = fuel
        ecuBiFuel = bi
        return true
    }

    /** Fuel type reported by PID 51 on this connection, if supported. */
    @Volatile private var ecuFuel: FuelKind? = null

    private fun onPublished(snapshot: AnalysisSnapshot, now: Long) {
        coach.onFuelRate(snapshot.derived.fuelRateLph)
        val s = _session.value
        _health.value = HealthScore.evaluate(snapshot, s.lastScan, s.readiness, _specs.value)
        if (appSettings.autoTrips && connectionState.value != ConnectionState.RECONNECTING) {
            // Live values only: a stale rpm would keep a trip running after the ignition is off.
            val rpm = _readings.value[0x0C]?.takeIf { it.status == DataStatus.AVAILABLE }?.value
            val speed = _readings.value[0x0D]?.takeIf { it.status == DataStatus.AVAILABLE }?.value
            when (val change = tripLogger.update(now, rpm, speed, snapshot.derived)) {
                is TripLogger.Change.Started -> {
                    coach.reset(); _tripActive.value = true; _tripStart.value = change.atMs; lastTripSave = now
                    startMotion()
                    tripSignals = TripSignalsCollector(diesel = activeFuel(_session.value.vehicle) == FuelKind.DIESEL)
                    startTripRecording()
                }
                is TripLogger.Change.Ended -> saveTrip(change)
                null -> tripLogger.active?.let { running ->
                    // Keep the running trip on disk, so Android closing the app cannot lose a whole drive.
                    if (now - lastTripSave >= TRIP_SAVE_MS) {
                        lastTripSave = now
                        saveTrip(TripLogger.Change.Ended(running, now, snapshot.derived), running = true)
                    }
                }
            }
        }
        _coach.value = coach.state()
    }

    /** Row of the running trip, 0 until it is first written. Writes are serialised by [tripWrites]. */
    private var tripRowId = 0L
    private var tripRowStart = 0L
    private var lastTripSave = 0L
    private val tripWrites = Mutex()

    /** Health values of the running trip; fed under [ingestLock]. */
    private var tripSignals: TripSignalsCollector? = null
    /** Recording that belongs to the running trip, and whether the trip started it (only then does the trip stop it). */
    @Volatile private var tripRecordingId: Long? = null
    @Volatile private var tripRecordingAuto = false

    /** Links the running trip to a recording: the user's own if one is running, else a new one when the setting is on. */
    private fun startTripRecording() {
        scope.launch {
            tripWrites.withLock {
                val st = recordingManager.state.value
                when {
                    st.active -> { tripRecordingId = st.sessionId; tripRecordingAuto = false }
                    appSettings.recordTrips && startRecording(auto = true) -> {
                        tripRecordingId = recordingManager.state.value.sessionId
                        tripRecordingAuto = true
                    }
                    else -> { tripRecordingId = null; tripRecordingAuto = false }
                }
            }
        }
    }

    /** Ends the trip's own recording (never one the user started) and returns its id. Call under [tripWrites]. */
    private suspend fun finishTripRecording(): Long? {
        val id = tripRecordingId ?: return null
        val st = recordingManager.state.value
        if (tripRecordingAuto && st.active && st.sessionId == id) recordingManager.stop()
        tripRecordingId = null
        if (tripRecordingAuto) runCatching { recordingManager.pruneTripRecordings(appSettings.tripRecordingsKept) }
        tripRecordingAuto = false
        return id
    }

    private fun startMotion() {
        val m = motion ?: return
        if (!appSettings.phoneSensors || _session.value.isDemo) return
        m.start(
            onYaw = { ms, yaw, steady -> synchronized(ingestLock) { coach.onYaw(ms, yaw, steady) } },
            onAltitude = { ms, metres -> synchronized(ingestLock) { coach.onAltitude(ms, metres) } },
        )
    }

    private fun saveTrip(ended: TripLogger.Change.Ended, running: Boolean = false) {
        if (!running) { _tripActive.value = false; _tripStart.value = null; motion?.stop(); saveGears() }
        val s = _session.value
        val skills = synchronized(ingestLock) { coach.skillSummary() }
        val trip = TripReport.build(
            ended = ended,
            coach = coach.state(),
            specs = effectiveSpecs(),
            vehicleId = s.vehicle?.id ?: vehicleId,
            vehicleName = s.vehicle?.name ?: "Vehicle",
            source = if (s.isDemo) "DEMO" else "LIVE",
            healthScore = _health.value.score,
            skills = skills,
        )
        val signals = synchronized(ingestLock) { tripSignals?.result().also { if (!running) tripSignals = null } }
        if (trip == null) {
            // Too short to keep: its recording goes too, unless the user started it.
            if (!running) scope.launch { tripWrites.withLock { val id = tripRecordingId; val auto = tripRecordingAuto; finishTripRecording(); if (auto && id != null) runCatching { recordingManager.delete(id) } } }
            return
        }
        if (!running) _lastTrip.value = trip
        val startedAt = ended.trip.startedAtMs
        scope.launch {
            tripWrites.withLock {
                val known = tripRowStart == startedAt
                val recordingId = if (running) tripRecordingId else finishTripRecording()
                val row = trip.copy(id = if (known) tripRowId else 0, inProgress = running, signals = signals?.toJson().orEmpty(), recordingId = recordingId)
                val written = runCatching { specDao?.upsertTrip(row) }
                    .onFailure { DiagnosticLog.w("Trip", "Trip not saved: ${it.message}") }.getOrNull()
                // An update returns -1 on some versions; the id is then the one we already had.
                val id = if (known) tripRowId else written?.takeIf { it > 0 } ?: return@withLock
                tripRowId = id
                tripRowStart = startedAt
                if (!running) _lastTrip.value = trip.copy(id = id)
            }
            if (!running) DiagnosticLog.i("Trip", "Saved trip %.1f km, eco %d".format(trip.distanceKm, trip.ecoScore))
        }
    }

    private val ingestLock = Any()

    // Called from the readings collector and the 2 s ticker; the analyser and coach are not thread-safe.
    /** Returns only the readings not seen before: the map also repeats every older value. */
    private fun ingest(map: Map<Int, SensorReading>): List<SensorReading> = synchronized(ingestLock) { ingestLocked(map) }

    private fun ingestLocked(map: Map<Int, SensorReading>): List<SensorReading> {
        val fresh = ArrayList<SensorReading>()
        for (reading in map.values) {
            val value = reading.value ?: continue
            if (!reading.status.isUsable) continue
            val last = lastIngested[reading.pid]
            if (last != null && reading.timestampMs <= last) continue
            lastIngested[reading.pid] = reading.timestampMs
            val sample = Sample(reading.pid, reading.timestampMs, value)
            if (reading.pid == 0x51 && onEcuFuelCode(value.toInt())) configureAnalyzer(_session.value.vehicle)
            analyzer.ingest(sample)
            coach.onSample(sample)
            if (sample.pid == 0x0C || sample.pid == 0x0D) learnGears(sample)
            recordingManager.offer(sample)
            tripSignals?.add(sample)
            fresh += reading
        }
        val now = System.currentTimeMillis()
        // Publish on fresh data, and at least every 2 s so the trip logger notices a silent ECU (ignition off).
        if ((fresh.isNotEmpty() && now - lastAnalysisPublish >= 400) || now - lastAnalysisPublish >= 2_000) {
            lastAnalysisPublish = now
            val snapshot = analyzer.snapshot()
            _analysis.value = snapshot
            onPublished(snapshot, now)
        }
        return fresh
    }

    /** Starts a recording of the active session, attributed to the active vehicle. */
    suspend fun startRecording(auto: Boolean = false): Boolean {
        val s = _session.value
        if (!connectionState.value.isConnected) return false
        val vehicle = s.vehicle
        return recordingManager.start(
            vehicleId = vehicle?.id ?: vehicleId,
            vehicleName = vehicle?.name ?: "Vehicle",
            source = if (s.isDemo) "DEMO" else "LIVE",
            fuel = activeFuel(vehicle),
            displacementL = _specs.value?.displacementL ?: parseDisplacement(vehicle?.engine),
            ethanolPct = ethanolPct(_specs.value),
            auto = auto,
        )
    }

    data class SessionState(
        val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
        val adapterInfo: AdapterInfo? = null,
        val protocol: ObdProtocol? = null,
        val protocolDescription: String? = null,
        val vehicle: VehicleEntity? = null,
        val supportedPids: Set<Int> = emptySet(),
        val discovering: Boolean = false,
        val discoveryProgress: String? = null,
        val isDemo: Boolean = false,
        val warnings: List<String> = emptyList(),
        val vin: String? = null,
        val initialisationMs: Long = 0,
        val error: ObdError? = null,
        val clearInProgress: Boolean = false,
        val lastScan: DtcScan? = null,
        /** The last quiet read of the background fault watch. Shared with Dashscape; the screens show [lastScan]. */
        val watched: DtcScan? = null,
        val readiness: Readiness = Readiness.Unavailable,
        val lastScanId: Long? = null,
        val lastFreezeFrame: FreezeFrameService.Frame? = null,
        /** Set when the freeze frame could not be read, which is different from none being stored. */
        val freezeFrameError: String? = null,
        /** How the VIN was obtained: MODE_09, UDS_F190 or MANUAL. */
        val vinSource: String? = null,
        /** True when make/model/fuel/engine size are still unknown, so the app should ask. */
        val needsIdentification: Boolean = false,
        /** Result of the online lookup, e.g. "not in the NHTSA database". */
        val identificationNote: String? = null,
    )

    fun prepareDemo(scenario: DemoScenario) {
        demoScenario = scenario
    }

    /**
     * Builds the specs without delaying the connection: VIN maker/year and PID 51 fuel are applied
     * at once; the online lookup (if enabled) runs in the background and only once per VIN.
     */
    private fun identifyInBackground(vehicle: VehicleEntity, vin: String?, vinSource: String?, demo: Boolean) {
        scope.launch {
            try {
                if (demo) {
                    if (dna.specs(vehicle.id) == null) dna.save(vehicle.id, demoSpecs(vin), vinSource)
                    _session.update { cur -> cur.copy(vinSource = vinSource, needsIdentification = false, identificationNote = null) }
                    return@launch
                }
                val id = dna.identify(vehicle.id, vin, vinSource, ecuFuel.takeUnless { ecuBiFuel }, allowOnline = appSettings.onlineSpecLookup)
                _session.update { cur -> cur.copy(
                    vinSource = vinSource ?: dna.vinSource(vehicle.id),
                    needsIdentification = !id.complete,
                    identificationNote = id.onlineNote,
                ) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                DiagnosticLog.w("DNA", "Identification failed: ${t.message}")
                _session.update { cur -> cur.copy(needsIdentification = _specs.value?.isComplete != true) }
            }
        }
    }

    private fun demoSpecs(vin: String?): VehicleSpecs {
        val diesel = demoScenario?.fuelType.equals("Diesel", ignoreCase = true)
        val base = VehicleSpecs(
            vin = vin, make = "CarReadout", model = "Demo ${demoScenario?.label?.substringBefore(" ·") ?: "car"}",
            fuel = if (diesel) FuelKind.DIESEL else FuelKind.PETROL, displacementCc = 1998, cylinders = 4,
            aspiration = if (diesel) Aspiration.TURBO else Aspiration.NATURAL, transmission = Transmission.MANUAL,
            maxPowerHp = if (diesel) 148.0 else 152.0, maxTorqueNm = if (diesel) 340.0 else 200.0,
            torqueRpmLow = if (diesel) 1750 else 4000, torqueRpmHigh = if (diesel) 3000 else 4800,
            redlineRpm = if (diesel) 4800 else 6600, curbWeightKg = 1350, tankLitres = 50.0,
            ratedCombinedKmpl = if (diesel) 18.0 else 14.0, fuelPricePerUnit = if (diesel) 90.0 else 103.0,
        )
        return VehicleSpecs().mergedWith(base, SpecSource.CATALOG)
    }

    // ---------------------------------------------------------------- spec actions (UI)

    /** Applies a Make → Model → Year → Variant choice from the bundled catalog. */
    /** False when there is no vehicle to attach the specs to yet. */
    suspend fun applyCatalog(entry: CatalogEntry, year: Int?): Boolean {
        val id = activeVehicleId() ?: return false
        dna.applyCatalog(id, entry, year)
        _session.update { cur -> cur.copy(needsIdentification = false) }
        return true
    }

    /** Manual VIN entry (when the car does not report it). */
    suspend fun applyManualVin(vin: String): VehicleDnaService.Identification? {
        val id = activeVehicleId() ?: return null
        vehicleRepository.updateVin(id, vin)
        val result = dna.applyManualVin(id, vin, appSettings.onlineSpecLookup)
        _session.update { cur -> cur.copy(
            vin = vin, vinSource = "MANUAL", needsIdentification = !result.complete, identificationNote = result.onlineNote,
        ) }
        return result
    }

    /** Sets one field by hand; it is marked as yours and never overwritten by lookups. */
    suspend fun updateSpecs(field: String, update: VehicleSpecs.() -> VehicleSpecs): Boolean {
        val id = activeVehicleId() ?: return false
        dna.setField(id, update, field)
        return true
    }

    /** A profile edited under Settings must reach the specs every calculation uses. */
    suspend fun applyProfileEdit(id: Long, make: String?, model: String?, year: Int?, fuel: String?) =
        dna.applyProfile(id, make, model, year, FuelKind.parse(fuel))

    fun dismissIdentification() {
        _session.update { cur -> cur.copy(needsIdentification = false) }
    }

    private suspend fun activeVehicleId(): Long? =
        (_session.value.vehicle?.id ?: vehicleId.takeIf { it != 0L } ?: runCatching { settings.settings.first().lastVehicleId }.getOrNull())
            ?.takeIf { it != 0L }

    /** Loads specs for the garage screen when not connected. */
    fun followVehicle(id: Long) {
        if (id != 0L) followSpecs(id)
    }

    /** Adapter latency and clone check. Pauses polling for a couple of seconds. */
    suspend fun runBenchmark(): AdapterBenchmark.Result? {
        val client = connectionManager.client ?: return null
        val bench = AdapterBenchmark(client)
        val result = runCatching { scheduler?.exclusive { bench.run() } ?: bench.run() }
            .onFailure { DiagnosticLog.w("Bench", "Benchmark failed: ${it.message}") }
            .getOrNull()
        _benchmark.value = result
        refreshCapability()
        return result
    }

    /**
     * Switches the active vehicle without dropping the adapter connection.
     *
     * Polling continues, but subsequent scans, telemetry rows and reports are attributed to the newly
     * selected vehicle. The previous vehicle's stored data is left untouched.
     */
    fun setVehicle(vehicle: VehicleEntity) {
        val changed = vehicleId != vehicle.id
        vehicleId = vehicle.id
        // New rows belong to the new car, and the old car's results must not be shown as this one's.
        if (scheduler != null) telemetryRepository.start(vehicle.id)
        if (changed) {
            _session.update { cur -> cur.copy(
                lastScan = null, watched = null, readiness = Readiness.Unavailable, lastScanId = null, lastFreezeFrame = null, freezeFrameError = null,
            ) }
            _specs.value = null
        }
        _session.update { cur -> cur.copy(vehicle = vehicle, vin = vehicle.vin, needsIdentification = false) }
        configureAnalyzer(vehicle)
        followSpecs(vehicle.id)
        scope.launch { settings.setLastVehicle(vehicle.id) }
        DiagnosticLog.i("Session", "Active vehicle set to ${vehicle.name} (${vehicle.id})")
    }

    /**
     * Connects, initialises the adapter, verifies the vehicle handshake, discovers PIDs, reads the VIN
     * and starts polling. A failure leaves nothing half-connected.
     */
    suspend fun connect(adapter: ObdAdapter, mode: ConnectionMode): Result<Unit> {
        val demo = mode == ConnectionMode.DEMO
        // Connecting again may mean another car: save the running trip, stop the old polling and drop the old scan.
        if (scheduler != null || _session.value.lastScan != null) disconnect()
        _session.update { cur -> cur.copy(
            connectionState = ConnectionState.CONNECTING,
            error = null,
            isDemo = demo,
            warnings = emptyList(),
            discovering = false,
        ) }
        return try {
            val result = connectionManager.connect(adapter)
            val client = connectionManager.client ?: throw ObdException(ObdError.Unknown("Client missing after connect"))

            // VIN first: it decides which garage profile (and which specs) this car is.
            _session.update { cur -> cur.copy(discovering = true, discoveryProgress = "Identifying the vehicle…") }
            val can11 = result.protocol?.number in setOf("6", "8")
            var read = runCatching { PidDiscoveryService(client).identify(can11) }.getOrNull()
            if (read == null && !demo && usualVin() != null) {
                // The car used last does report its VIN. One more try before deciding this is another car.
                delay(500)
                read = runCatching { PidDiscoveryService(client).identify(can11) }.getOrNull()
            }
            val vinRead = read
                ?: demoScenario?.takeIf { demo }?.let { PidDiscoveryService.VinRead(it.vin, PidDiscoveryService.VinSource.MODE_09) }
            val vin = vinRead?.vin

            val vinMissing = !demo && vin == null && usualVin() != null
            val vehicle = ensureVehicle(adapter, result.adapterInfo, result.protocol, demo, vin)
            val previousPids = if (demo || vin != null) emptySet() else
                runCatching { telemetryRepository.supportedPidEntities(vehicle.id).map { it.pid }.toSet() }.getOrDefault(emptySet())
            vehicleId = vehicle.id
            if (vin != null && vehicle.vin != vin) vehicleRepository.updateVin(vehicle.id, vin)
            synchronized(ingestLock) {
                analyzer.reset()
                lastIngested.clear()
                coach.reset()
                tripLogger.reset()
                tripSignals = null
            }
            _tripActive.value = false
            _tripStart.value = null
            ecuFuel = null
            ecuBiFuel = false
            _specs.value = dna.specs(vehicle.id)
            configureAnalyzer(vehicle)
            followSpecs(vehicle.id)
            _analysis.value = AnalysisSnapshot()
            _monitorTests.value = null
            _vehicleInfo.value = null
            _driveCycle.value = null
            settings.setLastVehicle(vehicle.id)

            val newScheduler = TelemetryScheduler(client, if (demo) DataSource.DEMO else DataSource.LIVE) { connectionManager.state.value != ConnectionState.CONNECTED }
            scheduler = newScheduler

            _session.update { cur -> cur.copy(
                connectionState = ConnectionState.CONNECTED,
                adapterInfo = result.adapterInfo,
                protocol = result.protocol,
                protocolDescription = result.protocolDescription,
                vehicle = vehicle,
                warnings = result.warnings,
                initialisationMs = result.initialisationTimeMs,
                isDemo = demo,
                discovering = true,
                discoveryProgress = "Discovering supported parameters…",
            ) }

            val discovery = runCatching { PidDiscoveryService(client).discover() }.getOrNull()
            val supported = discovery?.supportedPids ?: emptySet()

            // PID 51 (fuel type) once, before polling, so fuel maths is right from the first sample.
            if (0x51 in supported) {
                runCatching { client.queryPid(0x51, 3_000) }.getOrNull()?.firstOrNull()?.let { if (onEcuFuelCode(it)) configureAnalyzer(vehicle) }
            }
            val mismatch = buildList {
                if (vinMissing) add("The VIN could not be read this time, so this drive is saved under \"${vehicle.name}\". If this is one of your other cars, choose it in My Car.")
                else if (supported.isNotEmpty() && !sameCar(previousPids, supported.filter { com.autopilot.obd.telemetry.pid.PidRegistry.find(it) != null }.toSet())) {
                    add("This car offers different sensors than \"${vehicle.name}\" did before. If it is another car, choose or add it in My Car, so histories are not mixed.")
                }
            }
            identifyInBackground(vehicle, vin, vinRead?.source?.name, demo)

            PidRegistry.fourBankOxygen = PidRegistry.usesFourBanks(supported)
            if (supported.isEmpty()) {
                // No bitmap support: fall back to the core high-priority PIDs so the dashboard has data,
                // and tell the user that capability detection was limited.
                newScheduler.configure(FALLBACK_PIDS)
            } else {
                newScheduler.configure(supported)
            }
            newScheduler.start(scope)
            startCollectors(newScheduler)

            if (supported.isNotEmpty()) telemetryRepository.saveSupportedPids(vehicle.id, supported)
            val updatedVehicle = vehicleRepository.findVehicle(vehicle.id) ?: vehicle
            _session.update { cur -> cur.copy(
                supportedPids = supported,
                discovering = false,
                discoveryProgress = null,
                vin = vin,
                vehicle = updatedVehicle,
                warnings = result.warnings + mismatch + if (supported.isEmpty()) {
                    listOf("The vehicle bitmap could not be read; polling a core PID set instead.")
                } else {
                    emptyList()
                },
            ) }

            vehicleRepository.recordConnection(
                ConnectionHistoryEntity(
                    adapterIdentifier = adapter.id,
                    adapterName = result.adapterInfo.displayName,
                    transport = adapter.modeLabel,
                    protocol = result.protocol?.name,
                    vehicleId = vehicle.id,
                    success = true,
                    durationMs = result.initialisationTimeMs,
                ),
            )
            // Only real adapters are remembered for one-tap and automatic connecting; the demo is not a car.
            if (!demo && mode != ConnectionMode.USB) settings.setLastAdapter(adapter.id, mode.name, adapter.displayName)
            Result.success(Unit)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException && t !is kotlinx.coroutines.TimeoutCancellationException) {
                _session.update { cur -> cur.copy(connectionState = connectionManager.state.value, discovering = false, discoveryProgress = null) }
                throw t
            }
            val error = (t as? ObdException)?.error
                ?: ObdError.Transport(t.message ?: "Connection failed")
            _session.update { cur -> cur.copy(
                connectionState = connectionManager.state.value,
                error = error,
                discovering = false,
                discoveryProgress = null,
            ) }
            vehicleRepository.recordConnection(
                ConnectionHistoryEntity(
                    adapterIdentifier = adapter.id,
                    adapterName = adapter.displayName,
                    transport = adapter.modeLabel,
                    protocol = null,
                    vehicleId = null,
                    success = false,
                    durationMs = 0,
                    errorMessage = error.userMessage,
                ),
            )
            Result.failure(ObdException(error, t))
        }
    }

    private fun startCollectors(newScheduler: TelemetryScheduler) {
        lastSpeedStamp = 0L
        speedGapMs = null
        _capability.value = null
        telemetryJob?.cancel()
        statsJob?.cancel()
        telemetryRepository.start(vehicleId)
        telemetryJob = scope.launch {
            newScheduler.readings.collect { map ->
                _readings.value = map
                trackSpeedGap(map)
                val fresh = ingest(map)
                if (fresh.isNotEmpty()) {
                    buffer.append(fresh)
                    fresh.forEach { telemetryRepository.offer(it) }
                }
            }
        }
        statsJob = scope.launch {
            // The session badge follows the link, including drops and automatic reconnects.
            launch { connectionManager.state.collect { state -> _session.update { cur -> cur.copy(connectionState = state) } } }
            launch {
                // Readings stop changing when the ECU goes silent (ignition off); keep the trip logger ticking.
                while (true) {
                    delay(2_000)
                    newScheduler.refreshFreshness()
                    ingest(_readings.value)
                    refreshCapability()
                }
            }
            newScheduler.stats.collect { _schedulerStats.value = it }
        }
    }

    /** VIN of the last used real car when that car reports it by itself (a typed VIN says nothing about this). */
    private suspend fun usualVin(): String? {
        val id = activeVehicleId() ?: return null
        val v = vehicleRepository.findVehicle(id)?.takeIf { !it.isDemo } ?: return null
        return v.vin?.takeIf { dna.vinSource(id).let { s -> s != null && s != "MANUAL" } }
    }

    private suspend fun ensureVehicle(
        adapter: ObdAdapter,
        info: AdapterInfo,
        protocol: ObdProtocol?,
        demo: Boolean,
        vin: String? = null,
    ): VehicleEntity {
        val scenario = if (demo) demoScenario else null
        // Demo profiles are named after their scenario, so the label always matches the simulation
        // that is actually running. Switching scenarios must not silently keep the old profile.
        val maker = vin?.let { com.autopilot.obd.vehicle.vin.Vin.check(it).maker }
        val name = when {
            demo -> "Demo · ${scenario?.label ?: "Vehicle"}"
            maker != null -> "Vehicle · $maker"
            else -> "Vehicle ${adapter.displayName}"
        }

        val preferredId = _session.value.vehicle?.id ?: runCatching {
            settings.settings.first().lastVehicleId
        }.getOrDefault(0L)

        // Garage: a VIN picks its own profile automatically, whichever car was used last.
        var preferredUsable = true
        if (!demo && vin == null && usualVin() != null) {
            // The last car reports its VIN and this one did not, so its history must not be mixed in.
            preferredUsable = false
            vehicleRepository.observeVehicles().first().filter { !it.isDemo && it.vin == null }.maxByOrNull { it.lastConnectionMs }?.let { known ->
                vehicleRepository.touch(known.id, protocol?.name, info.displayName, null)
                return known
            }
        }
        if (!demo && vin != null) {
            dna.vehicleIdForVin(vin)?.let { id ->
                vehicleRepository.findVehicle(id)?.takeIf { !it.isDemo }?.let { known ->
                    vehicleRepository.touch(known.id, protocol?.name, info.displayName, vin)
                    DiagnosticLog.i("Garage", "VIN matched profile ${known.name}")
                    return known
                }
            }
            // The last real profile has no VIN yet (created before VIN support): adopt it.
            // If it belongs to another VIN, this is a different car and gets a new profile.
            val preferred = if (preferredId != 0L) vehicleRepository.findVehicle(preferredId) else null
            if (preferred != null && !preferred.isDemo && preferred.vin != null && preferred.vin != vin) preferredUsable = false
        }

        if (preferredId != 0L && preferredUsable) {
            val existing = vehicleRepository.findVehicle(preferredId)
            val sameScenario = !demo || existing?.name == name
            if (existing != null && existing.isDemo == demo && sameScenario) {
                vehicleRepository.touch(existing.id, protocol?.name, info.displayName, scenario?.vin)
                return existing
            }
            // A demo run with a different scenario gets its own profile so history stays readable.
            if (existing != null && existing.isDemo && demo) {
                val id = vehicleRepository.insertVehicle(
                    VehicleEntity(
                        name = name,
                        protocol = protocol?.name,
                        adapterName = info.displayName,
                        fuelType = scenario?.fuelType,
                        isDemo = true,
                        vin = scenario?.vin,
                    ),
                )
                return vehicleRepository.findVehicle(id)
                    ?: VehicleEntity(id = id, name = name, isDemo = true, protocol = protocol?.name)
            }
        }

        val id = vehicleRepository.insertVehicle(
            VehicleEntity(
                name = name,
                protocol = protocol?.name,
                adapterName = info.displayName,
                fuelType = scenario?.fuelType,
                isDemo = demo,
                vin = scenario?.vin,
            ),
        )
        return vehicleRepository.findVehicle(id)
            ?: VehicleEntity(id = id, name = name, isDemo = demo, protocol = protocol?.name)
    }

    /**
     * Reads [pids] right now, one after the other, for a short test that needs many readings per second. Normal
     * polling gets a turn between two calls. A sensor that did not answer is missing from the result.
     */
    suspend fun readNow(pids: List<Int>): Map<Int, Double> {
        val client = connectionManager.client ?: return emptyMap()
        val s = scheduler ?: return emptyMap()
        return s.exclusive {
            val out = mutableMapOf<Int, Double>()
            for (pid in pids) {
                val bytes = try {
                    client.queryPid(pid, 1_500)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    continue
                }
                (listOfNotNull(PidRegistry.find(pid)) + PidRegistry.children(pid)).forEach { def ->
                    runCatching { def.decoder(bytes) }.getOrNull()?.let { out[def.pid] = it }
                }
            }
            out
        }
    }

    /** Reads maker-specific codes. Polling pauses, because the adapter is switched to another control unit meanwhile. */
    suspend fun readMakerCodes(codes: List<com.autopilot.obd.makercodes.MakerCode>): Map<String, com.autopilot.obd.makercodes.MakerResult> {
        val client = connectionManager.client ?: return emptyMap()
        val reader = com.autopilot.obd.makercodes.MakerCodeReader(client, _session.value.protocol)
        return scheduler?.exclusive { reader.read(codes) } ?: reader.read(codes)
    }

    fun setPinnedPids(pids: Set<Int>) {
        scheduler?.setPinnedPids(pids)
    }

    suspend fun disconnect() {
        telemetryJob?.cancel()
        statsJob?.cancel()
        synchronized(ingestLock) { tripLogger.finish(_analysis.value.derived) }?.let { saveTrip(it) }
        scheduler?.stop()
        scheduler = null
        telemetryRepository.stop()
        connectionManager.disconnect()
        _readings.value = emptyMap()
        _schedulerStats.value = SchedulerStats()
        buffer.clear()
        val vehicle = _session.value.vehicle
        _session.value = SessionState(vehicle = vehicle)
    }

    /**
     * Reads the fault codes without saving them or changing what the screens show; the result is only kept in
     * [SessionState.watched]. Used by the background fault watch. Returns null when not connected or when the car did not answer.
     */
    suspend fun peekCodes(): DtcScan? {
        val client = connectionManager.client ?: return null
        if (_session.value.connectionState != com.autopilot.obd.core.common.ConnectionState.CONNECTED) return null
        val s = scheduler ?: return null
        return try {
            s.exclusive { DtcService(client).scan() }.takeIf { !it.nothingRead }
                ?.also { scan -> _session.update { cur -> cur.copy(watched = scan) } }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
    }

    /** Runs a full DTC scan plus readiness and freeze frame, and persists it. */
    suspend fun runDiagnostics(readFreezeFrame: Boolean = true): DtcScan? {
        val client = connectionManager.client ?: run {
            _session.update { cur -> cur.copy(error = ObdError.NotConnected()) }
            return null
        }
        return try {
            val service = DtcService(client)
            // Polling pauses for the scan, so slow adapters do not mix live data into the code replies.
            val scan = scheduler?.exclusive { service.scan() } ?: service.scan()
            if (scan.nothingRead) {
                // A car that never answered has not been checked. Do not keep or save a "clean" result.
                _session.update { cur -> cur.copy(
                    lastScan = null, watched = null, readiness = Readiness.Unavailable, lastScanId = null, lastFreezeFrame = null, freezeFrameError = null,
                    error = ObdError.Protocol("The car did not answer the fault scan, so nothing was checked. Check that the ignition is on, then scan again."),
                ) }
                return null
            }
            val readiness = service.lastStatus?.readiness ?: Readiness.Unavailable
            var freezeError: String? = null
            val freeze = if (readFreezeFrame) {
                try {
                    FreezeFrameService(client).read()
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    freezeError = (t as? ObdException)?.error?.userMessage ?: "The car did not answer."
                    null
                }
            } else {
                null
            }
            val scanId = if (vehicleId != 0L) {
                vehicleRepository.saveScanWithReadiness(
                    vehicleId = vehicleId,
                    result = scan,
                    readiness = readiness,
                    protocol = _session.value.protocol?.name,
                    adapterName = _session.value.adapterInfo?.displayName,
                    source = if (_session.value.isDemo) "DEMO" else "LIVE",
                    freezeFrame = freeze,
                )
            } else {
                null
            }
            _session.update { cur -> cur.copy(
                lastScan = scan,
                readiness = readiness,
                lastScanId = scanId,
                lastFreezeFrame = freeze,
                freezeFrameError = freezeError,
                error = null,
            ) }
            scan
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            val error = (t as? ObdException)?.error ?: ObdError.Unknown(t.message ?: "Scan failed")
            _session.update { cur -> cur.copy(error = error) }
            null
        }
    }

    /**
     * Service 04 with verification.
     *
     * [confirmed] must only be true after the user has seen the DTC list and the consequences. We
     * never clear automatically, and we never claim a fault is fixed.
     */
    suspend fun clearCodes(confirmed: Boolean): DtcService.ClearResult {
        if (!confirmed) return DtcService.ClearResult(false, "Clear cancelled: confirmation was not given.")
        val client = connectionManager.client ?: return DtcService.ClearResult(false, "Not connected.")
        val before = _session.value.lastScan
        _session.update { cur -> cur.copy(clearInProgress = true) }
        return try {
            val result = scheduler?.exclusive { DtcService(client).clearCodes() } ?: DtcService(client).clearCodes()
            if (!result.success) {
                _session.update { cur -> cur.copy(clearInProgress = false) }
                return result
            }
            delay(1_500) // ECUs need a moment before answering again after a clear
            val rescanned = runDiagnostics()
            vehicleRepository.recordCodeClearEvent(
                vehicleId = vehicleId,
                clearedCodes = before?.stored?.map { it.code } ?: emptyList(),
                adapterName = _session.value.adapterInfo?.displayName,
                protocol = _session.value.protocol?.name,
                demo = _session.value.isDemo,
            )
            val remaining = rescanned?.takeIf { it.storedRead == com.autopilot.obd.diagnostics.dtc.CodeRead.OK }?.stored?.size
            _session.update { cur -> cur.copy(clearInProgress = false) }
            DtcService.ClearResult(
                success = true,
                message = buildString {
                    append(result.message)
                    append(if (remaining != null) " Stored codes now: $remaining." else " The codes could not be read again to confirm. Scan again.")
                    append(" Readiness monitors will be incomplete until drive cycles are completed.")
                    append(" Permanent codes cannot be removed with Service 04.")
                },
            )
        } catch (t: Throwable) {
            _session.update { cur -> cur.copy(clearInProgress = false) }
            DtcService.ClearResult(false, "Clear failed: ${t.message}")
        }
    }

    suspend fun rediscoverPids() {
        val client = connectionManager.client ?: return
        _session.update { cur -> cur.copy(discovering = true, discoveryProgress = "Re-reading supported PIDs…") }
        val result = runCatching { PidDiscoveryService(client).discover() }.getOrNull()
        // One failed read must not empty the list that is being polled right now.
        if (result != null && result.supportedPids.isNotEmpty()) {
            scheduler?.configure(result.supportedPids)
            telemetryRepository.saveSupportedPids(vehicleId, result.supportedPids)
            _session.update { cur -> cur.copy(supportedPids = result.supportedPids) }
        } else {
            val note = "The car did not answer the sensor search. The previous sensor list is still in use."
            _session.update { cur -> cur.copy(warnings = (_session.value.warnings - note) + note) }
        }
        _session.update { cur -> cur.copy(discovering = false, discoveryProgress = null) }
    }

    suspend fun readVehicleDetails(): VehicleDetails? {
        val client = connectionManager.client ?: return null
        val service = PidDiscoveryService(client)
        val calibration = runCatching { service.readCalibrationId() }.getOrDefault(emptyList())
        val ecu = runCatching { service.readEcuName() }.getOrNull()
        val vin = _session.value.vin ?: runCatching { service.readVin() }.getOrNull()
        return VehicleDetails(vin = vin, calibrationIds = calibration, ecuName = ecu)
    }

    data class VehicleDetails(val vin: String?, val calibrationIds: List<String>, val ecuName: String?)

    fun refreshClientReference(): Elm327Client? = connectionManager.client

    /** Service 06 monitor tests. Runs alongside live polling. */
    suspend fun readMonitorTests(): MonitorTestReport? {
        val client = connectionManager.client ?: return null
        val report = runCatching { MonitorTestService(client).read(_session.value.protocol?.isCan ?: true) }.getOrNull()
        _monitorTests.value = report
        return report
    }

    /** Service 09 information and the ECU survey (which briefly pauses live polling). */
    suspend fun readVehicleInfo(): VehicleInfoReport? {
        val client = connectionManager.client ?: return null
        val service = VehicleInfoService(client)
        val isCan = _session.value.protocol?.isCan ?: true
        val ecus = if (isCan) {
            scheduler?.exclusive { service.surveyEcus() } ?: service.surveyEcus()
        } else {
            emptyList()
        }
        val report = runCatching { service.read(isCan, _session.value.vin, ecus) }.getOrNull()
        if (report?.vin != null && _session.value.vin == null && vehicleId != 0L) {
            vehicleRepository.updateVin(vehicleId, report.vin)
            _session.update { cur -> cur.copy(vin = report.vin) }
        }
        _vehicleInfo.value = report
        return report
    }

    /** PID 41: readiness for this drive cycle. Null when the vehicle does not support it. */
    suspend fun readDriveCycleReadiness(): Readiness? {
        val client = connectionManager.client ?: return null
        val supported = _session.value.supportedPids
        if (supported.isNotEmpty() && 0x41 !in supported) return null
        val readiness = runCatching { client.queryPid(0x41, timeoutMs = 3_000) }.getOrNull()
            ?.takeIf { it.size >= 4 }
            ?.let { ReadinessDecoder.decode(it) }
        _driveCycle.value = readiness
        return readiness
    }

    companion object {
        private const val TRIP_SAVE_MS = 60_000L

        /** Compares sensor lists. Cars without a VIN have no better fingerprint; short lists prove nothing. */
        fun sameCar(before: Set<Int>, now: Set<Int>): Boolean {
            if (before.size < 8 || now.isEmpty()) return true
            return before.intersect(now).size.toDouble() / before.union(now).size >= 0.8
        }

        /** "1.5L", "1.5 L", "1497cc" or "2.0 TDI" style engine descriptions to litres. */
        fun parseDisplacement(text: String?): Double? {
            if (text.isNullOrBlank()) return null
            Regex("""(\d{3,4})\s*cc""", RegexOption.IGNORE_CASE).find(text)?.let { return it.groupValues[1].toDouble() / 1000.0 }
            Regex("""(\d\.\d)""").find(text)?.let { return it.groupValues[1].toDouble().takeIf { v -> v in 0.6..8.5 } }
            return null
        }

        private val FALLBACK_PIDS = setOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x0F, 0x42)
    }
}
