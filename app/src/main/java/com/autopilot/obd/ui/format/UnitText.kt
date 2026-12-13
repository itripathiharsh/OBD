package com.autopilot.obd.ui.format

import java.util.Locale

/**
 * Converts the numbers inside explanation sentences when the user picked imperial units.
 * Explanations are written once, in metric; only figures directly followed by a unit change.
 */
object UnitText {
    private val pattern = Regex("""(\d[\d,]*(?:\.\d+)?)(?:([-–])(\d[\d,]*(?:\.\d+)?))?(\s?)(km/h|km/L|km per litre|km|°C|L/h|g/km|kPa)(?![\w/])""")

    fun localize(text: String, imperial: Boolean): String {
        if (!imperial) return text
        return pattern.replace(text) { m ->
            val (a, dash, b, gap, unit) = m.destructured
            val (label, f) = when (unit) {
                "km/h" -> "mph" to { v: Double -> v * 0.621371 }
                "km" -> "mi" to { v: Double -> v * 0.621371 }
                "km/L", "km per litre" -> "mpg" to { v: Double -> v * 2.35215 }
                "g/km" -> "g/mi" to { v: Double -> v / 0.621371 }
                "kPa" -> "psi" to { v: Double -> v * 0.145038 }
                "L/h" -> "gal/h" to { v: Double -> v * 0.264172 }
                else -> "°F" to { v: Double -> v * 9 / 5 + 32 }
            }
            fun n(s: String): String {
                var decimals = s.substringAfter('.', "").length
                if (unit == "L/h") decimals = maxOf(decimals, 2) else if (unit == "kPa") decimals = maxOf(decimals, 1)
                return "%.${decimals}f".format(Locale.US, f(s.replace(",", "").toDouble()))
            }
            n(a) + (if (b.isNotEmpty()) dash + n(b) else "") + gap + label
        }
    }
}

/** Shrinks a long series for drawing without losing its highs and lows. */
object ChartSeries {
    fun downsample(points: List<Pair<Long, Double>>, maxPoints: Int = 600): List<Pair<Long, Double>> {
        if (points.size <= maxPoints) return points
        val bucket = Math.ceil(points.size / (maxPoints / 2.0)).toInt()
        return points.chunked(bucket).flatMap { part ->
            val lo = part.minBy { it.second }
            val hi = part.maxBy { it.second }
            if (lo === hi) listOf(lo) else if (lo.first <= hi.first) listOf(lo, hi) else listOf(hi, lo)
        }
    }
}
