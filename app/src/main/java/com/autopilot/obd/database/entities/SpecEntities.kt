package com.autopilot.obd.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Cached factory specs, one row per vehicle profile. Enum columns hold enum names. */
@Entity(tableName = "vehicle_specs")
data class VehicleSpecsEntity(
    @PrimaryKey val vehicleId: Long,
    val vin: String?,
    val make: String?,
    val model: String?,
    val year: Int?,
    val variant: String?,
    val fuel: String,
    val displacementCc: Int?,
    val cylinders: Int?,
    val aspiration: String,
    val transmission: String,
    val maxPowerHp: Double?,
    val maxPowerRpm: Int?,
    val maxTorqueNm: Double?,
    val torqueRpmLow: Int?,
    val torqueRpmHigh: Int?,
    val redlineRpm: Int?,
    val curbWeightKg: Int?,
    val tankLitres: Double?,
    val ratedCityKmpl: Double?,
    val ratedHighwayKmpl: Double?,
    val ratedCombinedKmpl: Double?,
    val fuelPricePerUnit: Double?,
    val tyreSize: String?,
    val sources: String,
    val vinSource: String?,
    val updatedAtMs: Long,
    /** Ethanol share of the petrol actually filled, percent. Null means not told. */
    val ethanolPct: Double? = null,
)

/** One automatically logged drive with its report card. */
@Entity(tableName = "trips", indices = [Index("vehicleId")])
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val vehicleName: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceKm: Double,
    val fuelUsed: Double?,
    val fuelUnit: String,
    val cost: Double?,
    val economy: Double?,
    val efficiencyPct: Double?,
    val ecoScore: Int,
    val healthScore: Int?,
    val idleSeconds: Long,
    val idleWaste: Double?,
    val maxSpeedKph: Double?,
    val harshAccelerations: Int,
    val harshBrakes: Int,
    val events: String,
    val highlight: String,
    val tip: String,
    val source: String,
    /** True while the drive is still running. The row is refreshed so a killed app loses seconds, not the trip. */
    @ColumnInfo(defaultValue = "0") val inProgress: Boolean = false,
    /** Health values measured on this drive, as JSON (see [com.autopilot.obd.analysis.TripSignals]). Empty before 1.5.0. */
    @ColumnInfo(defaultValue = "") val signals: String = "",
    /** Sensor recording of this drive, if one was made and is still kept. */
    val recordingId: Long? = null,
    /** The user asked to keep this trip's sensor recording when older ones are removed. */
    @ColumnInfo(defaultValue = "0") val keep: Boolean = false,
    /** Gears, shifting, smoothness, anticipation and cornering on this drive, as JSON (see [com.autopilot.obd.coaching.SkillSummary]). Empty before 1.7.0. */
    @ColumnInfo(defaultValue = "") val skills: String = "",
)

/** Gears learned for one car: a histogram of road speed per 1,000 rpm (see [com.autopilot.obd.coaching.GearLearner]). */
@Entity(tableName = "gear_profiles")
data class GearProfileEntity(
    @PrimaryKey val vehicleId: Long,
    val histogram: String,
    val updatedAtMs: Long,
)
