package com.autopilot.obd.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "vehicles")
data class VehicleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val manufacturer: String? = null,
    val model: String? = null,
    val modelYear: Int? = null,
    val fuelType: String? = null,
    val engine: String? = null,
    val vin: String? = null,
    val protocol: String? = null,
    val adapterName: String? = null,
    val firstConnectionMs: Long = System.currentTimeMillis(),
    val lastConnectionMs: Long = System.currentTimeMillis(),
    val isDemo: Boolean = false,
)

@Entity(tableName = "adapters")
data class AdapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val identifier: String,
    val displayName: String,
    val transport: String,
    val firmware: String? = null,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val successfulConnections: Int = 0,
    val notes: String? = null,
)

@Entity(
    tableName = "supported_pids",
    primaryKeys = ["vehicleId", "pid"],
    indices = [Index("vehicleId")],
)
data class SupportedPidEntity(
    val vehicleId: Long,
    val pid: Int,
    val name: String,
    val unit: String,
    val category: String,
    val discoveredMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "telemetry_samples",
    indices = [Index(value = ["vehicleId", "pid", "timestampMs"])],
)
data class TelemetryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val pid: Int,
    val value: Double,
    val unit: String,
    val status: String,
    val source: String,
    val timestampMs: Long,
)

@Entity(
    tableName = "diagnostic_codes",
    indices = [Index("vehicleId"), Index("scanId")],
)
data class DiagnosticCodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val scanId: Long,
    val code: String,
    val kind: String, // STORED / PENDING / PERMANENT
    val system: String,
    val description: String?,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val clearedMs: Long? = null,
)

@Entity(tableName = "diagnostic_scans", indices = [Index("vehicleId")])
data class DiagnosticScanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val timestampMs: Long,
    val protocol: String?,
    val adapterName: String?,
    val milOn: Boolean,
    val storedCount: Int,
    val pendingCount: Int,
    val permanentCount: Int,
    val readinessComplete: Boolean,
    val readinessSummary: String?,
    val notes: String? = null,
    val source: String,
    /** False when the ECU did not report the lamp; [milOn] then says nothing. */
    @ColumnInfo(defaultValue = "1") val milKnown: Boolean = true,
    /** [com.autopilot.obd.diagnostics.dtc.CodeRead] names: whether each list was really read. */
    @ColumnInfo(defaultValue = "OK") val storedRead: String = "OK",
    @ColumnInfo(defaultValue = "OK") val pendingRead: String = "OK",
    @ColumnInfo(defaultValue = "OK") val permanentRead: String = "OK",
    @ColumnInfo(defaultValue = "0") val isDemo: Boolean = false,
)

/** Lamp state, or null when the car did not report it. */
fun DiagnosticScanEntity.milState(): Boolean? = if (milOn) true else if (milKnown) false else null

/** True when an empty code list in this saved scan really means "no codes". */
fun DiagnosticScanEntity.codesConfirmed(): Boolean =
    storedRead == "OK" && pendingRead in setOf("OK", "UNSUPPORTED") && permanentRead in setOf("OK", "UNSUPPORTED")

@Entity(tableName = "freeze_frames", indices = [Index("scanId")])
data class FreezeFrameEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scanId: Long,
    val vehicleId: Long,
    val frameNumber: Int,
    val dtc: String?,
    val payload: String,
    val timestampMs: Long,
)

@Entity(tableName = "readiness_monitors", indices = [Index("scanId")])
data class ReadinessMonitorEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scanId: Long,
    val key: String,
    val label: String,
    val state: String,
    val sparkIgnition: Boolean,
)

@Entity(tableName = "connection_history", indices = [Index("timestampMs")])
data class ConnectionHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val adapterIdentifier: String,
    val adapterName: String,
    val transport: String,
    val protocol: String?,
    val vehicleId: Long?,
    val success: Boolean,
    val durationMs: Long,
    val errorMessage: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "user_settings")
data class UserSettingsEntity(
    @PrimaryKey val key: String,
    val value: String,
)
