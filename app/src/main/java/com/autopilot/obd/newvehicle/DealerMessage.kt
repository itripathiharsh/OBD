package com.autopilot.obd.newvehicle

import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The written notice to the dealer, filled in with the open points. The buyer reads and edits it before it is sent. */
object DealerMessage {
    const val REPLY_DAYS = 3

    fun text(v: NewVehicleEntity, r: NewReport, now: Long = System.currentTimeMillis()): String {
        fun day(ms: Long) = SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(ms))
        val vin = v.vin ?: tr("(VIN not entered)")
        val to = v.dealer?.let { tr("To: %s").format(it) + "\n\n" }.orEmpty()
        val points = r.issues.joinToString("\n") { l ->
            "• " + r.place(l) + " – " + listOf(l.detail, l.note).filter { it.isNotBlank() }.joinToString("; ") + if (l.stops) " " + tr("(serious)") else ""
        }
        val ask = when {
            r.issues.any { it.stops } -> tr("Please do not register or hand over this vehicle until this is resolved. Please confirm in writing by %s whether you will repair it, provide another vehicle, or refund my payment.")
            r.visit == Visit.FIRST -> tr("Please repair these points before registration, and confirm in writing by %s.")
            else -> tr("Please write these points on the delivery note, and confirm in writing by %s when each one will be repaired.")
        }.format(day(now + REPLY_DAYS * 86_400_000L))
        return to + tr("I inspected the vehicle \"%1\$s\", VIN %2\$s, on %3\$s and found:").format(v.title, vin, day(now)) + "\n" + points + "\n\n" + ask
    }
}
