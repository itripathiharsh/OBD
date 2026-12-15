package com.autopilot.obd.ownership

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.database.entities.ServiceItemEntity
import java.util.Calendar
import kotlin.math.max

/**
 * Service and document reminders.
 *
 * An item is due at whichever comes first: a distance since it was last done, a time since it was last done,
 * or a fixed expiry date (insurance, PUC). This is how makers write their schedules ("10,000 km or 12 months,
 * whichever comes first").
 *
 * Built-in intervals are starting points, not the maker's word: intervals differ by model and engine, so every
 * one can be changed, and the screen says to check the owner's manual. Only engine oil is switched on by
 * default, because "10,000 km or 1 year" is what the common Indian petrol cars specify (Hyundai's manual lists
 * 10,000 km or 12 months; most Maruti petrol cars the same). Spark plugs and coolant vary too widely to guess,
 * so they start without an interval.
 */
object ServiceSchedule {

    data class Template(
        val kind: String,
        val title: String,
        val intervalKm: Int?,
        val intervalMonths: Int?,
        val isDocument: Boolean = false,
        val onByDefault: Boolean = false,
        val hint: String,
        val petrolOnly: Boolean = false,
        val dieselOnly: Boolean = false,
    )

    val templates: List<Template> = listOf(
        Template("ENGINE_OIL", "Engine oil and filter", 10_000, 12, onByDefault = true,
            hint = "Common for Indian cars: 10,000 km or 1 year. Some diesels and turbo petrols need it sooner; check the manual."),
        Template("AIR_FILTER", "Air filter", 20_000, 24,
            hint = "Often 20,000 km. In dusty areas check it at every oil change."),
        Template("CABIN_FILTER", "AC cabin filter", 10_000, 12,
            hint = "Replace when the AC smells or airflow drops; usually yearly."),
        Template("BRAKE_FLUID", "Brake fluid", 40_000, 24,
            hint = "Brake fluid absorbs water, so most makers ask for a change every 2 years."),
        Template("COOLANT", "Coolant", null, null,
            hint = "Long-life coolant lasts from 40,000 km to over 100,000 km depending on the car. Enter your manual's interval."),
        Template("SPARK_PLUGS", "Spark plugs", null, null, petrolOnly = true,
            hint = "Varies from 40,000 km (standard plugs) to 150,000 km (iridium). Enter your manual's interval."),
        Template("FUEL_FILTER", "Diesel fuel filter", null, null, dieselOnly = true,
            hint = "Water in diesel damages injectors. Enter your manual's interval."),
        Template("TYRE_ROTATION", "Tyre rotation and alignment", 10_000, null,
            hint = "Rotating every 10,000 km evens out tyre wear."),
        Template("BATTERY", "Battery check", null, 12,
            hint = "Car batteries in India usually last 3 to 5 years. A yearly check at the service is enough."),
        Template("INSURANCE", "Insurance", null, null, isDocument = true, onByDefault = false,
            hint = "Enter the expiry date on your policy. Driving uninsured is an offence."),
        Template("PUC", "PUC certificate", null, null, isDocument = true,
            hint = "Enter the expiry date printed on the certificate. Validity depends on the BS norm and age of the car, and the rules changed in November 2026, so the printed date is the one that counts."),
    )

    fun template(kind: String): Template? = templates.firstOrNull { it.kind == kind }

    /** Items a new car starts with: every template that fits its fuel, with only the default ones switched on. */
    fun defaultsFor(vehicleId: Long, fuel: FuelKind): List<ServiceItemEntity> = templates
        .filter { !(it.petrolOnly && (fuel == FuelKind.DIESEL || fuel == FuelKind.ELECTRIC)) }
        .filter { !(it.dieselOnly && fuel != FuelKind.DIESEL) }
        .filter { !(fuel == FuelKind.ELECTRIC && it.kind in setOf("ENGINE_OIL", "AIR_FILTER", "SPARK_PLUGS", "COOLANT", "FUEL_FILTER")) }
        .map { t ->
            ServiceItemEntity(
                vehicleId = vehicleId,
                kind = t.kind,
                title = t.title,
                intervalKm = t.intervalKm,
                intervalMonths = t.intervalMonths,
                enabled = t.onByDefault,
            )
        }

