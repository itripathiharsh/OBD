package com.autopilot.obd.ui.format

import androidx.compose.runtime.staticCompositionLocalOf
import com.autopilot.obd.core.common.Measurement
import com.autopilot.obd.core.common.UnitSystem
import com.autopilot.obd.telemetry.pid.PidDefinition

/** True when the user picked imperial units. Provided once around the whole app. */
val LocalImperial = staticCompositionLocalOf { false }

/**
 * Presentation-only unit handling.
 *
 * Decoded PID values are always metric SI (the formulas in [PidDefinition] are SAE J1979). The unit
 * selector changes only what the UI prints; stored telemetry, CSV exports and reports keep metric
 * values so history stays comparable after the user flips the switch.
 */
object UnitDisplay {

    fun isImperial(system: String?): Boolean = system == UnitSystem.IMPERIAL.name

    /**
     * Converts a decoded metric value for display.
     *
     * Returns the metric value unchanged when the PID has no imperial equivalent (RPM, percentages,
     * volts, ratios) so we never invent a unit that does not exist.
     */
    fun convert(definition: PidDefinition, value: Double, imperial: Boolean): Measurement {
        val converter = definition.toImperial
        val imperialUnit = definition.imperialUnit
        return if (imperial && converter != null && imperialUnit != null) {
            Measurement(converter(value), imperialUnit)
        } else {
            Measurement(value, definition.unit)
        }
    }

    /** The unit label for the current system, or the metric one when no conversion exists. */
    fun unitLabel(definition: PidDefinition, imperial: Boolean): String =
        if (imperial && definition.toImperial != null && definition.imperialUnit != null) {
            definition.imperialUnit
        } else {
            definition.unit
        }
}
