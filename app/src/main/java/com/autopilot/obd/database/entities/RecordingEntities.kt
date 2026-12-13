package com.autopilot.obd.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A user-started recording: every decoded sample between Start and Stop. */
@Entity(tableName = "recording_sessions", indices = [Index("vehicleId")])
data class RecordingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val vehicleName: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val sampleCount: Int = 0,
    val distanceKm: Double? = null,
    val fuelUsedL: Double? = null,
    val findingCount: Int = 0,
    val source: String,
    val fuelType: String? = null,
    /** Engine size and ethanol share at recording time, so a replay uses the same fuel maths. */
    val displacementL: Double? = null,
    val ethanolPct: Double? = null,
)

/** One sample of one PID. Stored in metric units, exactly as decoded. */
@Entity(tableName = "recording_samples", indices = [Index("sessionId")])
data class RecordingSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val pid: Int,
    val timestampMs: Long,
    val value: Double,
)
