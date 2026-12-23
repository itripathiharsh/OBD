package com.autopilot.obd.newvehicle

import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.ui.i18n.tr
import com.autopilot.obd.vehicle.vin.Vin
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** What the car's computer reported in one scan. Raw values, so a corrected VIN or odometer is compared again. Null means not reported. */
data class ScanValues(
    val atMs: Long,
    val vin: String? = null,
    val stored: List<String> = emptyList(),
    val pending: List<String> = emptyList(),
    /** False when the car did not answer. Then an empty list says nothing. */
    val codesRead: Boolean = false,
    val milOn: Boolean? = null,
    val kmWithMil: Double? = null,
    val kmSinceClear: Double? = null,
    val odometerKm: Double? = null,
    val volts: Double? = null,
    val rpm: Double? = null,
    val monitorsOpen: Int? = null,
    val monitorsTotal: Int? = null,
) {
    fun toJson(): String = JSONObject()
        .put("at", atMs).putOpt("vin", vin).put("stored", JSONArray(stored)).put("pending", JSONArray(pending)).put("read", codesRead)
        .putOpt("mil", milOn).putOpt("milKm", kmWithMil).putOpt("clearKm", kmSinceClear).putOpt("odo", odometerKm)
        .putOpt("v", volts).putOpt("rpm", rpm).putOpt("open", monitorsOpen).putOpt("total", monitorsTotal).toString()

    companion object {
        fun parse(json: String): ScanValues? {
            val o = runCatching { JSONObject(json) }.getOrNull()?.takeIf { it.has("at") } ?: return null
            fun num(k: String) = if (o.has(k)) o.optDouble(k).takeIf { it.isFinite() } else null
            fun list(k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
            return ScanValues(
                o.optLong("at"), o.optString("vin").ifBlank { null }, list("stored"), list("pending"), o.optBoolean("read"),
                if (o.has("mil")) o.optBoolean("mil") else null, num("milKm"), num("clearKm"), num("odo"), num("v"), num("rpm"),
                num("open")?.toInt(), num("total")?.toInt(),
            )
        }
    }
}

/** Judges a scan of a new car. Every sentence is built in the language of the app. */
object NewScan {
    const val VIN = "scan.vin"
    const val CODES = "scan.codes"
    const val MIL = "scan.mil"
    const val CLEARED = "scan.cleared"
    const val ODOMETER = "scan.odometer"
    const val VOLTAGE = "scan.voltage"
    const val MONITORS = "scan.monitors"

    /** A new car has so few km that even a small difference means something. */
    private const val KM_TOLERANCE = 5.0

    fun lines(s: ScanValues?, typedVin: String?, dashKm: Double?, electric: Boolean = false): List<NewLine> =
        listOf(vin(s, typedVin), codes(s), milKm(s), cleared(s, dashKm), odometer(s, dashKm), voltage(s, electric), monitors(s))

    private fun line(id: String, title: String, status: CheckStatus, detail: String, action: String = "", stop: Boolean = false) =
        NewLine(id, Zone.SCAN, tr(title), status, detail, action, stop, fromCar = true, optional = true)

    private fun waiting(id: String, title: String) = line(id, title, CheckStatus.NOT_CHECKED, tr("Not read yet."))
    private fun missing(id: String, title: String) = line(id, title, CheckStatus.NOT_AVAILABLE, tr("This car does not report it."))
    private fun km(v: Double) = "%,d km".format(v.roundToInt())

    private fun vin(s: ScanValues?, typed: String?): NewLine {
        val title = "VIN stored in the car"
        s ?: return waiting(VIN, title)
        val car = s.vin?.let(Vin::normalise) ?: return missing(VIN, title)
        val mine = typed?.let(Vin::normalise).orEmpty()
        return when {
            mine.length < 5 -> line(VIN, title, CheckStatus.NOT_CHECKED, tr("The car reports %s. Type the VIN from the plate in the details to compare.").format(car))
            car == mine || (mine.length < 17 && car.endsWith(mine)) -> line(VIN, title, CheckStatus.GOOD, tr("Same as the number you typed: %s.").format(car))
            else -> line(VIN, title, CheckStatus.PROBLEM, tr("The car reports %1\$s, you typed %2\$s.").format(car, mine),
                tr("First check your typing, and that the adapter is in this car. If they really differ, do not accept it without a written explanation."), stop = true)
        }
    }

    private fun codes(s: ScanValues?): NewLine {
        val title = "Fault codes"
        s ?: return waiting(CODES, title)
        return when {
            s.stored.isNotEmpty() -> line(CODES, title, CheckStatus.PROBLEM, tr("Stored: %s.").format(s.stored.joinToString()), tr("Ask for a written diagnosis. Do not let them only clear it."))
            !s.codesRead -> line(CODES, title, CheckStatus.NOT_CHECKED, tr("The car did not answer. This is not a clean result. Scan again."))
            s.milOn == true -> line(CODES, title, CheckStatus.PROBLEM, tr("No code is listed, but the car asks for the check-engine light."), tr("Ask for a written diagnosis. Do not let them only clear it."))
            s.pending.isNotEmpty() -> line(CODES, title, CheckStatus.WATCH, tr("Seen once, not confirmed: %s.").format(s.pending.joinToString()), tr("Drive a little and scan again."))
            else -> line(CODES, title, CheckStatus.GOOD, tr("None stored."))
        }
    }

    private fun milKm(s: ScanValues?): NewLine {
        val title = "Distance with the warning light on"
        s ?: return waiting(MIL, title)
        val v = s.kmWithMil ?: return missing(MIL, title)
        return if (v < 1) line(MIL, title, CheckStatus.GOOD, "0 km")
        else line(MIL, title, CheckStatus.PROBLEM, km(v), tr("The warning light has been on before. Ask why, in writing."))
    }

    private fun cleared(s: ScanValues?, dashKm: Double?): NewLine {
        val title = "Distance since codes were cleared"
        s ?: return waiting(CLEARED, title)
        val since = s.kmSinceClear ?: return missing(CLEARED, title)
        val odo = s.odometerKm ?: dashKm ?: return line(CLEARED, title, CheckStatus.NOT_CHECKED, tr("%s. Type the odometer in the details to compare.").format(km(since)))
        return when {
            // The counter stops at 65,535 km, far above any new car.
            since > odo + KM_TOLERANCE -> line(CLEARED, title, CheckStatus.PROBLEM, tr("%1\$s, more than the odometer shows (%2\$s).").format(km(since), km(odo)), tr("The odometer cannot be right. Ask for a written explanation."))
            since < odo - 2 * KM_TOLERANCE -> line(CLEARED, title, CheckStatus.WATCH, tr("%1\$s, but the odometer shows %2\$s. Codes were cleared after it was built.").format(km(since), km(odo)), tr("It can be normal work before delivery. Ask what was cleared, and why."))
            else -> line(CLEARED, title, CheckStatus.GOOD, tr("%s, close to the odometer.").format(km(since)))
        }
    }

    private fun odometer(s: ScanValues?, dashKm: Double?): NewLine {
        val title = "Odometer in the computer"
        s ?: return waiting(ODOMETER, title)
        val car = s.odometerKm ?: return missing(ODOMETER, title)
        dashKm ?: return line(ODOMETER, title, CheckStatus.NOT_CHECKED, tr("%s. Type the odometer in the details to compare.").format(km(car)))
        return if (kotlin.math.abs(car - dashKm) <= KM_TOLERANCE) line(ODOMETER, title, CheckStatus.GOOD, tr("Same as the dashboard: %s.").format(km(car)))
        else line(ODOMETER, title, if (car > dashKm) CheckStatus.PROBLEM else CheckStatus.WATCH, tr("The computer has %1\$s, you typed %2\$s.").format(km(car), km(dashKm)), tr("First read the dashboard again. If they still differ, ask for a written explanation."))
    }

    private fun voltage(s: ScanValues?, electric: Boolean): NewLine {
        val title = "Charging voltage"
        s ?: return waiting(VOLTAGE, title)
        val v = s.volts ?: return missing(VOLTAGE, title)
        val shown = "%.1f V".format(java.util.Locale.US, v)
        return when {
            !electric && (s.rpm ?: 0.0) < 400 -> line(VOLTAGE, title, CheckStatus.NOT_CHECKED, tr("%s with the engine off. Start the engine and scan again.").format(shown))
            v > 15.2 || v < 12.0 -> line(VOLTAGE, title, CheckStatus.PROBLEM, shown, tr("Have the battery and its charging tested."))
            v < 13.2 -> line(VOLTAGE, title, CheckStatus.WATCH, shown, tr("Some cars lower it on purpose. Switch the headlamps on and scan again. If it stays low, have it tested."))
            else -> line(VOLTAGE, title, CheckStatus.GOOD, shown)
        }
    }

    private fun monitors(s: ScanValues?): NewLine {
        val title = "Emission self-checks"
        s ?: return waiting(MONITORS, title)
        val total = s.monitorsTotal?.takeIf { it > 0 } ?: return missing(MONITORS, title)
        val open = s.monitorsOpen ?: 0
        return if (open == 0) line(MONITORS, title, CheckStatus.GOOD, tr("All finished."))
        else line(MONITORS, title, CheckStatus.NOT_CHECKED, tr("%1\$d of %2\$d not finished yet. This is normal with few km, not a fault. Scan again after about 100 km.").format(open, total))
    }

    /** Shown before the first scan, so nobody reads more into it than it can say. */
    val limits = listOf(
        "Ask the dealer before you plug anything in. The car is not yours yet.",
        "If the dealer refuses, that is not proof of a fault.",
        "A clean scan does not prove that the car had no accident. It cannot see paint, body or tyres.",
        "It does not read airbag, ABS and most gearbox faults.",
        "Many electric cars report very little.",
    )
}
