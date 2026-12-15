package com.autopilot.obd.vehicle.specs

import com.autopilot.obd.analysis.FuelKind

enum class Aspiration(val label: String) {
    NATURAL("Naturally aspirated"), TURBO("Turbocharged"), SUPERCHARGED("Supercharged"), UNKNOWN("Not set");

    val forced: Boolean get() = this == TURBO || this == SUPERCHARGED
}

enum class Transmission(val label: String) {
    MANUAL("Manual"), AMT("AMT"), TORQUE_CONVERTER("Automatic (torque converter)"), CVT("CVT"), DCT("Dual-clutch (DCT)"),
    UNKNOWN("Not set");

    companion object {
        fun parse(text: String?): Transmission {
            val t = text?.lowercase()?.trim().orEmpty()
            return when {
                t.isEmpty() -> UNKNOWN
                "dual" in t || "dct" in t || "dsg" in t -> DCT
                "cvt" in t || "continuously" in t || "ivt" in t -> CVT
                "amt" in t || "automated manual" in t || "ags" in t -> AMT
                "manual" in t || t == "mt" -> MANUAL
                "auto" in t || t == "at" || "torque" in t -> TORQUE_CONVERTER
                else -> UNKNOWN
            }
        }
    }
}

/** Where a spec value came from. Shown next to every field so estimates are never mistaken for facts. */
enum class SpecSource(val label: String) {
    ECU("From the car's ECU"),
    NHTSA("NHTSA vPIC (online)"),
    CATALOG("CarReadout catalog"),
    ESTIMATED("Estimated"),
    USER("Set by you"),
}

/**
 * Normalised factory specification of one vehicle. Nullable fields are unknown; the `effective*`
 * accessors substitute documented estimates so calculations always have a value, and [sourceOf]
 * reports which it was.
 */
