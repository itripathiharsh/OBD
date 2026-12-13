package com.autopilot.obd.analysis

import kotlin.math.PI

/**
 * Fuel-flow and power estimates calibrated with the vehicle's specs. Pure functions.
 *
 * Fuel-flow sources, best first:
 *  1. PID 5E: the ECU's own fuel rate (L/h). Exact, but few cars report it.
 *  2. PID 9D: fuel mass flow from the ECU (g/s), divided by the fuel's density.
 *  3. MAF ÷ air-fuel ratio of the fuel in the tank (ethanol blend included), corrected by the
 *     commanded mixture (PID 44) and fuel trims. Zero while the ECU cuts fuel on overrun.
 *  4. Speed-density: air mass from MAP, IAT, RPM and displacement (VE 0.85), then as in 3.
 *
 * Diesel is lean-burn (AFR 18–70:1 depending on load), so 3 and 4 would overstate consumption by
 * up to 4×; diesel uses only PID 5E or 9D and otherwise reports "not available". The same applies
 * while the fuel type is unknown, because the car may be a diesel.
 */
object FuelMath {
    enum class Method(val label: String) {
        ECU_RATE("ECU fuel rate (PID 5E)"),
        ECU_MASS("ECU fuel mass flow (PID 9D)"),
        MAF("MAF airflow ÷ air-fuel ratio"),
        SPEED_DENSITY("Estimated from MAP, IAT and engine size"),
    }

    data class Flow(val perHour: Double, val unit: String, val method: Method)

    private const val PETROL_DENSITY = 745.0
    private const val ETHANOL_DENSITY = 789.0

    /** Ethanol is sold by volume; air demand goes by mass. */
    private fun ethanolMassShare(ethanolPct: Double): Double {
        val v = ethanolPct.coerceIn(0.0, 100.0) / 100.0
        return v * ETHANOL_DENSITY / (v * ETHANOL_DENSITY + (1 - v) * PETROL_DENSITY)
    }

    /** Air-fuel ratio for complete combustion. [ethanolPct] is the share of ethanol by volume (E20 = 20). */
    fun stoichAfr(fuel: FuelKind, ethanolPct: Double = 0.0): Double = when (fuel) {
        FuelKind.DIESEL -> 14.5
        FuelKind.CNG -> 17.2
        FuelKind.LPG -> 15.6
        else -> ethanolMassShare(ethanolPct).let { 14.7 * (1 - it) + 9.0 * it }
    }

    /** Grams per sold unit: per litre for liquids, per kilogram for CNG. */
    fun gramsPerUnit(fuel: FuelKind, ethanolPct: Double = 0.0): Double = when (fuel) {
        FuelKind.DIESEL -> 832.0
        FuelKind.CNG -> 1000.0
        FuelKind.LPG -> 540.0
        else -> (ethanolPct.coerceIn(0.0, 100.0) / 100.0).let { PETROL_DENSITY * (1 - it) + ETHANOL_DENSITY * it }
    }

    fun unit(fuel: FuelKind): String = if (fuel == FuelKind.CNG) "kg/h" else "L/h"

    /** Kg CO2 per sold unit (L or kg). */
    fun co2PerUnit(fuel: FuelKind, ethanolPct: Double = 0.0): Double = when (fuel) {
        FuelKind.LPG -> 1.61
        FuelKind.DIESEL -> 2.68
        FuelKind.CNG -> 2.75
        else -> (ethanolPct.coerceIn(0.0, 100.0) / 100.0).let { 2.31 * (1 - it) + 1.51 * it }
    }

    const val VOLUMETRIC_EFFICIENCY = 0.85
    private const val R_AIR = 287.05

    /** Which method applies with the PIDs available, or null when none does. */
    fun method(fuel: FuelKind, has5E: Boolean, hasMaf: Boolean, hasMap: Boolean, displacementCc: Int?, has9D: Boolean = false): Method? = when {
        fuel == FuelKind.ELECTRIC -> null
        has5E && fuel != FuelKind.CNG -> Method.ECU_RATE
        // Mass flow needs the fuel's density, so it also waits for a known fuel type.
        has9D && fuel != FuelKind.UNKNOWN -> Method.ECU_MASS
        fuel == FuelKind.DIESEL || fuel == FuelKind.UNKNOWN -> null
        hasMaf -> Method.MAF
        hasMap && displacementCc != null -> Method.SPEED_DENSITY
        else -> null
    }

