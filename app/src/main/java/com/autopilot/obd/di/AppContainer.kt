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
            specDao = database.specDao(),
            recordingManager = recordingManager,
            connectionManager = connectionManager,
            vehicleRepository = vehicleRepository,
            telemetryRepository = telemetryRepository,
            settings = settingsRepository,
        )
    }

    val inspections: com.autopilot.obd.inspection.InspectionController by lazy {
        com.autopilot.obd.inspection.InspectionController(context, applicationScope, database.inspectionDao(), sessionController)
    }

    val makerCodes: com.autopilot.obd.makercodes.MakerCodeStore by lazy { com.autopilot.obd.makercodes.MakerCodeStore(java.io.File(context.filesDir, "maker_codes.json")) }

    /** The application context, exposed for transports that need it. */
    val applicationContext: Context get() = context

    val csvWriter: CsvReportWriter by lazy { CsvReportWriter(context, vehicleRepository, telemetryRepository) }
    val pdfWriter: PdfReportWriter by lazy { PdfReportWriter(context, vehicleRepository) }
    val inspectionPdf: com.autopilot.obd.reports.pdf.InspectionPdfWriter by lazy { com.autopilot.obd.reports.pdf.InspectionPdfWriter(context) }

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
        applicationScope.launch {
            while (true) {
                val settings = runCatching { settingsRepository.settings.first() }.getOrNull()
                val days = settings?.telemetryRetentionDays ?: 30
                val now = System.currentTimeMillis()
                runCatching { telemetryRepository.pruneOlderThan(now - days * 24L * 60 * 60 * 1000) }
                // Diagnostic scans are kept for one year: fault history is valuable.
                runCatching { vehicleRepository.pruneScans(now - 365L * 24 * 60 * 60 * 1000) }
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
