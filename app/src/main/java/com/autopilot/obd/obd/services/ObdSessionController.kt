package com.autopilot.obd.obd.services

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.FuelKind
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
    private val _lastTrip = MutableStateFlow<TripEntity?>(null)
    /** The most recent automatically logged trip in this app session (for the report card). */
    val lastTrip: StateFlow<TripEntity?> = _lastTrip.asStateFlow()
    private val _tripActive = MutableStateFlow(false)
    val tripActive: StateFlow<Boolean> = _tripActive.asStateFlow()

    private val _health = MutableStateFlow(HealthReport(null, emptyList()))
    val health: StateFlow<HealthReport> = _health.asStateFlow()

    private val _benchmark = MutableStateFlow<AdapterBenchmark.Result?>(null)
    val benchmark: StateFlow<AdapterBenchmark.Result?> = _benchmark.asStateFlow()

    private var specsJob: Job? = null
    @Volatile private var appSettings = AppSettings()

    init {
        scope.launch { settings.settings.collect { s -> appSettings = s; voice?.enabled = s.voiceCoaching } }
        coach.listener = { event -> voice?.speak(event) }
    }

    /** Follows the stored specs of [id], so edits from any screen reconfigure analysis immediately. */
    private fun followSpecs(id: Long) {
        specsJob?.cancel()
        specsJob = scope.launch {
            dna.observe(id).collect { s ->
                _specs.value = s
                val effective = s ?: VehicleSpecs()
                coach.configure(effective)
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
            if (updated != null && _session.value.vehicle?.id == id) _session.value = _session.value.copy(vehicle = updated)
        }
    }

    private val _session = MutableStateFlow(SessionState())
    val session: StateFlow<SessionState> = _session.asStateFlow()

    private val _readings = MutableStateFlow<Map<Int, SensorReading>>(emptyMap())
    val readings: StateFlow<Map<Int, SensorReading>> = _readings.asStateFlow()

    private val _schedulerStats = MutableStateFlow(SchedulerStats())
    val schedulerStats: StateFlow<SchedulerStats> = _schedulerStats.asStateFlow()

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
        val fuel = s?.fuel?.takeIf { it != FuelKind.UNKNOWN }
            ?: FuelKind.parse(vehicle?.fuelType).takeIf { it != FuelKind.UNKNOWN }
            ?: ecuFuel
            ?: FuelKind.UNKNOWN
        analyzer.configure(fuel, s?.displacementL ?: parseDisplacement(vehicle?.engine))
    }

    /** Fuel type reported by PID 51 on this connection, if supported. */
    @Volatile private var ecuFuel: FuelKind? = null

    private fun onPublished(snapshot: AnalysisSnapshot, now: Long) {
        coach.onFuelRate(snapshot.derived.fuelRateLph)
        val s = _session.value
        _health.value = HealthScore.evaluate(snapshot, s.lastScan, s.readiness, _specs.value)
        if (appSettings.autoTrips) {
            val rpm = _readings.value[0x0C]?.takeIf { it.status.isUsable }?.value
            val speed = _readings.value[0x0D]?.takeIf { it.status.isUsable }?.value
            when (val change = tripLogger.update(now, rpm, speed, snapshot.derived)) {
                is TripLogger.Change.Started -> { coach.reset(); _tripActive.value = true }
                is TripLogger.Change.Ended -> saveTrip(change)
                null -> Unit
            }
        }
        _coach.value = coach.state()
    }

    private fun saveTrip(ended: TripLogger.Change.Ended) {
        _tripActive.value = false
        val s = _session.value
        val trip = TripReport.build(
            ended = ended,
            coach = coach.state(),
            specs = _specs.value ?: VehicleSpecs(),
            vehicleId = s.vehicle?.id ?: vehicleId,
            vehicleName = s.vehicle?.name ?: "Vehicle",
            source = if (s.isDemo) "DEMO" else "LIVE",
            healthScore = _health.value.score,
        ) ?: return
        _lastTrip.value = trip
        scope.launch {
            val id = runCatching { specDao?.insertTrip(trip) }.getOrNull()
            if (id != null) _lastTrip.value = trip.copy(id = id)
            DiagnosticLog.i("Trip", "Saved trip %.1f km, eco %d".format(trip.distanceKm, trip.ecoScore))
        }
    }

    private val ingestLock = Any()

    // Called from the readings collector and the 2 s ticker; the analyser and coach are not thread-safe.
    private fun ingest(map: Map<Int, SensorReading>) = synchronized(ingestLock) { ingestLocked(map) }

    private fun ingestLocked(map: Map<Int, SensorReading>) {
        var fresh = false
        for (reading in map.values) {
            val value = reading.value ?: continue
            if (!reading.status.isUsable) continue
            val last = lastIngested[reading.pid]
            if (last != null && reading.timestampMs <= last) continue
            lastIngested[reading.pid] = reading.timestampMs
            val sample = Sample(reading.pid, reading.timestampMs, value)
            if (reading.pid == 0x51 && ecuFuel == null) {
                ecuFuel = FuelKind.fromPid51(value.toInt()).takeIf { it != FuelKind.UNKNOWN }
                if (ecuFuel != null) configureAnalyzer(_session.value.vehicle)
            }
            analyzer.ingest(sample)
            coach.onSample(sample)
            recordingManager.offer(sample)
            fresh = true
        }
        val now = System.currentTimeMillis()
        // Publish on fresh data, and at least every 2 s so the trip logger notices a silent ECU (ignition off).
        if ((fresh && now - lastAnalysisPublish >= 400) || now - lastAnalysisPublish >= 2_000) {
            lastAnalysisPublish = now
            val snapshot = analyzer.snapshot()
            _analysis.value = snapshot
            onPublished(snapshot, now)
        }
    }

    /** Starts a recording of the active session, attributed to the active vehicle. */
    suspend fun startRecording(): Boolean {
        val s = _session.value
        if (!connectionState.value.isConnected) return false
        val vehicle = s.vehicle
        return recordingManager.start(
            vehicleId = vehicle?.id ?: vehicleId,
            vehicleName = vehicle?.name ?: "Vehicle",
            source = if (s.isDemo) "DEMO" else "LIVE",
            fuel = FuelKind.parse(vehicle?.fuelType),
            displacementL = parseDisplacement(vehicle?.engine),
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
        val readiness: Readiness = Readiness.Unavailable,
        val lastScanId: Long? = null,
        val lastFreezeFrame: FreezeFrameService.Frame? = null,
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
                    _session.value = _session.value.copy(vinSource = vinSource, needsIdentification = false, identificationNote = null)
                    return@launch
                }
                val id = dna.identify(vehicle.id, vin, vinSource, ecuFuel, allowOnline = appSettings.onlineSpecLookup)
                _session.value = _session.value.copy(
                    vinSource = vinSource ?: dna.vinSource(vehicle.id),
                    needsIdentification = !id.complete,
                    identificationNote = id.onlineNote,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                DiagnosticLog.w("DNA", "Identification failed: ${t.message}")
                _session.value = _session.value.copy(needsIdentification = _specs.value?.isComplete != true)
            }
        }
    }

    private fun demoSpecs(vin: String?): VehicleSpecs {
        val diesel = demoScenario?.fuelType.equals("Diesel", ignoreCase = true)
        val base = VehicleSpecs(
            vin = vin, make = "AutoPilot", model = "Demo ${demoScenario?.label?.substringBefore(" ·") ?: "car"}",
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
    suspend fun applyCatalog(entry: CatalogEntry, year: Int?) {
        val id = activeVehicleId() ?: return
        dna.applyCatalog(id, entry, year)
        _session.value = _session.value.copy(needsIdentification = false)
    }

    /** Manual VIN entry (when the car does not report it). */
    suspend fun applyManualVin(vin: String): VehicleDnaService.Identification? {
        val id = activeVehicleId() ?: return null
        vehicleRepository.updateVin(id, vin)
        val result = dna.applyManualVin(id, vin, appSettings.onlineSpecLookup)
        _session.value = _session.value.copy(
            vin = vin, vinSource = "MANUAL", needsIdentification = !result.complete, identificationNote = result.onlineNote,
        )
        return result
    }

    /** Sets one field by hand; it is marked as yours and never overwritten by lookups. */
    suspend fun updateSpecs(field: String, update: VehicleSpecs.() -> VehicleSpecs) {
        val id = activeVehicleId() ?: return
        dna.setField(id, update, field)
    }

    fun dismissIdentification() {
        _session.value = _session.value.copy(needsIdentification = false)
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
        return result
    }

    /**
     * Switches the active vehicle without dropping the adapter connection.
     *
     * Polling continues, but subsequent scans, telemetry rows and reports are attributed to the newly
     * selected vehicle. The previous vehicle's stored data is left untouched.
     */
    fun setVehicle(vehicle: VehicleEntity) {
        vehicleId = vehicle.id
        _session.value = _session.value.copy(vehicle = vehicle, vin = vehicle.vin, needsIdentification = false)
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
        _session.value = _session.value.copy(
            connectionState = ConnectionState.CONNECTING,
            error = null,
            isDemo = demo,
            warnings = emptyList(),
            discovering = false,
        )
        return try {
            val result = connectionManager.connect(adapter)
            val client = connectionManager.client ?: throw ObdException(ObdError.Unknown("Client missing after connect"))

            // VIN first: it decides which garage profile (and which specs) this car is.
            _session.value = _session.value.copy(discovering = true, discoveryProgress = "Identifying the vehicle…")
            val can11 = result.protocol?.number in setOf("6", "8")
            val vinRead = runCatching { PidDiscoveryService(client).identify(can11) }.getOrNull()
                ?: demoScenario?.takeIf { demo }?.let { PidDiscoveryService.VinRead(it.vin, PidDiscoveryService.VinSource.MODE_09) }
            val vin = vinRead?.vin

            val vehicle = ensureVehicle(adapter, result.adapterInfo, result.protocol, demo, vin)
            vehicleId = vehicle.id
            if (vin != null && vehicle.vin != vin) vehicleRepository.updateVin(vehicle.id, vin)
            analyzer.reset()
            lastIngested.clear()
            coach.reset()
            tripLogger.reset()
            _tripActive.value = false
            ecuFuel = null
            _specs.value = dna.specs(vehicle.id)
            coach.configure(_specs.value ?: VehicleSpecs())
            configureAnalyzer(vehicle)
            followSpecs(vehicle.id)
            _analysis.value = AnalysisSnapshot()
            _monitorTests.value = null
            _vehicleInfo.value = null
            _driveCycle.value = null
            settings.setLastVehicle(vehicle.id)

            val newScheduler = TelemetryScheduler(client, if (demo) DataSource.DEMO else DataSource.LIVE)
            scheduler = newScheduler

            _session.value = _session.value.copy(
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
            )

            val discovery = runCatching { PidDiscoveryService(client).discover() }.getOrNull()
            val supported = discovery?.supportedPids ?: emptySet()

            // PID 51 (fuel type) once, before polling, so fuel maths is right from the first sample.
            if (0x51 in supported) {
                ecuFuel = runCatching { client.queryPid(0x51, 3_000) }.getOrNull()
                    ?.firstOrNull()?.let { FuelKind.fromPid51(it) }?.takeIf { it != FuelKind.UNKNOWN }
            }
            identifyInBackground(vehicle, vin, vinRead?.source?.name, demo)

            if (supported.isEmpty()) {
                // No bitmap support: fall back to the core high-priority PIDs so the dashboard has data,
                // and tell the user that capability detection was limited.
                newScheduler.configure(FALLBACK_PIDS)
            } else {
                newScheduler.configure(supported)
            }
            newScheduler.start(scope)
            startCollectors(newScheduler)

            telemetryRepository.saveSupportedPids(vehicle.id, supported)
            val updatedVehicle = vehicleRepository.findVehicle(vehicle.id) ?: vehicle
            _session.value = _session.value.copy(
                supportedPids = supported,
                discovering = false,
                discoveryProgress = null,
                vin = vin,
                vehicle = updatedVehicle,
                warnings = result.warnings + if (supported.isEmpty()) {
                    listOf("The vehicle bitmap could not be read; polling a core PID set instead.")
                } else {
                    emptyList()
                },
            )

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
            settings.setLastAdapter(adapter.id, mode.name)
            Result.success(Unit)
        } catch (t: Throwable) {
            val error = (t as? ObdException)?.error
                ?: ObdError.Transport(t.message ?: "Connection failed")
            _session.value = _session.value.copy(
                connectionState = connectionManager.state.value,
                error = error,
                discovering = false,
                discoveryProgress = null,
            )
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
        telemetryJob?.cancel()
        statsJob?.cancel()
        telemetryRepository.start(vehicleId)
        telemetryJob = scope.launch {
            newScheduler.readings.collect { map ->
                _readings.value = map
                ingest(map)
                buffer.append(map.values.filter { it.status.isUsable })
                map.values.forEach { telemetryRepository.offer(it) }
            }
        }
        statsJob = scope.launch {
            launch {
                // Readings stop changing when the ECU goes silent (ignition off); keep the trip logger ticking.
                while (true) {
                    delay(2_000)
                    ingest(_readings.value)
                }
            }
            newScheduler.stats.collect { _schedulerStats.value = it }
        }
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

    /** Runs a full DTC scan plus readiness and freeze frame, and persists it. */
    suspend fun runDiagnostics(readFreezeFrame: Boolean = true): DtcScan? {
        val client = connectionManager.client ?: run {
            _session.value = _session.value.copy(error = ObdError.NotConnected())
            return null
        }
        return try {
            val service = DtcService(client)
            val scan = service.scan()
            val readiness = service.readMonitorStatus()?.readiness ?: Readiness.Unavailable
            val freeze = if (readFreezeFrame) {
                runCatching { FreezeFrameService(client).read() }.getOrNull()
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
            _session.value = _session.value.copy(
                lastScan = scan,
                readiness = readiness,
                lastScanId = scanId,
                lastFreezeFrame = freeze,
                error = null,
            )
            scan
        } catch (t: Throwable) {
            val error = (t as? ObdException)?.error ?: ObdError.Unknown(t.message ?: "Scan failed")
            _session.value = _session.value.copy(error = error)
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
        _session.value = _session.value.copy(clearInProgress = true)
        return try {
            val result = DtcService(client).clearCodes()
            if (!result.success) {
                _session.value = _session.value.copy(clearInProgress = false)
                return result
            }
            delay(1_500) // ECUs need a moment before answering again after a clear
            val rescanned = runDiagnostics(readFreezeFrame = false)
            vehicleRepository.recordCodeClearEvent(
                vehicleId = vehicleId,
                clearedCodes = before?.stored?.map { it.code } ?: emptyList(),
                adapterName = _session.value.adapterInfo?.displayName,
                protocol = _session.value.protocol?.name,
            )
            val remaining = rescanned?.stored?.size
            _session.value = _session.value.copy(clearInProgress = false)
            DtcService.ClearResult(
                success = true,
                message = buildString {
                    append("The ECU accepted the clear request.")
                    if (remaining != null) append(" Stored codes now: $remaining.")
                    append(" Readiness monitors will be incomplete until drive cycles are completed.")
                    append(" Permanent codes cannot be removed with Service 04.")
                },
            )
        } catch (t: Throwable) {
            _session.value = _session.value.copy(clearInProgress = false)
            DtcService.ClearResult(false, "Clear failed: ${t.message}")
        }
    }

    suspend fun rediscoverPids() {
        val client = connectionManager.client ?: return
        _session.value = _session.value.copy(discovering = true, discoveryProgress = "Re-reading supported PIDs…")
        val result = runCatching { PidDiscoveryService(client).discover() }.getOrNull()
        if (result != null) {
            scheduler?.configure(result.supportedPids)
            telemetryRepository.saveSupportedPids(vehicleId, result.supportedPids)
            _session.value = _session.value.copy(supportedPids = result.supportedPids)
        }
        _session.value = _session.value.copy(discovering = false, discoveryProgress = null)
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
            _session.value = _session.value.copy(vin = report.vin)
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
