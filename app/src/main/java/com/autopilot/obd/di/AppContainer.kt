package com.autopilot.obd.di

import android.content.Context
import com.autopilot.obd.communication.adapter.ConnectionManager
import com.autopilot.obd.database.AutoPilotDatabase
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.reports.csv.CsvReportWriter
import com.autopilot.obd.reports.pdf.PdfReportWriter
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.testing.simulator.DemoObdAdapter
import com.autopilot.obd.testing.simulator.DemoVehicleSimulator
import com.autopilot.obd.vehicle.profiles.SettingsRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Minimal manual DI.
 *
 * The app has one long-lived container created in [com.autopilot.obd.AutoPilotApp]. The connection
 * and session are process-wide singletons because an OBD link must survive screen rotation and
 * navigation; ViewModels observe them rather than owning them.
 */
class AppContainer(private val context: Context) {

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: AutoPilotDatabase by lazy { AutoPilotDatabase.build(context) }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(context) }

    val vehicleRepository: VehicleRepository by lazy {
        VehicleRepository(database.vehicleDao(), database.scanDao())
    }

    val telemetryRepository: TelemetryRepository by lazy {
        TelemetryRepository(database.telemetryDao(), database.supportedPidDao(), applicationScope)
    }

    val connectionManager: ConnectionManager by lazy { ConnectionManager(applicationScope) }

    val recordingManager: com.autopilot.obd.recording.RecordingManager by lazy {
        com.autopilot.obd.recording.RecordingManager(context, applicationScope, database.recordingDao())
    }

    val vehicleDna: com.autopilot.obd.vehicle.specs.VehicleDnaService by lazy {
        com.autopilot.obd.vehicle.specs.VehicleDnaService(database.specDao())
    }

    val voiceCoach: com.autopilot.obd.coaching.VoiceCoach by lazy { com.autopilot.obd.coaching.VoiceCoach(context) }

    val sessionController: ObdSessionController by lazy {
        ObdSessionController(
            scope = applicationScope,
            dna = vehicleDna,
            voice = voiceCoach,
            motion = com.autopilot.obd.coaching.PhoneMotion(context),
            specDao = database.specDao(),
            recordingManager = recordingManager,
            connectionManager = connectionManager,
            vehicleRepository = vehicleRepository,
            telemetryRepository = telemetryRepository,
            settings = settingsRepository,
        )
    }

    val autoConnector: com.autopilot.obd.obd.services.AutoConnector by lazy {
        com.autopilot.obd.obd.services.AutoConnector(context, sessionController, settingsRepository)
    }

    /** Shared by both checks, so that only one test uses the car at a time. */
    private val liveTests by lazy { com.autopilot.obd.inspection.LiveTests(sessionController) }

    val inspections: com.autopilot.obd.inspection.InspectionController by lazy {
        com.autopilot.obd.inspection.InspectionController(context, applicationScope, database.inspectionDao(), sessionController, liveTests)
    }

    val newVehicles: com.autopilot.obd.newvehicle.NewVehicleController by lazy {
        com.autopilot.obd.newvehicle.NewVehicleController(context, applicationScope, database.newVehicleDao(), sessionController, liveTests)
    }

    val ownership: com.autopilot.obd.ownership.OwnershipController by lazy {
        // The car the owner screens are about: the connected one, else the one used last.
        val ownerVehicle = kotlinx.coroutines.flow.combine(
            sessionController.session.map { it.vehicle }.distinctUntilChanged(),
            settingsRepository.settings.map { it.lastVehicleId }.distinctUntilChanged(),
        ) { connected, last -> connected ?: last.takeIf { it != 0L }?.let { vehicleRepository.findVehicle(it) } }
        com.autopilot.obd.ownership.OwnershipController(context, applicationScope, database.ownershipDao(), database.specDao(), ownerVehicle)
    }

    val faultWatcher: com.autopilot.obd.ownership.FaultWatcher by lazy {
        com.autopilot.obd.ownership.FaultWatcher(context, applicationScope, sessionController, database.ownershipDao())
    }

    val routeRecorder: com.autopilot.obd.ownership.RouteRecorder by lazy {
        com.autopilot.obd.ownership.RouteRecorder(context, applicationScope, sessionController, settingsRepository, database.ownershipDao())
    }

    val makerCodes: com.autopilot.obd.makercodes.MakerCodeStore by lazy { com.autopilot.obd.makercodes.MakerCodeStore(java.io.File(context.filesDir, "maker_codes.json")) }

    /** The application context, exposed for transports that need it. */
    val applicationContext: Context get() = context

    val csvWriter: CsvReportWriter by lazy { CsvReportWriter(context, vehicleRepository, telemetryRepository) }
    val pdfWriter: PdfReportWriter by lazy { PdfReportWriter(context, vehicleRepository) }
    val tripReports: com.autopilot.obd.reports.TripReportWriter by lazy { com.autopilot.obd.reports.TripReportWriter(context) }
    val inspectionPdf: com.autopilot.obd.reports.pdf.InspectionPdfWriter by lazy { com.autopilot.obd.reports.pdf.InspectionPdfWriter(context) }

    val newVehiclePdf: com.autopilot.obd.reports.pdf.NewVehiclePdfWriter by lazy { com.autopilot.obd.reports.pdf.NewVehiclePdfWriter(context) }

    /** Demo adapter factory: each connection gets a fresh simulator so state does not leak. */
    fun demoAdapter(scenario: com.autopilot.obd.testing.simulator.DemoScenario) =
        DemoObdAdapter(DemoVehicleSimulator(scenario))

    /**
     * Applies retention policies at startup and then every six hours while the process lives.
     * The retention window is re-read from settings each pass so a change takes effect without a restart.
     */
    fun scheduleMaintenance() {
        // Keep the home-screen widget in step with the connection.
        applicationScope.launch {
            sessionController.connectionState.collect {
                runCatching { com.autopilot.obd.recording.RecordingWidget.refresh(context) }
                // A brief drop is reconnected automatically; the recording waits for it instead of ending.
                val over = it == com.autopilot.obd.core.common.ConnectionState.DISCONNECTED || it == com.autopilot.obd.core.common.ConnectionState.ERROR
                if (over && recordingManager.state.value.active) recordingManager.stop()
            }
        }
        com.autopilot.obd.ownership.ReminderWorker.schedule(context)
        faultWatcher.start()
        routeRecorder.start()
        // The car's own odometer (01 A6), on cars that report it, keeps the service reminders exact.
        applicationScope.launch {
            sessionController.readings.collect { map ->
                val km = map[0xA6]?.value ?: return@collect
                val v = sessionController.session.value.vehicle ?: return@collect
                if (!sessionController.session.value.isDemo && km > 0) runCatching { ownership.carOdometer(v.id, km) }
            }
        }
        applicationScope.launch {
            while (true) {
                val settings = runCatching { settingsRepository.settings.first() }.getOrNull()
                val days = settings?.telemetryRetentionDays ?: 30
                val now = System.currentTimeMillis()
                runCatching { telemetryRepository.pruneOlderThan(now - days * 24L * 60 * 60 * 1000) }
                // Diagnostic scans are kept for one year: fault history is valuable.
                runCatching { vehicleRepository.pruneScans(now - 365L * 24 * 60 * 60 * 1000) }
                runCatching {
                    val dao = database.ownershipDao()
                    dao.deleteOrphanFreezeFrames(); dao.deleteOrphanFreezeValues()
                    // Route points of trips that were discarded (too short) or deleted; a day's grace for a running trip.
                    dao.deleteOrphanPoints(now - 24L * 60 * 60 * 1000)
                }
                kotlinx.coroutines.delay(6L * 60 * 60 * 1000)
            }
        }
    }
}

object ServiceLocator {
    @Volatile
    private var container: AppContainer? = null

    fun initialise(context: Context) {
        if (container == null) {
            synchronized(this) {
                if (container == null) {
                    container = AppContainer(context.applicationContext).also { it.scheduleMaintenance() }
                }
            }
        }
    }

    fun container(context: Context): AppContainer {
        initialise(context)
        return container!!
    }
}
