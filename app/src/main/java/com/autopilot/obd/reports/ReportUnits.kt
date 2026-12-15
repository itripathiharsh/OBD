package com.autopilot.obd.reports

import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.format.UnitDisplay
import java.util.Locale

/**
 * Units in exported files. Reports and CSV files follow the unit choice in Settings, like the screens do.
 * What is stored never changes: the database keeps metric values, so switching units changes only the files
 * made afterwards, and every file says which units it uses.
 */
object ReportUnits {
    private const val KM_TO_MI = 0.621371
    /** km per litre to US miles per gallon. */
    private const val KMPL_TO_MPG = 2.35215

    fun number(v: Double, decimals: Int): String = String.format(Locale.US, "%.${decimals}f", v)

    /** A sensor value in the chosen system, with its unit. Values without an imperial unit stay as they are. */
    fun pid(pid: Int, value: Double, imperial: Boolean, decimals: Int? = null): String {
        val d = PidRegistry.find(pid) ?: return number(value, decimals ?: 1)
        val m = UnitDisplay.convert(d, value, imperial)
        return "${number(m.value, decimals ?: d.decimals)} ${m.unit}".trim()
    }

    /** Value only (for CSV cells), converted like [pid]. */
    fun pidValue(pid: Int, value: Double, imperial: Boolean): Double {
        val d = PidRegistry.find(pid) ?: return value
        return UnitDisplay.convert(d, value, imperial).value
    }

    fun pidUnit(pid: Int, imperial: Boolean): String = PidRegistry.find(pid)?.let { UnitDisplay.unitLabel(it, imperial) } ?: ""

    fun distance(km: Double, imperial: Boolean, decimals: Int = 1): String =
        if (imperial) "${number(km * KM_TO_MI, decimals)} mi" else "${number(km, decimals)} km"

    fun distanceValue(km: Double, imperial: Boolean): Double = if (imperial) km * KM_TO_MI else km
    fun distanceUnit(imperial: Boolean): String = if (imperial) "mi" else "km"

    fun speed(kph: Double, imperial: Boolean): String =
        if (imperial) "${number(kph * KM_TO_MI, 0)} mph" else "${number(kph, 0)} km/h"

    fun speedValue(kph: Double, imperial: Boolean): Double = if (imperial) kph * KM_TO_MI else kph
    fun speedUnit(imperial: Boolean): String = if (imperial) "mph" else "km/h"

    /** Economy in km per unit of fuel; CNG (kg) has no imperial form, so it stays km/kg. */
    fun economy(kmPerUnit: Double, fuelUnit: String, imperial: Boolean): String = when {
        fuelUnit.equals("kg", true) -> "${number(kmPerUnit, 1)} km/kg"
        imperial -> "${number(kmPerUnit * KMPL_TO_MPG, 1)} mpg (US)"
        else -> "${number(kmPerUnit, 1)} km/L"
    }

    /** Fuel quantity; litres become US gallons in imperial. */
    fun fuel(quantity: Double, fuelUnit: String, imperial: Boolean): String = when {
        fuelUnit.equals("kg", true) -> "${number(quantity, 2)} kg"
        imperial -> "${number(quantity / 3.78541, 2)} gal"
        else -> "${number(quantity, 2)} L"
    }

    fun label(imperial: Boolean): String = if (imperial) "Units: imperial (mi, mph, °F, psi, US gallons)" else "Units: metric (km, km/h, °C, kPa, litres)"
}