data class VehicleSpecs(
    val vin: String? = null,
    val make: String? = null,
    val model: String? = null,
    val year: Int? = null,
    val variant: String? = null,
    val fuel: FuelKind = FuelKind.UNKNOWN,
    val displacementCc: Int? = null,
    val cylinders: Int? = null,
    val aspiration: Aspiration = Aspiration.UNKNOWN,
    val transmission: Transmission = Transmission.UNKNOWN,
    val maxPowerHp: Double? = null,
    val maxPowerRpm: Int? = null,
    val maxTorqueNm: Double? = null,
    val torqueRpmLow: Int? = null,
    val torqueRpmHigh: Int? = null,
    val redlineRpm: Int? = null,
    val curbWeightKg: Int? = null,
    val tankLitres: Double? = null,
    val ratedCityKmpl: Double? = null,
    val ratedHighwayKmpl: Double? = null,
    val ratedCombinedKmpl: Double? = null,
    val fuelPricePerUnit: Double? = null,
    val tyreSize: String? = null,
    /** Ethanol in the petrol this car is filled with, percent by volume. Null = [ASSUMED_ETHANOL_PCT]. */
    val ethanolPct: Double? = null,
    val sources: Map<String, SpecSource> = emptyMap(),
) {
    val title: String
        get() = listOfNotNull(year?.toString(), make, model).joinToString(" ").ifBlank { "Unidentified vehicle" }

    val displacementL: Double? get() = displacementCc?.let { it / 1000.0 }

    val isComplete: Boolean get() = make != null && model != null && fuel != FuelKind.UNKNOWN && displacementCc != null

    /** Redline: spec, else typical for the fuel and induction. */
    val effectiveRedline: Int
        get() = redlineRpm ?: when (fuel) {
            FuelKind.DIESEL -> 4_500
            FuelKind.CNG -> 6_000
            FuelKind.ELECTRIC -> 12_000
            else -> if (aspiration.forced) 6_200 else 6_500
        }

    /** Lower end of the peak-torque band. */
    val effectiveTorqueLow: Int
        get() = torqueRpmLow ?: when {
            fuel == FuelKind.DIESEL -> 1_750
            aspiration.forced -> 1_500
            else -> 3_500
        }

    val effectiveTorqueHigh: Int
        get() = torqueRpmHigh ?: when {
            fuel == FuelKind.DIESEL -> 2_750
            aspiration.forced -> 4_000
            else -> 4_500
        }

    /**
     * RPM under which heavy load counts as lugging. Turbo and diesel engines make peak torque from
     * low RPM, so below that band the engine is labouring. A naturally aspirated petrol's *peak*
     * torque sits near 4,000 RPM but it pulls cleanly from ~1,500, so using the peak band there
     * would flag normal driving; we use half the peak-torque RPM, clamped to 1,100–1,800.
     */
    val luggingRpm: Int
        get() = if (fuel == FuelKind.DIESEL || aspiration.forced) effectiveTorqueLow
        else (effectiveTorqueLow * 0.5).toInt().coerceIn(1_100, 1_800)

    /** Kerb weight plus a 75 kg driver; used for acceleration-power estimates. */
    val effectiveMassKg: Double
        get() = (curbWeightKg ?: estimateMass()).toDouble() + 75.0

    private fun estimateMass(): Int {
        val cc = displacementCc ?: 1_200
        return when {
            cc < 1_100 -> 820
            cc < 1_300 -> 920
            cc < 1_600 -> 1_180
            cc < 2_100 -> 1_550
            else -> 1_850
        }
    }

    /** Factory economy to compare against: combined, else the mean of city and highway. */
    val ratedKmpl: Double?
        get() = ratedCombinedKmpl ?: if (ratedCityKmpl != null && ratedHighwayKmpl != null) (ratedCityKmpl + ratedHighwayKmpl) / 2 else ratedCityKmpl ?: ratedHighwayKmpl

    /** CNG is sold and rated per kilogram. */
    val economyUnit: String get() = if (fuel == FuelKind.CNG) "km/kg" else "km/L"
    val fuelUnit: String get() = if (fuel == FuelKind.CNG) "kg" else "L"

    fun sourceOf(field: String): SpecSource? = sources[field]

    /** Overlays non-null fields of [other] and records [source] for each field it filled. */
    fun mergedWith(other: VehicleSpecs, source: SpecSource, overwrite: Boolean = false): VehicleSpecs {
        val s = sources.toMutableMap()
        fun <T> pick(name: String, mine: T?, theirs: T?, unset: T? = null): T? {
            val mineSet = mine != null && mine != unset
            val theirsSet = theirs != null && theirs != unset
            return if (theirsSet && (overwrite || !mineSet)) { s[name] = source; theirs } else mine
        }
        val merged = copy(
            vin = pick("vin", vin, other.vin),
            make = pick("make", make, other.make),
            model = pick("model", model, other.model),
            year = pick("year", year, other.year),
            variant = pick("variant", variant, other.variant),
            fuel = pick("fuel", fuel, other.fuel, FuelKind.UNKNOWN) ?: FuelKind.UNKNOWN,
            displacementCc = pick("displacementCc", displacementCc, other.displacementCc),
            cylinders = pick("cylinders", cylinders, other.cylinders),
            aspiration = pick("aspiration", aspiration, other.aspiration, Aspiration.UNKNOWN) ?: Aspiration.UNKNOWN,
            transmission = pick("transmission", transmission, other.transmission, Transmission.UNKNOWN) ?: Transmission.UNKNOWN,
            maxPowerHp = pick("maxPowerHp", maxPowerHp, other.maxPowerHp),
            maxPowerRpm = pick("maxPowerRpm", maxPowerRpm, other.maxPowerRpm),
            maxTorqueNm = pick("maxTorqueNm", maxTorqueNm, other.maxTorqueNm),
            torqueRpmLow = pick("torqueRpmLow", torqueRpmLow, other.torqueRpmLow),
            torqueRpmHigh = pick("torqueRpmHigh", torqueRpmHigh, other.torqueRpmHigh),
            redlineRpm = pick("redlineRpm", redlineRpm, other.redlineRpm),
            curbWeightKg = pick("curbWeightKg", curbWeightKg, other.curbWeightKg),
            tankLitres = pick("tankLitres", tankLitres, other.tankLitres),
            ratedCityKmpl = pick("ratedCityKmpl", ratedCityKmpl, other.ratedCityKmpl),
            ratedHighwayKmpl = pick("ratedHighwayKmpl", ratedHighwayKmpl, other.ratedHighwayKmpl),
            ratedCombinedKmpl = pick("ratedCombinedKmpl", ratedCombinedKmpl, other.ratedCombinedKmpl),
            fuelPricePerUnit = pick("fuelPricePerUnit", fuelPricePerUnit, other.fuelPricePerUnit),
            tyreSize = pick("tyreSize", tyreSize, other.tyreSize),
            ethanolPct = pick("ethanolPct", ethanolPct, other.ethanolPct),
        )
        return merged.copy(sources = s)
    }

    companion object {
        /** Petrol sold in India is E20 since 2025. Shown as an assumption until you set your own value. */
        const val ASSUMED_ETHANOL_PCT = 20.0

        /** Field keys in display order, used by the editor and for provenance. */
        val FIELDS = listOf(
            "make", "model", "year", "variant", "fuel", "displacementCc", "cylinders", "aspiration", "transmission",
            "maxPowerHp", "maxPowerRpm", "maxTorqueNm", "torqueRpmLow", "torqueRpmHigh", "redlineRpm", "curbWeightKg",
            "tankLitres", "ratedCityKmpl", "ratedHighwayKmpl", "ratedCombinedKmpl", "fuelPricePerUnit", "tyreSize", "ethanolPct",
        )

        fun encodeSources(map: Map<String, SpecSource>): String = map.entries.joinToString(";") { "${it.key}=${it.value.name}" }

        fun decodeSources(text: String?): Map<String, SpecSource> = text.orEmpty().split(';').mapNotNull { part ->
            val (k, v) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            SpecSource.entries.firstOrNull { it.name == v }?.let { k to it }
        }.toMap()
    }
}
