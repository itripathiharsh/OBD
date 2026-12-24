package com.autopilot.obd.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** One check of a new vehicle before and at delivery. [answers], [rechecks], [scan] and [tests] are JSON; photos are files named in [answers]. */
@Entity(tableName = "new_vehicle_checks")
data class NewVehicleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    /** What the buyer calls it, such as "Red Nexon". */
    val title: String,
    /** CAR or BIKE. */
    val kind: String = "CAR",
    val fuel: String = "PETROL",
    /** Equipment names, separated by commas. */
    val features: String = "",
    /** The 10-minute version. */
    val quick: Boolean = false,
    val vin: String? = null,
    /** Dashboard reading typed by the buyer, km. */
    val dashKm: Double? = null,
    val dealer: String? = null,
    /** FIRST (before registration) or DELIVERY. */
    val visit: String = "FIRST",
    val answers: String = "{}",
    /** Which problems of the first visit were seen to be repaired. */
    val rechecks: String = "{}",
    /** Raw values read from the car, or "{}". */
    val scan: String = "{}",
    /** The dealer did not allow the adapter. Never counted as a fault. */
    val scanRefused: Boolean = false,
    /** Set by the car that was scanned, so another car's data can never be mixed in. */
    val vehicleId: Long? = null,
    val isDemo: Boolean = false,
    /** What the engine tests and the measured drive recorded, as JSON. Empty before 1.9.1. */
    @ColumnInfo(defaultValue = "{}") val tests: String = "{}",
)
