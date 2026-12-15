package com.autopilot.obd.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.autopilot.obd.communication.adapter.AdapterProfile
import com.autopilot.obd.communication.adapter.DiscoveredAdapter
import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.communication.ble.BleObdAdapter
import com.autopilot.obd.communication.ble.BleScanner
import com.autopilot.obd.communication.bluetooth.BluetoothClassicAdapter
import com.autopilot.obd.communication.bluetooth.BluetoothClassicDiscovery
import com.autopilot.obd.communication.usb.UsbDiscoveryManager
import com.autopilot.obd.communication.wifi.WifiObdAdapter
import com.autopilot.obd.communication.wifi.WifiStateInspector
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.core.permissions.AppPermission
import com.autopilot.obd.core.permissions.PermissionHelper
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.database.entities.DiagnosticScanEntity
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.di.AppContainer
import com.autopilot.obd.diagnostics.dtc.DtcService
import com.autopilot.obd.reports.ReportFile
import com.autopilot.obd.telemetry.scheduler.SchedulerStats
import com.autopilot.obd.telemetry.models.TelemetryBuffer
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.vehicle.profiles.AppSettings
import com.autopilot.obd.vehicle.profiles.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Application-scoped ViewModel.
 *
 * Holds no Android UI references; it translates user intents into session calls and exposes plain
 * immutable state for Compose. All I/O happens in [viewModelScope] or the container scope.
 */
