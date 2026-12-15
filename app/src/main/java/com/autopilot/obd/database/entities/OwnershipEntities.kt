package com.autopilot.obd.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One visit to the pump. True mileage comes only from these: the distance between two full tanks divided by
 * the fuel put in to refill it. [quantity] is litres for liquid fuels and kg for CNG ([unit]).
 */
@Entity(tableName = "fuel_fills", indices = [Index("vehicleId")])
data class FuelFillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val timeMs: Long,
    val odometerKm: Double,
    val quantity: Double,
    val unit: String,
    val pricePerUnit: Double? = null,
    val totalCost: Double? = null,
    /** Filled until the pump clicked off. Only full fills close a mileage interval. */
    val fullTank: Boolean = true,
    /** The fill before this one was not logged, so the interval that ends here cannot be measured. */
    val missedBefore: Boolean = false,
    val note: String? = null,
)

/**
 * A reading of the car's odometer. Sources: the user (typed in at a fill-up or service), or the car itself
 * through standard request 01 A6, which only some cars from about 2019 answer.
 */
@Entity(tableName = "odometer_readings", indices = [Index("vehicleId")])
data class OdometerReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val timeMs: Long,
    val km: Double,
    /** USER, FUEL, SERVICE or CAR. */
    val source: String,
)

/**
 * Something that comes due by distance, by time, or on a fixed date (insurance, PUC). Whichever limit is
 * reached first makes it due, as in every maker's service schedule.
 */
@Entity(tableName = "service_items", indices = [Index("vehicleId")])
data class ServiceItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    /** Stable key of a built-in item (ENGINE_OIL, PUC…) or CUSTOM. */
    val kind: String,
    val title: String,
    val intervalKm: Int? = null,
    val intervalMonths: Int? = null,
    val lastDoneMs: Long? = null,
    val lastDoneKm: Double? = null,
    /** A fixed expiry date, for documents. When set, it wins over the intervals. */
    val expiresMs: Long? = null,
    val enabled: Boolean = true,
    /** Which reminder level was last notified ("SOON@<due>" or "DUE@<due>"), so each is sent once. */
    val notified: String? = null,
    val note: String? = null,
)

/** One sensor value of a stored freeze frame, with its unit and the raw bytes the car sent. */
@Entity(tableName = "freeze_frame_values", indices = [Index("freezeFrameId")])
data class FreezeFrameValueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val freezeFrameId: Long,
    val pid: Int,
    val name: String,
    val value: Double?,
    val unit: String,
    val raw: String,
)

/** A GPS fix taken during a trip, with the car's own speed at that moment for the speedometer check. */
@Entity(tableName = "trip_points", indices = [Index(value = ["vehicleId", "tripStartMs"])])
data class TripPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    /** The trip's start time; together with [vehicleId] it identifies the trip, even before the trip row exists. */
    val tripStartMs: Long,
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val gpsSpeedKph: Float?,
    val obdSpeedKph: Float?,
)

/** A fault code this car has already been seen with, so only new ones raise an alert. */
@Entity(tableName = "known_codes", primaryKeys = ["vehicleId", "code", "kind"])
data class KnownCodeEntity(
    val vehicleId: Long,
    val code: String,
    /** STORED, PENDING or PERMANENT. */
    val kind: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
)
