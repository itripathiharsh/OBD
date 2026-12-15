package com.autopilot.obd.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.autopilot.obd.database.entities.AdapterEntity
import com.autopilot.obd.database.entities.ConnectionHistoryEntity
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.database.entities.DiagnosticScanEntity
import com.autopilot.obd.database.entities.FreezeFrameEntity
import com.autopilot.obd.database.entities.ReadinessMonitorEntity
import com.autopilot.obd.database.entities.SupportedPidEntity
import com.autopilot.obd.database.entities.TelemetryEntity
import com.autopilot.obd.database.entities.VehicleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleDao {
    @Query("SELECT * FROM vehicles ORDER BY lastConnectionMs DESC")
    fun observeAll(): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE id = :id")
    fun observe(id: Long): Flow<VehicleEntity?>

    @Query("SELECT * FROM vehicles WHERE id = :id")
    suspend fun find(id: Long): VehicleEntity?

    @Query("SELECT * FROM vehicles WHERE isDemo = 0 ORDER BY lastConnectionMs DESC LIMIT 1")
    suspend fun mostRecentReal(): VehicleEntity?

    @Insert
    suspend fun insert(vehicle: VehicleEntity): Long

    @Query(
        """
        UPDATE vehicles SET lastConnectionMs = :now, protocol = COALESCE(:protocol, protocol),
        adapterName = COALESCE(:adapterName, adapterName), vin = COALESCE(:vin, vin),
        manufacturer = COALESCE(:manufacturer, manufacturer),
        modelYear = COALESCE(:modelYear, modelYear)
        WHERE id = :id
        """,
    )
    suspend fun touch(
        id: Long,
        now: Long,
        protocol: String?,
        adapterName: String?,
        vin: String? = null,
        manufacturer: String? = null,
        modelYear: Int? = null,
    )

    @Query("UPDATE vehicles SET vin = :vin WHERE id = :id")
    suspend fun updateVin(id: Long, vin: String?)

    @Query("UPDATE vehicles SET name = :name, manufacturer = :manufacturer, model = :model, modelYear = :modelYear, fuelType = :fuelType, engine = :engine WHERE id = :id")
    suspend fun updateProfile(
        id: Long,
        name: String,
        manufacturer: String?,
        model: String?,
        modelYear: Int?,
        fuelType: String?,
        engine: String?,
    )

    @Query("DELETE FROM vehicles WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface AdapterDao {
    @Query("SELECT * FROM adapters ORDER BY lastSeenMs DESC")
    fun observeAll(): Flow<List<AdapterEntity>>

    @Query("SELECT * FROM adapters WHERE identifier = :identifier")
    suspend fun find(identifier: String): AdapterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(adapter: AdapterEntity): Long
}

@Dao
interface SupportedPidDao {
    @Query("SELECT * FROM supported_pids WHERE vehicleId = :vehicleId ORDER BY pid")
    fun observe(vehicleId: Long): Flow<List<SupportedPidEntity>>

    @Query("SELECT * FROM supported_pids WHERE vehicleId = :vehicleId ORDER BY pid")
    suspend fun forVehicle(vehicleId: Long): List<SupportedPidEntity>

    @Query("SELECT pid FROM supported_pids WHERE vehicleId = :vehicleId")
    suspend fun pids(vehicleId: Long): List<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(pids: List<SupportedPidEntity>)

    @Query("DELETE FROM supported_pids WHERE vehicleId = :vehicleId")
    suspend fun deleteFor(vehicleId: Long)
}

@Dao
interface TelemetryDao {
    @Insert
    suspend fun insertAll(samples: List<TelemetryEntity>)

    @Query("SELECT * FROM telemetry_samples WHERE vehicleId = :vehicleId AND timestampMs BETWEEN :from AND :to ORDER BY timestampMs")
    suspend fun range(vehicleId: Long, from: Long, to: Long): List<TelemetryEntity>

    @Query("SELECT * FROM telemetry_samples WHERE vehicleId = :vehicleId AND pid = :pid ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun latest(vehicleId: Long, pid: Int, limit: Int): List<TelemetryEntity>

    @Query("DELETE FROM telemetry_samples WHERE timestampMs < :before")
    suspend fun deleteOlderThan(before: Long): Int

    @Query("SELECT COUNT(*) FROM telemetry_samples")
    suspend fun count(): Int
}

@Dao
interface ScanDao {
    @Insert
    suspend fun insertScan(scan: DiagnosticScanEntity): Long

    @Insert
    suspend fun insertCodes(codes: List<DiagnosticCodeEntity>)

    @Insert
    suspend fun insertFreezeFrame(frame: FreezeFrameEntity): Long

    @Insert
    suspend fun insertMonitors(monitors: List<ReadinessMonitorEntity>)

    @Query("SELECT * FROM diagnostic_scans WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC")
    fun observeScans(vehicleId: Long): Flow<List<DiagnosticScanEntity>>

    @Query("SELECT * FROM diagnostic_scans ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecentScans(limit: Int = 50): Flow<List<DiagnosticScanEntity>>

    @Query("SELECT * FROM diagnostic_scans WHERE id = :id")
    suspend fun scan(id: Long): DiagnosticScanEntity?

    @Query("SELECT * FROM diagnostic_scans WHERE id = :id")
    fun observeScan(id: Long): Flow<DiagnosticScanEntity?>

    @Query("SELECT * FROM diagnostic_codes WHERE scanId = :scanId ORDER BY code")
    suspend fun codesFor(scanId: Long): List<DiagnosticCodeEntity>

    @Query("SELECT * FROM diagnostic_codes WHERE scanId = :scanId ORDER BY code")
    fun observeCodes(scanId: Long): Flow<List<DiagnosticCodeEntity>>

    @Query("SELECT * FROM diagnostic_codes WHERE vehicleId = :vehicleId ORDER BY lastSeenMs DESC")
    fun observeCodesForVehicle(vehicleId: Long): Flow<List<DiagnosticCodeEntity>>

    @Query("SELECT * FROM diagnostic_codes WHERE vehicleId = :vehicleId AND code = :code ORDER BY lastSeenMs DESC LIMIT 1")
    suspend fun latestCode(vehicleId: Long, code: String): DiagnosticCodeEntity?

    @Query("SELECT * FROM freeze_frames WHERE scanId = :scanId LIMIT 1")
    suspend fun freezeFrame(scanId: Long): FreezeFrameEntity?

    @Query("SELECT * FROM readiness_monitors WHERE scanId = :scanId")
    fun observeMonitors(scanId: Long): Flow<List<ReadinessMonitorEntity>>

    @Query("SELECT * FROM readiness_monitors WHERE scanId = :scanId")
    suspend fun monitors(scanId: Long): List<ReadinessMonitorEntity>

    @Query("SELECT * FROM connection_history ORDER BY timestampMs DESC LIMIT :limit")
    fun observeConnections(limit: Int = 50): Flow<List<ConnectionHistoryEntity>>

    @Insert
    suspend fun insertConnection(entry: ConnectionHistoryEntity): Long

    @Query("UPDATE diagnostic_scans SET readinessComplete = :complete, readinessSummary = :summary WHERE id = :scanId")
    suspend fun updateReadiness(scanId: Long, complete: Boolean, summary: String?)

    @Transaction
    suspend fun recordScan(
        scan: DiagnosticScanEntity,
        codes: List<DiagnosticCodeEntity>,
        monitors: List<ReadinessMonitorEntity>,
        freezeFrame: FreezeFrameEntity?,
        freezeValues: List<com.autopilot.obd.database.entities.FreezeFrameValueEntity> = emptyList(),
    ): Long {
        val id = insertScan(scan)
        if (codes.isNotEmpty()) insertCodes(codes.map { it.copy(scanId = id) })
        if (monitors.isNotEmpty()) insertMonitors(monitors.map { it.copy(scanId = id) })
        if (freezeFrame != null) {
            val frameId = insertFreezeFrame(freezeFrame.copy(scanId = id))
            if (freezeValues.isNotEmpty()) insertFreezeValues(freezeValues.map { it.copy(freezeFrameId = frameId) })
        }
        return id
    }

    @Insert
    suspend fun insertFreezeValues(values: List<com.autopilot.obd.database.entities.FreezeFrameValueEntity>)

    @Query("SELECT * FROM freeze_frame_values WHERE freezeFrameId = :freezeFrameId ORDER BY id")
    suspend fun freezeValues(freezeFrameId: Long): List<com.autopilot.obd.database.entities.FreezeFrameValueEntity>

    @Query("DELETE FROM diagnostic_scans WHERE timestampMs < :before")
    suspend fun deleteScansOlderThan(before: Long): Int
}
