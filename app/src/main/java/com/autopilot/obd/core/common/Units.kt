package com.autopilot.obd.core.common

/** Value + unit held together so screens never have to guess whether "12.4" is volts or litres. */
data class Measurement(val value: Double, val unit: String) {
    fun display(decimals: Int = 1): String = "%.${decimals}f %s".format(value, unit)
}

object Units {
    const val RPM = "rpm"
    const val KPH = "km/h"
    const val MPH = "mph"
    const val CELSIUS = "°C"
    const val FAHRENHEIT = "°F"
    const val PERCENT = "%"
    const val VOLT = "V"
    const val KPA = "kPa"
    const val PSI = "psi"
    const val GPS = "g/s"
    const val LPH = "L/h"
    const val KILOMETER = "km"
    const val MILE = "mi"
    const val SECOND = "s"
    const val MINUTE = "min"
    const val DEGREE = "°"
    const val RATIO = "λ"
    const val NEWTON_METER = "Nm"
    const val LITER = "L"

    fun celsiusToFahrenheit(c: Double): Double = c * 9.0 / 5.0 + 32.0
    fun kpaToPsi(kpa: Double): Double = kpa * 0.1450377377
    fun kmToMiles(km: Double): Double = km * 0.621371
    fun lphToMpgUS(lph: Double, kph: Double): Double? {
        if (lph <= 0.0 || kph <= 0.0) return null
        return 235.214583 / (lph / kph * 100.0)
    }
}

/** Convertible sensor unit families used by the unit selector in dashboards. */
enum class UnitSystem { METRIC, IMPERIAL }

fun formatFixed(value: Double?, decimals: Int, fallback: String = "–"): String =
    if (value == null || value.isNaN() || value.isInfinite()) fallback else "%.${decimals}f".format(value)
