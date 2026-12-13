package com.autopilot.obd.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/** One used-car inspection. [answers] and [carChecks] are JSON; photos are files named in [answers]. */
@Entity(tableName = "inspections")
data class InspectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    /** What the buyer calls this car, such as "White Swift, Andheri". */
    val title: String,
    val registration: String? = null,
    val year: Int? = null,
    /** Dashboard reading typed by the buyer, km. */
    val dashKm: Double? = null,
    val paperVin: String? = null,
    val askingPrice: Double? = null,
    /** MANUAL, AUTOMATIC or null. Decides whether clutch slip can be judged. */
    val gearbox: String? = null,
    /** Set by the first car that is read, so another car's data can never be mixed in. */
    val vehicleId: Long? = null,
    val carVin: String? = null,
    val isDemo: Boolean = false,
    val answers: String = "{}",
    val carChecks: String = "{}",
)
