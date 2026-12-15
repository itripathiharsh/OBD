package com.autopilot.obd.vehicle.repository

import com.autopilot.obd.database.dao.ScanDao
import com.autopilot.obd.database.dao.VehicleDao
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.database.entities.DiagnosticScanEntity
import com.autopilot.obd.database.entities.FreezeFrameEntity
import com.autopilot.obd.database.entities.ReadinessMonitorEntity
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.diagnostics.dtc.DiagnosticCode
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService
import kotlinx.coroutines.flow.Flow

/**
 * Persistence facade for vehicles, diagnostic scans and code history.
 *
 * History is append-only for faults: when codes are cleared on the ECU we record a clear event but
 * keep prior scans so a fault that disappears is still visible in the timeline.
 */
class VehicleRepository(
    private val vehicleDao: VehicleDao,
    private val scanDao: ScanDao,
) {
    fun observeVehicles(): Flow<List<VehicleEntity>> = vehicleDao.observeAll()
    fun observeVehicle(id: Long): Flow<VehicleEntity?> = vehicleDao.observe(id)
    suspend fun findVehicle(id: Long): VehicleEntity? = vehicleDao.find(id)
    suspend fun mostRecentReal(): VehicleEntity? = vehicleDao.mostRecentReal()
    suspend fun insertVehicle(vehicle: VehicleEntity): Long = vehicleDao.insert(vehicle)

    suspend fun updateProfile(
        id: Long,
        name: String,
        manufacturer: String?,
        model: String?,
        year: Int?,
        fuelType: String?,
        engine: String?,
    ) = vehicleDao.updateProfile(id, name, manufacturer, model, year, fuelType, engine)

    suspend fun touch(id: Long, protocol: String?, adapterName: String?, vin: String? = null) =
        vehicleDao.touch(
            id = id,
            now = System.currentTimeMillis(),
            protocol = protocol,
            adapterName = adapterName,
            vin = vin,
        )

    suspend fun updateVin(id: Long, vin: String?) = vehicleDao.updateVin(id, vin)

    fun observeScans(vehicleId: Long): Flow<List<DiagnosticScanEntity>> = scanDao.observeScans(vehicleId)
    fun observeRecentScans(limit: Int = 50): Flow<List<DiagnosticScanEntity>> = scanDao.observeRecentScans(limit)
    fun observeCodes(scanId: Long): Flow<List<DiagnosticCodeEntity>> = scanDao.observeCodes(scanId)
    suspend fun codesFor(scanId: Long): List<DiagnosticCodeEntity> = scanDao.codesFor(scanId)
    suspend fun scan(id: Long): DiagnosticScanEntity? = scanDao.scan(id)
    fun observeMonitors(scanId: Long): Flow<List<ReadinessMonitorEntity>> = scanDao.observeMonitors(scanId)
    suspend fun freezeFrame(scanId: Long): FreezeFrameEntity? = scanDao.freezeFrame(scanId)

    /**
     * The saved freeze frame of a scan, one value per sensor with its unit and raw bytes. Frames saved before
     * version 7 that were not converted fall back to the old text form.
     */
    suspend fun savedFreezeFrame(scanId: Long): FreezeFrameService.Frame? {
        val entity = scanDao.freezeFrame(scanId) ?: return null
        val rows = scanDao.freezeValues(entity.id)
        if (rows.isEmpty()) return FreezeFrameService.fromStored(entity.payload, entity.frameNumber, entity.timestampMs)
        return FreezeFrameService.Frame(
            frameNumber = entity.frameNumber,
            dtc = entity.dtc,
            values = rows.map { r ->
                val decimals = com.autopilot.obd.telemetry.pid.PidRegistry.find(r.pid)?.decimals ?: 1
                FreezeFrameService.FreezeFrameValue(r.pid, r.name, r.value, r.unit, r.raw, decimals)
            },
            timestampMs = entity.timestampMs,
        )
    }
    fun observeConnections(limit: Int = 50) = scanDao.observeConnections(limit)
    suspend fun recordConnection(entity: com.autopilot.obd.database.entities.ConnectionHistoryEntity) =
        scanDao.insertConnection(entity)

    /**
     * Stores a completed scan and its codes/monitors/freeze frame atomically.
     *
     * @return the new scan id.
     */
    suspend fun saveScan(
        vehicleId: Long,
        result: DtcScan,
        protocol: String?,
        adapterName: String?,
        source: String,
        freezeFrame: FreezeFrameService.Frame? = null,
    ): Long {
        val now = System.currentTimeMillis()
        // First-seen is carried over for every kind of code, not only stored ones.
        val existingByCode = (result.stored + result.pending + result.permanent)
            .map { it.code }
            .distinct()
            .associateWith { scanDao.latestCode(vehicleId, it) }

        val scanEntity = DiagnosticScanEntity(
            vehicleId = vehicleId,
            timestampMs = now,
            protocol = protocol,
            adapterName = adapterName,
            milOn = result.milOn == true,
            milKnown = result.milOn != null,
            storedRead = result.storedRead.name,
            pendingRead = result.pendingRead.name,
            permanentRead = result.permanentRead.name,
            isDemo = source == "DEMO",
            storedCount = result.stored.size,
            pendingCount = result.pending.size,
            permanentCount = result.permanent.size,
            readinessComplete = false,
            readinessSummary = null,
            notes = result.notes.takeIf { it.isNotEmpty() }?.joinToString("; "),
            source = source,
        )

        // The scan id is needed for child rows, so insert the scan first via the transaction helper.
        val codeRows = mutableListOf<DiagnosticCodeEntity>()
        fun addCodes(codes: List<DiagnosticCode>, kind: String) {
            codes.forEach { code ->
                val previous = existingByCode[code.code]
                codeRows += DiagnosticCodeEntity(
                    vehicleId = vehicleId,
                    scanId = 0,
                    code = code.code,
                    kind = kind,
                    system = code.system.label,
                    description = code.standardDescription,
                    firstSeenMs = previous?.firstSeenMs ?: now,
                    lastSeenMs = now,
                )
            }
        }
        addCodes(result.stored, "STORED")
        addCodes(result.pending, "PENDING")
        addCodes(result.permanent, "PERMANENT")

        val freezeEntity = freezeFrame?.let { frame ->
            FreezeFrameEntity(
                scanId = 0,
                vehicleId = vehicleId,
                frameNumber = frame.frameNumber,
                dtc = frame.dtc,
                payload = frame.values.joinToString("|") { v ->
                    "02%02X=%s".format(v.pid, v.value?.let { "%.3f".format(it) } ?: "n/a")
                } + (frame.dtc?.let { "|dtc=$it" } ?: ""),
                timestampMs = frame.timestampMs,
            )
        }

        val freezeRows = freezeFrame?.values.orEmpty().map { v ->
            com.autopilot.obd.database.entities.FreezeFrameValueEntity(freezeFrameId = 0, pid = v.pid, name = v.name, value = v.value, unit = v.unit, raw = v.raw)
        }
        return scanDao.recordScan(scanEntity, codeRows, emptyList(), freezeEntity, freezeRows)
    }

    suspend fun saveScanWithReadiness(
        vehicleId: Long,
        result: DtcScan,
        readiness: Readiness,
        protocol: String?,
        adapterName: String?,
        source: String,
        freezeFrame: FreezeFrameService.Frame? = null,
    ): Long {
        val scanId = saveScan(vehicleId, result, protocol, adapterName, source, freezeFrame)
        val monitors = readiness.monitors.map { m ->
            ReadinessMonitorEntity(
                scanId = scanId,
                key = m.key.name,
                label = m.key.label,
                state = m.state.name,
                sparkIgnition = readiness.sparkIgnition,
            )
        }
        if (monitors.isNotEmpty()) scanDao.insertMonitors(monitors)
        // Record the summary on the scan row as well, otherwise History can never show a scan as
        // ready-for-inspection even when every supported monitor has completed.
        scanDao.updateReadiness(
            scanId = scanId,
            complete = readiness.isFullyComplete,
            summary = if (!readiness.available) {
                "Readiness not reported"
            } else {
                "${readiness.completeCount}/${readiness.supported.size} monitors complete"
            },
        )
        return scanId
    }

    suspend fun recordCodeClearEvent(vehicleId: Long, clearedCodes: List<String>, adapterName: String?, protocol: String?, demo: Boolean = false) {
        val now = System.currentTimeMillis()
        val scanId = scanDao.insertScan(
            DiagnosticScanEntity(
                vehicleId = vehicleId,
                timestampMs = now,
                protocol = protocol,
                adapterName = adapterName,
                milOn = false,
                storedCount = 0,
                pendingCount = 0,
                permanentCount = 0,
                readinessComplete = false,
                readinessSummary = "Codes cleared by user",
                notes = "Cleared: ${clearedCodes.joinToString(", ").ifBlank { "none" }}. " +
                    "Permanent codes are not removed by Service 04.",
                source = "CLEAR_EVENT",
                isDemo = demo,
            ),
        )
        scanDao.insertCodes(
            clearedCodes.map { code ->
                DiagnosticCodeEntity(
                    vehicleId = vehicleId,
                    scanId = scanId,
                    code = code,
                    kind = "CLEARED",
                    system = "Cleared",
                    description = null,
                    firstSeenMs = now,
                    lastSeenMs = now,
                    clearedMs = now,
                )
            },
        )
    }

    suspend fun pruneScans(beforeMs: Long): Int = scanDao.deleteScansOlderThan(beforeMs)

    companion object {
        fun codesOf(entities: List<DiagnosticCodeEntity>) = entities
        fun monitorLabel(state: MonitorState) = state.label
    }
}