    enum class Level { OK, SOON, DUE, UNKNOWN }

    data class Status(
        val level: Level,
        /** Odometer at which it is due, when it goes by distance. */
        val dueKm: Double?,
        /** Date at which it is due, when it goes by time or expiry. */
        val dueMs: Long?,
        val kmLeft: Double?,
        val daysLeft: Long?,
        /** Plain words for the list: "Due in 1,200 km or 40 days". */
        val text: String,
        /** Identifies this due point, so the same reminder is not sent twice. */
        val key: String,
    )

    private const val DAY = 24L * 60 * 60 * 1000

    /** Soon: within 10 % of the distance interval (at least 500 km), or within 30 days. */
    fun status(item: ServiceItemEntity, odometerKm: Double?, now: Long): Status {
        val dueMs: Long? = item.expiresMs ?: item.intervalMonths?.let { m -> item.lastDoneMs?.let { addMonths(it, m) } }
        val dueKm: Double? = if (item.expiresMs != null) null else item.intervalKm?.let { k -> item.lastDoneKm?.let { it + k } }
        val kmLeft = if (dueKm != null && odometerKm != null) dueKm - odometerKm else null
        val daysLeft = dueMs?.let { Math.floorDiv(it - now, DAY) }

        if (dueKm == null && dueMs == null) {
            val text = when {
                item.expiresMs == null && item.intervalKm == null && item.intervalMonths == null ->
                    if (template(item.kind)?.isDocument == true) "Enter the expiry date" else "Enter the interval from your manual"
                item.lastDoneMs == null && item.lastDoneKm == null -> "Enter when it was last done"
                item.intervalKm != null && item.lastDoneKm == null -> "Enter the odometer when it was last done"
                else -> "Enter when it was last done"
            }
            return Status(Level.UNKNOWN, null, null, null, null, text, "")
        }
        val soonKm = max(500.0, (item.intervalKm ?: 0) * 0.10)
        val overKm = kmLeft != null && kmLeft <= 0
        val overDate = daysLeft != null && dueMs != null && now >= dueMs
        val soon = (kmLeft != null && kmLeft <= soonKm) || (daysLeft != null && daysLeft <= 30)
        val level = when {
            overKm || overDate -> Level.DUE
            soon -> Level.SOON
            else -> Level.OK
        }
        val document = item.expiresMs != null
        val parts = buildList {
            if (kmLeft != null) add(if (kmLeft <= 0) "${km(-kmLeft)} overdue" else "in ${km(kmLeft)}")
            if (daysLeft != null && dueMs != null) add(
                when {
                    now >= dueMs -> if (document) "expired ${days(Math.floorDiv(now - dueMs, DAY))} ago" else "${days(Math.floorDiv(now - dueMs, DAY))} overdue"
                    daysLeft == 0L -> if (document) "expires today" else "today"
                    else -> if (document) "expires in ${days(daysLeft)}" else "in ${days(daysLeft)}"
                },
            )
        }
        val text = when {
            level == Level.DUE && document -> parts.joinToString(", ").replaceFirstChar { it.uppercase() }
            level == Level.DUE -> "Due now: " + parts.joinToString(", ")
            document -> parts.joinToString(", ").replaceFirstChar { it.uppercase() }
            else -> "Due " + parts.joinToString(" or ")
        }
        return Status(level, dueKm, dueMs, kmLeft, daysLeft, text, "${dueKm?.toLong() ?: "-"}/${dueMs ?: "-"}")
    }

    /** Which reminder to send now, if any: each level of each due point is sent once. */
    fun reminderToSend(item: ServiceItemEntity, status: Status): String? {
        if (!item.enabled || status.level == Level.OK || status.level == Level.UNKNOWN) return null
        val tag = "${status.level}@${status.key}"
        return if (item.notified == tag) null else tag
    }

    fun addMonths(ms: Long, months: Int): Long = Calendar.getInstance().apply { timeInMillis = ms; add(Calendar.MONTH, months) }.timeInMillis

    private fun km(v: Double): String = "%,.0f km".format(v)
    private fun days(d: Long): String = if (d == 1L) "1 day" else "$d days"
}
