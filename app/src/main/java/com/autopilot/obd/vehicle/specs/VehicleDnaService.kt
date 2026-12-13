package com.autopilot.obd.vehicle.specs

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.database.dao.SpecDao
import com.autopilot.obd.database.entities.VehicleSpecsEntity
import com.autopilot.obd.vehicle.vin.Vin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * "Vehicle DNA": turns what the car tells us (VIN, PID 51 fuel type) plus online and catalog data
 * into one cached [VehicleSpecs] per vehicle profile.
 *
 * Order of trust, highest first: values you set, then ECU/VIN, NHTSA, the bundled catalog, and
 * finally estimates (not stored; computed by [VehicleSpecs]' effective accessors).
 */
class VehicleDnaService(
    private val dao: SpecDao,
    private val nhtsa: NhtsaClient = NhtsaClient(),
) {
    data class Identification(
        val specs: VehicleSpecs,
        /** True when make, model, fuel and engine size are known; otherwise the app asks the user. */
        val complete: Boolean,
        val onlineNote: String?,
    )

    suspend fun specs(vehicleId: Long): VehicleSpecs? = dao.specs(vehicleId)?.toDomain()
    fun observe(vehicleId: Long): Flow<VehicleSpecs?> = dao.observeSpecs(vehicleId).map { it?.toDomain() }
    suspend fun vinSource(vehicleId: Long): String? = dao.specs(vehicleId)?.vinSource
    suspend fun vehicleIdForVin(vin: String): Long? = dao.vehicleByVin(vin)?.id

    suspend fun save(vehicleId: Long, specs: VehicleSpecs, vinSource: String? = null) {
        val previousVinSource = dao.specs(vehicleId)?.vinSource
        dao.upsert(specs.toEntity(vehicleId, vinSource ?: previousVinSource))
    }

    /**
     * Builds specs for a vehicle after connecting. Uses the cache when it is already complete, so
     * NHTSA is called at most once per car (and never when [allowOnline] is false).
     */
    suspend fun identify(
        vehicleId: Long,
        vin: String?,
        vinSource: String?,
        ecuFuel: FuelKind?,
        allowOnline: Boolean,
    ): Identification {
        var specs = specs(vehicleId) ?: VehicleSpecs()
        var note: String? = null
        if (vin != null && specs.vin != vin) specs = specs.copy(vin = vin, sources = specs.sources + ("vin" to SpecSource.ECU))

        if (vin != null) {
            val check = Vin.check(vin)
            // [Vin.check] gives a year only for North American VINs, where position 10 is defined by law.
            val fromVin = VehicleSpecs(make = check.maker, year = check.modelYear)
            specs = specs.mergedWith(fromVin, SpecSource.ECU)
        }
        if (ecuFuel != null && ecuFuel != FuelKind.UNKNOWN) {
            specs = specs.mergedWith(VehicleSpecs(fuel = ecuFuel), SpecSource.ECU)
        }
        if (vin != null && allowOnline && !specs.isComplete && specs.sourceOf("model") == null && specs.sources["nhtsaChecked:$vin"] == null) {
            when (val outcome = nhtsa.decode(vin)) {
                is NhtsaClient.Outcome.Decoded -> {
                    specs = specs.mergedWith(outcome.specs.copy(vin = null), SpecSource.NHTSA)
                    note = outcome.note
                    specs = specs.copy(sources = specs.sources + ("nhtsaChecked:$vin" to SpecSource.NHTSA))
                }
                is NhtsaClient.Outcome.NotCovered -> {
                    note = outcome.reason
                    specs = specs.copy(sources = specs.sources + ("nhtsaChecked:$vin" to SpecSource.NHTSA))
                }
                is NhtsaClient.Outcome.Failed -> note = "Online lookup failed: ${outcome.reason}"
            }
        }
        save(vehicleId, specs, vinSource)
        return Identification(specs, specs.isComplete, note)
    }

    /** Applies a catalog choice. Fields you edited by hand are kept. */
    suspend fun applyCatalog(vehicleId: Long, entry: CatalogEntry, year: Int?): VehicleSpecs {
        val current = specs(vehicleId) ?: VehicleSpecs()
        val userFields = current.sources.filterValues { it == SpecSource.USER }.keys
        // Start clean: a value only the previous model had (a redline, say) must not stay on the new one.
        val ecuFields = current.sources.filterValues { it == SpecSource.ECU }.keys
        val base = VehicleSpecs(vin = current.vin, sources = current.sources.filterKeys { it == "vin" || it.startsWith("nhtsaChecked") })
            .mergedWith(current.onlyFields(ecuFields), SpecSource.ECU)
        var merged = base.mergedWith(entry.specs.copy(year = year), SpecSource.CATALOG, overwrite = true)
        // Restore anything the user typed.
        if (userFields.isNotEmpty()) merged = merged.mergedWith(current.onlyFields(userFields), SpecSource.USER, overwrite = true)
        save(vehicleId, merged)
        return merged
    }

    /** Decodes a typed VIN (manual fallback) and stores it with source MANUAL. */
    suspend fun applyManualVin(vehicleId: Long, vin: String, allowOnline: Boolean): Identification =
        identify(vehicleId, vin, "MANUAL", null, allowOnline)

    /** Copies hand-edited profile fields into the specs; a different model drops the old model's catalogue figures. */
    suspend fun applyProfile(vehicleId: Long, make: String?, model: String?, year: Int?, fuel: FuelKind) {
        val current = specs(vehicleId) ?: VehicleSpecs()
        val newModel = model?.trim()?.takeIf { it.isNotEmpty() }
        val old = current.model
        val otherCar = newModel != null && old != null && !newModel.contains(old, ignoreCase = true) && !old.contains(newModel, ignoreCase = true)
        val keep = current.sources.filterValues { it == SpecSource.USER || it == SpecSource.ECU }
        var next = if (otherCar) current.onlyFields(keep.keys).copy(vin = current.vin, sources = keep) else current
        fun <T> set(field: String, value: T?, now: T?, put: VehicleSpecs.(T) -> VehicleSpecs) {
            if (value == null || value == now) return
            next = next.put(value).let { it.copy(sources = it.sources + (field to SpecSource.USER)) }
        }
        set("make", make?.trim()?.takeIf { it.isNotEmpty() }, next.make) { copy(make = it) }
        set("model", newModel, next.model) { copy(model = it) }
        set("year", year, next.year) { copy(year = it) }
        set("fuel", fuel.takeIf { it != FuelKind.UNKNOWN }, next.fuel) { copy(fuel = it) }
        if (next != current) save(vehicleId, next)
    }

    suspend fun setField(vehicleId: Long, update: VehicleSpecs.() -> VehicleSpecs, field: String) {
        val current = specs(vehicleId) ?: VehicleSpecs()
        val updated = current.update()
        save(vehicleId, updated.copy(sources = updated.sources + (field to SpecSource.USER)))
    }
}

private fun VehicleSpecs.onlyFields(fields: Set<String>): VehicleSpecs = VehicleSpecs(
    make = make.takeIf { "make" in fields }, model = model.takeIf { "model" in fields }, year = year.takeIf { "year" in fields },
    variant = variant.takeIf { "variant" in fields }, fuel = if ("fuel" in fields) fuel else FuelKind.UNKNOWN,
    displacementCc = displacementCc.takeIf { "displacementCc" in fields }, cylinders = cylinders.takeIf { "cylinders" in fields },
    aspiration = if ("aspiration" in fields) aspiration else Aspiration.UNKNOWN,
    transmission = if ("transmission" in fields) transmission else Transmission.UNKNOWN,
    maxPowerHp = maxPowerHp.takeIf { "maxPowerHp" in fields }, maxPowerRpm = maxPowerRpm.takeIf { "maxPowerRpm" in fields },
    maxTorqueNm = maxTorqueNm.takeIf { "maxTorqueNm" in fields }, torqueRpmLow = torqueRpmLow.takeIf { "torqueRpmLow" in fields },
    torqueRpmHigh = torqueRpmHigh.takeIf { "torqueRpmHigh" in fields }, redlineRpm = redlineRpm.takeIf { "redlineRpm" in fields },
    curbWeightKg = curbWeightKg.takeIf { "curbWeightKg" in fields }, tankLitres = tankLitres.takeIf { "tankLitres" in fields },
    ratedCityKmpl = ratedCityKmpl.takeIf { "ratedCityKmpl" in fields }, ratedHighwayKmpl = ratedHighwayKmpl.takeIf { "ratedHighwayKmpl" in fields },
    ratedCombinedKmpl = ratedCombinedKmpl.takeIf { "ratedCombinedKmpl" in fields },
    fuelPricePerUnit = fuelPricePerUnit.takeIf { "fuelPricePerUnit" in fields }, tyreSize = tyreSize.takeIf { "tyreSize" in fields },
    ethanolPct = ethanolPct.takeIf { "ethanolPct" in fields },
)

fun VehicleSpecsEntity.toDomain() = VehicleSpecs(
    vin = vin, make = make, model = model, year = year, variant = variant,
    fuel = FuelKind.entries.firstOrNull { it.name == fuel } ?: FuelKind.UNKNOWN,
    displacementCc = displacementCc, cylinders = cylinders,
    aspiration = Aspiration.entries.firstOrNull { it.name == aspiration } ?: Aspiration.UNKNOWN,
    transmission = Transmission.entries.firstOrNull { it.name == transmission } ?: Transmission.UNKNOWN,
    maxPowerHp = maxPowerHp, maxPowerRpm = maxPowerRpm, maxTorqueNm = maxTorqueNm, torqueRpmLow = torqueRpmLow,
    torqueRpmHigh = torqueRpmHigh, redlineRpm = redlineRpm, curbWeightKg = curbWeightKg, tankLitres = tankLitres,
    ratedCityKmpl = ratedCityKmpl, ratedHighwayKmpl = ratedHighwayKmpl, ratedCombinedKmpl = ratedCombinedKmpl,
    fuelPricePerUnit = fuelPricePerUnit, tyreSize = tyreSize, ethanolPct = ethanolPct, sources = VehicleSpecs.decodeSources(sources),
)

fun VehicleSpecs.toEntity(vehicleId: Long, vinSource: String?) = VehicleSpecsEntity(
    vehicleId = vehicleId, vin = vin, make = make, model = model, year = year, variant = variant, fuel = fuel.name,
    displacementCc = displacementCc, cylinders = cylinders, aspiration = aspiration.name, transmission = transmission.name,
    maxPowerHp = maxPowerHp, maxPowerRpm = maxPowerRpm, maxTorqueNm = maxTorqueNm, torqueRpmLow = torqueRpmLow,
    torqueRpmHigh = torqueRpmHigh, redlineRpm = redlineRpm, curbWeightKg = curbWeightKg, tankLitres = tankLitres,
    ratedCityKmpl = ratedCityKmpl, ratedHighwayKmpl = ratedHighwayKmpl, ratedCombinedKmpl = ratedCombinedKmpl,
    fuelPricePerUnit = fuelPricePerUnit, tyreSize = tyreSize, ethanolPct = ethanolPct, sources = VehicleSpecs.encodeSources(sources),
    vinSource = vinSource, updatedAtMs = System.currentTimeMillis(),
)