    /** Air mass flow in g/s from the speed-density equation. */
    fun speedDensityAirGs(mapKpa: Double, iatC: Double, rpm: Double, displacementCc: Int): Double {
        val vdM3 = displacementCc / 1_000_000.0
        val tempK = iatC + 273.15
        // Four-stroke: each cylinder fills once every two revolutions.
        val kgPerS = (mapKpa * 1000.0) * vdM3 * VOLUMETRIC_EFFICIENCY * (rpm / 120.0) / (R_AIR * tempK)
        return kgPerS * 1000.0
    }

    /**
     * Fuel per hour (L/h, or kg/h for CNG) from an air mass flow.
     *
     * An engine calibrated for pure petrol answers an ethanol blend with a positive trim, so that part
     * of the trim is the same effect as the blend and is not counted twice. [lambda] is the mixture the
     * ECU commands: below 1 at full throttle means extra fuel.
     */
    fun fromAir(airGs: Double, fuel: FuelKind, trimPct: Double = 0.0, ethanolPct: Double = 0.0, lambda: Double? = null): Double {
        val blend = stoichAfr(fuel) / stoichAfr(fuel, ethanolPct)
        val trim = 1.0 + trimPct.coerceIn(-25.0, 25.0) / 100.0
        val factor = if (trim > 1.0) maxOf(blend, trim) else blend * trim
        val fuelGs = airGs / stoichAfr(fuel) * factor / (lambda ?: 1.0).coerceIn(0.65, 1.5)
        return fuelGs * 3600.0 / gramsPerUnit(fuel, ethanolPct)
    }

    fun flow(
        fuel: FuelKind,
        rate5E: Double?,
        mafGs: Double?,
        mapKpa: Double?,
        iatC: Double?,
        rpm: Double?,
        displacementCc: Int?,
        trimPct: Double,
        mass9D: Double? = null,
        ethanolPct: Double = 0.0,
        lambda: Double? = null,
        fuelCut: Boolean = false,
    ): Flow? {
        val m = method(fuel, rate5E != null, mafGs != null, mapKpa != null && iatC != null && rpm != null, displacementCc, mass9D != null) ?: return null
        val perHour = when (m) {
            Method.ECU_RATE -> rate5E!!
            Method.ECU_MASS -> mass9D!! * 3600.0 / gramsPerUnit(fuel, ethanolPct)
            Method.MAF -> if (fuelCut) 0.0 else fromAir(mafGs!!, fuel, trimPct, ethanolPct, lambda)
            Method.SPEED_DENSITY -> if (fuelCut || (rpm ?: 0.0) < 300) 0.0
                else fromAir(speedDensityAirGs(mapKpa!!, iatC!!, rpm!!, displacementCc!!), fuel, trimPct, ethanolPct, lambda)
        }
        return Flow(perHour.coerceAtLeast(0.0), unit(fuel), m)
    }

    /** Instant economy in km per unit; null when stationary or flow is negligible. */
    fun economy(speedKph: Double?, perHour: Double?): Double? {
        if (speedKph == null || perHour == null || speedKph < 3 || perHour < 0.05) return null
        return (speedKph / perHour).coerceAtMost(99.9)
    }

    fun percentOfRated(actual: Double?, rated: Double?): Double? =
        if (actual == null || rated == null || rated <= 0) null else actual / rated * 100.0

    // ------------------------------------------------------------- power

    private const val G = 9.81
    private const val RHO_AIR = 1.2
    private const val CRR = 0.015
    private const val CDA_M2 = 0.75
    const val DRIVETRAIN_EFFICIENCY = 0.85

    /**
     * Road-load power at the wheels in kW: acceleration + rolling + aerodynamic drag. A physics
     * estimate with typical rolling resistance (0.015) and drag area (0.75 m²); only meaningful
     * while accelerating on a flat road.
     */
    fun wheelPowerKw(massKg: Double, speedMs: Double, accelMs2: Double): Double {
        val force = massKg * accelMs2 + CRR * massKg * G + 0.5 * RHO_AIR * CDA_M2 * speedMs * speedMs
        return (force * speedMs / 1000.0).coerceAtLeast(0.0)
    }

    /** Engine torque implied by a wheel power at an RPM, allowing for drivetrain loss. */
    fun engineTorqueNm(wheelKw: Double, rpm: Double): Double? {
        if (rpm < 800) return null
        val engineW = wheelKw * 1000.0 / DRIVETRAIN_EFFICIENCY
        return engineW / (2 * PI * rpm / 60.0)
    }

    fun kwToHp(kw: Double) = kw * 1.341
}