class AutoPilotViewModel(
    private val container: AppContainer,
    private val appContext: Context,
) : ViewModel() {

    private companion object {
        const val NO_VEHICLE = "Nothing was saved: connect to your car once first, so the app has a vehicle to save it to."
    }

    private val session = container.sessionController

    val settings: StateFlow<AppSettings> = container.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val themeMode: StateFlow<ThemeMode> = settings.mapState(viewModelScope) { it.themeMode }

    val sessionState = session.session
    val readings = session.readings
    val schedulerStats = session.schedulerStats
    val connectionState = session.connectionState

    private val _connection = MutableStateFlow(ConnectionUiState())
    val connection = _connection.asStateFlow()

    private val _diagnostics = MutableStateFlow(DiagnosticsUiState())
    val diagnostics = _diagnostics.asStateFlow()

    private val _pinned = MutableStateFlow<Set<Int>>(emptySet())
    val pinned: StateFlow<Set<Int>> = _pinned.asStateFlow()

    private val _liveExplorer = MutableStateFlow(LiveExplorerState())
    val liveExplorer = _liveExplorer.asStateFlow()

    private val _reportMessage = MutableStateFlow<String?>(null)
    val reportMessage: StateFlow<String?> = _reportMessage.asStateFlow()

    private val _reportFile = MutableStateFlow<ReportFile?>(null)
    val reportFile: StateFlow<ReportFile?> = _reportFile.asStateFlow()

    private val _vehicles = MutableStateFlow<List<VehicleEntity>>(emptyList())
    val vehicles: StateFlow<List<VehicleEntity>> = _vehicles.asStateFlow()

    private val _scanHistory = MutableStateFlow<List<DiagnosticScanEntity>>(emptyList())
    val scanHistory: StateFlow<List<DiagnosticScanEntity>> = _scanHistory.asStateFlow()

    private val _accessPoint = MutableStateFlow<WifiStateInspector.State?>(null)
    val accessPoint: StateFlow<WifiStateInspector.State?> = _accessPoint.asStateFlow()

    private var bleScanJob: Job? = null
    private val bleScanner = BleScanner(appContext)
    private val classicDiscovery = BluetoothClassicDiscovery(appContext)
    private val wifiInspector = WifiStateInspector(appContext)
    private val usbDiscovery = UsbDiscoveryManager(appContext)

    init {
        viewModelScope.launch {
            container.vehicleRepository.observeVehicles().collect { _vehicles.value = it }
        }
        viewModelScope.launch {
            // Results and messages on the Diagnostics screens belong to one car. Drop them when the car or connection changes.
            sessionState.map { it.vehicle?.id to (it.connectionState == ConnectionState.CONNECTING) }.distinctUntilChanged().drop(1).collect {
                _diagnostics.value = _diagnostics.value.copy(
                    codes = emptyList(), scanId = null, readiness = com.autopilot.obd.diagnostics.dtc.Readiness.Unavailable, error = null, clearMessage = null,
                )
            }
        }
        viewModelScope.launch {
            container.vehicleRepository.observeRecentScans(100).collect { _scanHistory.value = it }
        }
        viewModelScope.launch {
            settings.collect { prefs ->
                DiagnosticLog.verboseRawTraffic = prefs.verboseLogging
                _connection.value = _connection.value.copy(
                    wifiHost = prefs.wifiHost,
                    wifiPort = prefs.wifiPort,
                )
            }
        }
    }

    // ---------------------------------------------------------------- discovery

    fun refreshClassicDevices() {
        _connection.value = _connection.value.copy(scanning = true, scanError = null)
        viewModelScope.launch {
            val devices = runCatching { classicDiscovery.listBondedDevices() }
                .getOrElse { emptyList() }
            _connection.value = _connection.value.copy(
                scanning = false,
                classicDevices = devices,
                scanError = if (devices.isEmpty()) {
                    "No paired Bluetooth devices found. Pair your ELM327 adapter in Android Bluetooth settings first."
                } else {
                    null
                },
            )
        }
    }

    fun startBleScan() {
        if (bleScanJob?.isActive == true) return
        _connection.value = _connection.value.copy(scanning = true, bleDevices = emptyList(), scanError = null)
        bleScanner.start(
            onFound = { device ->
                val existing = _connection.value.bleDevices
                if (existing.none { it.id == device.id }) {
                    _connection.value = _connection.value.copy(bleDevices = existing + device)
                }
            },
            onError = { message ->
                _connection.value = _connection.value.copy(scanning = false, scanError = message)
            },
        )
        bleScanJob = viewModelScope.launch {
            delay(15_000)
            stopBleScan()
        }
    }

    fun stopBleScan() {
        bleScanner.stop()
        bleScanJob?.cancel()
        bleScanJob = null
        _connection.value = _connection.value.copy(scanning = false)
    }

    fun refreshUsbDevices() {
        val devices = runCatching { usbDiscovery.listDevices() }.getOrElse { emptyList() }
        _connection.value = _connection.value.copy(
            usbDevices = devices,
            scanError = if (devices.isEmpty()) {
                "No USB OBD adapter detected. Connect it with an OTG cable; USB serial drivers are not bundled in this release."
            } else {
                null
            },
        )
    }

    fun refreshAccessPoint() {
        viewModelScope.launch {
            _accessPoint.value = runCatching { wifiInspector.inspect() }.getOrNull()
        }
    }

    fun setWifiTarget(host: String, port: Int) {
        _connection.value = _connection.value.copy(wifiHost = host, wifiPort = port)
        viewModelScope.launch { container.settingsRepository.setWifi(host, port) }
    }

    fun testWifi(host: String, port: Int) {
        viewModelScope.launch {
            _connection.value = _connection.value.copy(wifiTesting = true, wifiTestResult = null)
            val reachable = runCatching { wifiInspector.testTcp(host, port) }.getOrDefault(false)
            _connection.value = _connection.value.copy(
                wifiTesting = false,
                wifiTestResult = if (reachable) {
                    "Port $port is reachable. You can connect."
                } else {
                    "Could not reach $host:$port. Join the adapter's Wi-Fi network and check the IP."
                },
            )
        }
    }

    // ---------------------------------------------------------------- connection

    fun connectClassic(device: DiscoveredAdapter) {
        viewModelScope.launch {
            val bluetoothDevice = classicDiscovery.findDevice(device.id)
            if (bluetoothDevice == null) {
                _connection.value = _connection.value.copy(lastError = "Device ${device.name} is no longer available.")
                return@launch
            }
            connectInternal(BluetoothClassicAdapter(appContext, bluetoothDevice, device.profile), ConnectionMode.BLUETOOTH_CLASSIC)
        }
    }

    fun connectBle(device: DiscoveredAdapter) {
        viewModelScope.launch {
            stopBleScan()
            connectInternal(
                BleObdAdapter(
                    context = appContext,
                    deviceAddress = device.id,
                    profile = device.profile ?: AdapterProfile.GENERIC_BLE,
                    deviceName = device.name,
                ),
                ConnectionMode.BLE,
            )
        }
    }

    fun connectWifi(host: String, port: Int) {
        viewModelScope.launch {
            container.settingsRepository.setWifi(host, port)
            connectInternal(WifiObdAdapter(appContext, host, port), ConnectionMode.WIFI)
        }
    }

    fun connectDemo(scenario: DemoScenario) {
        viewModelScope.launch {
            session.prepareDemo(scenario)
            connectInternal(container.demoAdapter(scenario), ConnectionMode.DEMO)
        }
    }

    fun connectUsb(device: DiscoveredAdapter) {
        viewModelScope.launch {
            val usbDevice = usbDiscovery.find(device.id.removePrefix("usb:").toIntOrNull() ?: -1)
            if (usbDevice == null) {
                _connection.value = _connection.value.copy(lastError = "USB device is no longer attached.")
                return@launch
            }
            if (!usbDiscovery.hasPermission(usbDevice)) {
                usbDiscovery.requestPermission(usbDevice)
                delay(400)
            }
            connectInternal(com.autopilot.obd.communication.usb.UsbObdAdapter(appContext, usbDevice), ConnectionMode.USB)
        }
    }

    private suspend fun connectInternal(adapter: ObdAdapter, mode: ConnectionMode) {
        _connection.value = _connection.value.copy(
            connecting = true,
            lastError = null,
            connectingTo = adapter.displayName,
            connectionMode = mode,
        )
        val result = session.connect(adapter, mode)
        _connection.value = _connection.value.copy(
            connecting = false,
            connectingTo = null,
            lastError = result.exceptionOrNull()?.let { t ->
                (t as? com.autopilot.obd.core.errors.ObdException)?.error?.userMessage ?: t.message
            },
        )
    }

    fun disconnect() {
        viewModelScope.launch {
            session.disconnect()
            _diagnostics.value = DiagnosticsUiState()
            _connection.value = _connection.value.copy(lastError = null, connectingTo = null)
        }
    }

    fun dismissError() {
        _connection.value = _connection.value.copy(lastError = null, scanError = null, wifiTestResult = null)
    }

    fun clearPermissionMessage() {
        _connection.value = _connection.value.copy(permissionMessage = null)
    }

    fun notePermissionsMissing(mode: ConnectionMode, missing: List<AppPermission>) {
        _connection.value = _connection.value.copy(
            permissionMessage = if (missing.isEmpty()) null else
                "Grant ${missing.joinToString(", ") { it.title }} to use ${mode.name.lowercase().replace('_', ' ')}.",
        )
    }

    fun missingPermissions(mode: ConnectionMode): List<AppPermission> =
        PermissionHelper.missingFor(appContext, mode)

    // ---------------------------------------------------------------- diagnostics

    fun runDiagnostics() {
        viewModelScope.launch {
            _diagnostics.value = _diagnostics.value.copy(scanning = true, error = null)
            val scan = session.runDiagnostics()
            _diagnostics.value = _diagnostics.value.copy(
                scanning = false,
                readiness = sessionState.value.readiness,
                scanId = sessionState.value.lastScanId,
                error = if (scan == null) sessionState.value.error?.userMessage ?: "Scan failed." else null,
            )
            sessionState.value.lastScanId?.let { id ->
                _diagnostics.value = _diagnostics.value.copy(
                    codes = container.vehicleRepository.codesFor(id),
                )
            }
        }
    }

    fun loadScanDetails(scanId: Long) {
        viewModelScope.launch {
            val scan = container.vehicleRepository.scan(scanId)
            val codes = container.vehicleRepository.codesFor(scanId)
            val monitors = runCatching {
                container.vehicleRepository.observeMonitors(scanId).first()
            }.getOrDefault(emptyList())
            _diagnostics.value = _diagnostics.value.copy(
                selectedScan = scan,
                selectedCodes = codes,
                selectedMonitors = monitors,
                detailLoading = false,
            )
        }
    }

    fun clearCodes(confirmed: Boolean) {
        viewModelScope.launch {
            _diagnostics.value = _diagnostics.value.copy(clearing = true, clearMessage = null)
            val result: DtcService.ClearResult = session.clearCodes(confirmed)
            _diagnostics.value = _diagnostics.value.copy(
                clearing = false,
                clearMessage = result.message,
            )
            // The controller has already scanned again; show that result instead of scanning twice.
            _diagnostics.value = _diagnostics.value.copy(
                readiness = sessionState.value.readiness,
                scanId = sessionState.value.lastScanId,
                codes = sessionState.value.lastScanId?.let { container.vehicleRepository.codesFor(it) }.orEmpty(),
            )
        }
    }

    data class DiagnosticsUiState(
        val scanning: Boolean = false,
        val clearing: Boolean = false,
        val codes: List<DiagnosticCodeEntity> = emptyList(),
        val readiness: com.autopilot.obd.diagnostics.dtc.Readiness = com.autopilot.obd.diagnostics.dtc.Readiness.Unavailable,
        val scanId: Long? = null,
        val error: String? = null,
        val clearMessage: String? = null,
        val selectedScan: DiagnosticScanEntity? = null,
        val selectedCodes: List<DiagnosticCodeEntity> = emptyList(),
        val selectedMonitors: List<com.autopilot.obd.database.entities.ReadinessMonitorEntity> = emptyList(),
        val detailLoading: Boolean = false,
    )

    // ---------------------------------------------------------------- analysis, recording, deep diagnostics

    val analysis = session.analysis
    val monitorTests = session.monitorTests
    val vehicleInfo = session.vehicleInfo
    val driveCycleReadiness = session.driveCycleReadiness
    val recording = container.recordingManager.state
    val recordingLive = container.recordingManager.live

    val recordings: StateFlow<List<com.autopilot.obd.database.entities.RecordingSessionEntity>> =
        container.recordingManager.observeSessions().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ------------------------------------------------------------ vehicle DNA, coach, trips

    val specs = session.specs
    val coachState = session.coachState
    val health = session.health
    val lastTrip = session.lastTrip
    val tripActive = session.tripActive
    val benchmark = session.benchmark

    val trips: StateFlow<List<com.autopilot.obd.database.entities.TripEntity>> =
        container.database.specDao().observeTrips().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ------------------------------------------------------------ maker codes

    val makerCodes = container.makerCodes
    private val _makerResults = MutableStateFlow<Map<String, com.autopilot.obd.makercodes.MakerResult>>(emptyMap())
    val makerResults: StateFlow<Map<String, com.autopilot.obd.makercodes.MakerResult>> = _makerResults.asStateFlow()
    private val _makerReading = MutableStateFlow(false)
    val makerReading: StateFlow<Boolean> = _makerReading.asStateFlow()

    fun readMakerCodes(codes: List<com.autopilot.obd.makercodes.MakerCode>) {
        if (_makerReading.value || codes.isEmpty()) return
        _makerReading.value = true
        // Old numbers must not be mistaken for the new reading.
        _makerResults.value = _makerResults.value - codes.map { it.id }.toSet()
        viewModelScope.launch {
            try {
                // A few at a time, so a long list fills in as it goes and the dashboard stays alive.
                for (part in codes.sortedBy { it.header }.chunked(8)) {
                    if (connectionState.value != com.autopilot.obd.core.common.ConnectionState.CONNECTED) break
                    _makerResults.value = _makerResults.value + session.readMakerCodes(part)
                }
            } finally {
                _makerReading.value = false
            }
        }
    }

    fun saveMakerCodes(codes: List<com.autopilot.obd.makercodes.MakerCode>) {
        _makerResults.value = _makerResults.value - codes.map { it.id }.toSet()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { makerCodes.put(codes) }
    }
    fun deleteMakerCode(id: String) { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { makerCodes.remove(id) } }
    fun deleteMakerCar(car: String) { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { makerCodes.removeCar(car) } }

    // ------------------------------------------------------------ used-car inspections

    val inspections = container.inspections
    val inspectionList: StateFlow<List<com.autopilot.obd.database.entities.InspectionEntity>> =
        inspections.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Runs here, not in the screen, so rotating the phone does not lose the photo. */
    fun keepInspectionPhoto(id: Long, itemId: String, file: java.io.File) {
        viewModelScope.launch { inspections.keepPhoto(id, itemId, file) }
    }

    fun deleteInspection(id: Long) {
        viewModelScope.launch { inspections.delete(id) }
    }

    fun exportInspection(i: com.autopilot.obd.database.entities.InspectionEntity, done: (ReportFile?) -> Unit) {
        viewModelScope.launch {
            val result = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.inspectionPdf.export(i) { inspections.photo(i.id, it) } }
            }
            _reportMessage.value = result.exceptionOrNull()?.let { "PDF export failed: ${it.message}" }
            done(result.getOrNull())
        }
    }

    private val _benchmarkRunning = MutableStateFlow(false)
    val benchmarkRunning: StateFlow<Boolean> = _benchmarkRunning.asStateFlow()

    private val _specMessage = MutableStateFlow<String?>(null)
    val specMessage: StateFlow<String?> = _specMessage.asStateFlow()

    init {
        // Show the last-used car's specs even before connecting (garage / My Car screens).
        viewModelScope.launch {
            val id = runCatching { container.settingsRepository.settings.first().lastVehicleId }.getOrDefault(0L)
            if (session.specs.value == null) session.followVehicle(id)
        }
    }

    /** Whether the current car is a diesel; null while the fuel is unknown. */
    fun knownDiesel(): Boolean? = session.specs.value?.fuel
        ?.takeIf { it != com.autopilot.obd.analysis.FuelKind.UNKNOWN }?.let { it == com.autopilot.obd.analysis.FuelKind.DIESEL }

    fun applyCatalog(entry: com.autopilot.obd.vehicle.specs.CatalogEntry, year: Int?) {
        viewModelScope.launch {
            _specMessage.value = if (session.applyCatalog(entry, year)) "Specs set: ${entry.make} ${entry.model} ${entry.variant}" else NO_VEHICLE
        }
    }

    fun applyManualVin(vin: String) {
        viewModelScope.launch {
            val r = session.applyManualVin(vin)
            _specMessage.value = when {
                r == null -> NO_VEHICLE
                r.complete -> "Vehicle identified: ${r.specs.title}"
                else -> listOfNotNull("VIN saved.", r.onlineNote, "Choose the model below to fill in the specs.").joinToString(" ")
            }
        }
    }

    fun updateSpecs(field: String, update: com.autopilot.obd.vehicle.specs.VehicleSpecs.() -> com.autopilot.obd.vehicle.specs.VehicleSpecs) {
        viewModelScope.launch { if (!session.updateSpecs(field, update)) _specMessage.value = NO_VEHICLE }
    }

    fun clearSpecMessage() { _specMessage.value = null }
    fun dismissIdentification() = session.dismissIdentification()


    fun runBenchmark() {
        if (_benchmarkRunning.value) return
        viewModelScope.launch {
            _benchmarkRunning.value = true
            try { session.runBenchmark() } finally { _benchmarkRunning.value = false }
        }
    }

    suspend fun nhtsaModels(make: String, year: Int): List<String> =
        if (settings.value.onlineSpecLookup) com.autopilot.obd.vehicle.specs.NhtsaClient().models(make, year) else emptyList()

    suspend fun trip(id: Long) = container.database.specDao().trip(id)

    fun deleteTrip(id: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            val dao = container.database.specDao()
            // The trip's own recording goes with it; one the user started stays in Recordings.
            dao.trip(id)?.recordingId?.let { rec ->
                if (container.database.recordingDao().session(rec)?.auto == true) container.recordingManager.delete(rec)
            }
            dao.deleteTrip(id)
            onDone()
        }
    }

    /** All finished trips of one car, oldest first. */
    suspend fun tripsOf(vehicleId: Long) = container.database.specDao().tripsOf(vehicleId)


    fun setTripKeep(id: Long, keep: Boolean) = viewModelScope.launch {
        container.database.specDao().setTripKeep(id, keep)
        // Un-keeping may put the total over the limit.
        if (!keep) container.recordingManager.pruneTripRecordings(settings.value.tripRecordingsKept)
    }

    fun setRecordTrips(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setRecordTrips(enabled) }

    fun setTripRecordingsKept(count: Int) = viewModelScope.launch {
        container.settingsRepository.setTripRecordingsKept(count)
        container.recordingManager.pruneTripRecordings(count)
    }

    /** Size of the app's database file, MB: mostly sensor recordings. */
    suspend fun databaseSizeMb(): Double = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        listOf("", "-wal").sumOf { appContext.getDatabasePath(com.autopilot.obd.database.AutoPilotDatabase.NAME + it).length() } / 1_048_576.0
    }

    fun setOnlineSpecLookup(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setOnlineSpecLookup(enabled) }
    fun setVoiceCoaching(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setVoiceCoaching(enabled) }
    fun setAutoTrips(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setAutoTrips(enabled) }

    private val _deepScan = MutableStateFlow(DeepScanState())
    val deepScan: StateFlow<DeepScanState> = _deepScan.asStateFlow()

    data class DeepScanState(
        val readingTests: Boolean = false,
        val readingInfo: Boolean = false,
        val readingCycle: Boolean = false,
    )

    fun startRecording() {
        viewModelScope.launch {
            if (!session.startRecording()) _reportMessage.value = "Connect to a vehicle before recording."
        }
    }

    fun stopRecording() {
        viewModelScope.launch { container.recordingManager.stop() }
    }

    fun readMonitorTests() {
        if (_deepScan.value.readingTests) return
        viewModelScope.launch {
            _deepScan.value = _deepScan.value.copy(readingTests = true)
            session.readMonitorTests()
            _deepScan.value = _deepScan.value.copy(readingTests = false)
        }
    }

    fun readVehicleInfo() {
        if (_deepScan.value.readingInfo) return
        viewModelScope.launch {
            _deepScan.value = _deepScan.value.copy(readingInfo = true)
            session.readVehicleInfo()
            _deepScan.value = _deepScan.value.copy(readingInfo = false)
        }
    }

    fun readDriveCycle() {
        if (_deepScan.value.readingCycle) return
        viewModelScope.launch {
            _deepScan.value = _deepScan.value.copy(readingCycle = true)
            session.readDriveCycleReadiness()
            _deepScan.value = _deepScan.value.copy(readingCycle = false)
        }
    }

    /** Replays a stored recording through the analyzer. */
    suspend fun analyseRecording(id: Long) = container.recordingManager.analyse(id)

    suspend fun recordingSession(id: Long) = container.recordingManager.session(id)

    fun deleteRecording(id: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            container.recordingManager.delete(id)
            onDone()
        }
    }

    fun exportRecording(id: Long) {
        viewModelScope.launch {
            runCatching {
                val s = container.recordingManager.session(id) ?: error("Recording not found")
                val rows = container.recordingManager.samples(id)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.csvWriter.exportRecording(s, rows) }
            }.onSuccess {
                _reportFile.value = it
                _reportMessage.value = "Recording exported: ${it.displayName}"
            }.onFailure { _reportMessage.value = "Export failed: ${it.message}" }
        }
    }

    // ---------------------------------------------------------------- live data

    fun togglePin(pid: Int) {
        val next = if (pid in _pinned.value) _pinned.value - pid else _pinned.value + pid
        _pinned.value = next
        session.setPinnedPids(next)
    }

    fun setExplorerQuery(query: String) {
        _liveExplorer.value = _liveExplorer.value.copy(query = query)
    }

    fun setExplorerCategory(category: String?) {
        _liveExplorer.value = _liveExplorer.value.copy(category = category)
    }

    fun setExplorerSort(sort: ExplorerSort) {
        _liveExplorer.value = _liveExplorer.value.copy(sort = sort)
    }

    fun setExplorerShowUnsupported(show: Boolean) {
        _liveExplorer.value = _liveExplorer.value.copy(showUnsupported = show)
    }

    fun setChartSelection(pids: Set<Int>) {
        _liveExplorer.value = _liveExplorer.value.copy(chartPids = pids)
    }

    fun rediscoverPids() {
        viewModelScope.launch { session.rediscoverPids() }
    }

    data class LiveExplorerState(
        val query: String = "",
        val category: String? = null,
        val sort: ExplorerSort = ExplorerSort.PRIORITY,
        val showUnsupported: Boolean = false,
        val chartPids: Set<Int> = emptySet(),
    )

    enum class ExplorerSort(val label: String) {
        PID("PID"),
        NAME("Name"),
        PRIORITY("Priority"),
        VALUE("Value"),
    }

    // ---------------------------------------------------------------- settings

    fun setTheme(mode: ThemeMode) = viewModelScope.launch { container.settingsRepository.setTheme(mode) }
    fun setUnits(system: String) = viewModelScope.launch { container.settingsRepository.setUnits(system) }
    fun setVerboseLogging(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setVerboseLogging(enabled) }
    fun setKeepScreenOn(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setKeepScreenOn(enabled) }
    fun setRetention(days: Int) = viewModelScope.launch { container.settingsRepository.setRetention(days) }
    fun setHaptics(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setHaptics(enabled) }

    fun updateVehicleProfile(id: Long, name: String, manufacturer: String?, model: String?, year: Int?, fuel: String?, engine: String?) {
        viewModelScope.launch {
            container.vehicleRepository.updateProfile(id, name, manufacturer, model, year, fuel, engine)
            session.applyProfileEdit(id, manufacturer, model, year, fuel)
        }
    }

    fun diagnosticLog(): String = DiagnosticLog.asText()

    // ---------------------------------------------------------------- reports

    fun exportCsvSnapshot() {
        viewModelScope.launch {
            val readingsNow = readings.value.values
            if (readingsNow.isEmpty()) {
                _reportMessage.value = "No readings to export yet."
                return@launch
            }
            runCatching {
                container.csvWriter.exportSnapshot(readingsNow, sessionState.value.vehicle?.name ?: "Vehicle")
            }.onSuccess { file ->
                _reportFile.value = file
                _reportMessage.value = "Snapshot exported: ${file.displayName}"
            }.onFailure { _reportMessage.value = "Export failed: ${it.message}" }
        }
    }

    fun exportCsvStored(vehicleId: Long, fromMs: Long, toMs: Long) {
        viewModelScope.launch {
            runCatching { container.csvWriter.exportStored(vehicleId, fromMs, toMs) }
                .onSuccess {
                    _reportFile.value = it
                    _reportMessage.value = "Telemetry exported: ${it.displayName}"
                }
                .onFailure { _reportMessage.value = "Export failed: ${it.message}" }
        }
    }

    fun exportLiveCsv(hours: Int = 1) {
        viewModelScope.launch {
            val from = System.currentTimeMillis() - hours * 60L * 60_000
            // The buffer in memory covers only the last minutes of fast sensors; the database has the whole hour.
            val id = sessionState.value.vehicle?.id
            val stored = if (id != null) runCatching { container.telemetryRepository.samplesInRange(id, from, System.currentTimeMillis()).isNotEmpty() }.getOrDefault(false) else false
            if (stored) {
                exportCsvStored(id!!, from, System.currentTimeMillis())
                return@launch
            }
            val data = session.telemetryBuffer.window(from)
            if (data.isEmpty()) {
                _reportMessage.value = "No buffered telemetry in the selected range."
                return@launch
            }
            runCatching {
                container.csvWriter.exportLive(data, sessionState.value.vehicle?.name ?: "Vehicle", sessionState.value.vehicle?.let { if (sessionState.value.isDemo) "DEMO" else "LIVE" } ?: "LIVE", from)
            }.onSuccess {
                _reportFile.value = it
                _reportMessage.value = "Exported ${it.displayName}"
            }.onFailure { _reportMessage.value = "Export failed: ${it.message}" }
        }
    }

    fun exportPdf(scanId: Long) {
        viewModelScope.launch {
            val scan = container.vehicleRepository.scan(scanId)
            if (scan == null) {
                _reportMessage.value = "That scan is no longer available."
                return@launch
            }
            val codes = container.vehicleRepository.codesFor(scanId)
            val monitors = runCatching {
                container.vehicleRepository.observeMonitors(scanId).first()
            }.getOrDefault(emptyList())
            val vehicle = container.vehicleRepository.findVehicle(scan.vehicleId)
            val freeze = container.vehicleRepository.freezeFrame(scanId)
            val monitorPairs = monitors.mapNotNull { m ->
                runCatching { com.autopilot.obd.diagnostics.dtc.MonitorKey.valueOf(m.key) to
                    com.autopilot.obd.diagnostics.dtc.MonitorState.valueOf(m.state) }.getOrNull()
            }
            runCatching {
                container.pdfWriter.export(
                    scanId = scanId,
                    vehicle = vehicle,
                    scan = scan,
                    codes = codes,
                    readiness = monitorPairs,
                    freezeFramePayload = freeze?.payload,
                )
            }.onSuccess {
                _reportFile.value = it
                _reportMessage.value = "PDF report ready: ${it.displayName}"
            }.onFailure { _reportMessage.value = "PDF export failed: ${it.message}" }
        }
    }

    fun clearReportMessage() {
        _reportMessage.value = null
    }

    /**
     * Hands a generated report to another app (Files, Drive, email, chat) through the FileProvider
     * declared in the manifest.
     *
     * Reports are written to app-private storage, which the user cannot browse directly, so without
     * this step an export would be unreachable despite the UI saying it is ready.
     */
    fun shareReport(file: ReportFile, context: Context, chooserTitle: String = "Share report") {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file.file,
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = file.mimeType
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, file.displayName)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // The chooser and the eventual target read the grant from clipData. Without it the
                // sharesheet logs a permission denial and the receiving app may not be able to open
                // the file at all.
                clipData = android.content.ClipData.newUri(
                    context.contentResolver,
                    file.displayName,
                    uri,
                )
            }
            val chooser = android.content.Intent.createChooser(intent, chooserTitle)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }.onFailure {
            _reportMessage.value = "Could not open share sheet: ${it.message}"
        }
    }

    // ---------------------------------------------------------------- helpers

    val telemetryBuffer: TelemetryBuffer get() = session.telemetryBuffer

    fun readingFor(pid: Int): SensorReading? = readings.value[pid]

    fun switchVehicle(vehicle: VehicleEntity) {
        viewModelScope.launch {
            session.setVehicle(vehicle)
            container.settingsRepository.setLastVehicle(vehicle.id)
        }
    }

    fun supportedReadings(): List<SensorReading> {
        val pids = sessionState.value.supportedPids
        return readings.value.values
            .filter { r -> (com.autopilot.obd.telemetry.pid.PidRegistry.find(r.pid)?.requestPid ?: r.pid) in pids }
            .sortedBy { it.pid }
    }

    fun connectionSummary(): String = when (val state = connectionState.value) {
        else -> state.label
    }

    fun demoScenarios(): List<DemoScenario> = DemoScenario.entries

    fun formattedNow(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    data class ConnectionUiState(
        val connecting: Boolean = false,
        val connectingTo: String? = null,
        val connectionMode: ConnectionMode? = null,
        val lastError: String? = null,
        val scanError: String? = null,
        val permissionMessage: String? = null,
        val scanning: Boolean = false,
        val classicDevices: List<DiscoveredAdapter> = emptyList(),
        val bleDevices: List<DiscoveredAdapter> = emptyList(),
        val usbDevices: List<DiscoveredAdapter> = emptyList(),
        val wifiHost: String = "192.168.0.10",
        val wifiPort: Int = 35000,
        val wifiTesting: Boolean = false,
        val wifiTestResult: String? = null,
    )

    class Factory(private val container: AppContainer, private val context: Context) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            @Suppress("UNCHECKED_CAST")
            return AutoPilotViewModel(container, context.applicationContext) as T
        }
    }
}

// Small extension so mapState is available without importing the experimental API everywhere.
private fun <T, R> StateFlow<T>.mapState(scope: kotlinx.coroutines.CoroutineScope, transform: (T) -> R): StateFlow<R> {
    val result = MutableStateFlow(transform(value))
    scope.launch {
        collect { result.value = transform(it) }
    }
    return result.asStateFlow()
}
