package com.autopilot.obd.reports

import android.content.Context
import android.graphics.pdf.PdfDocument
import com.autopilot.obd.coaching.CoachEventType
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.database.entities.TripPointEntity
import com.autopilot.obd.ownership.RouteCheck
import com.autopilot.obd.reports.pdf.PdfReportWriter
import com.autopilot.obd.ui.format.UnitText
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One trip as a PDF to share, or as a CSV with the summary and the GPS route. Units follow Settings. */
class TripReportWriter(private val context: Context) {
    private val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
    private val human = SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.getDefault())
    private val time = SimpleDateFormat("HH:mm", Locale.getDefault())

    private fun events(t: TripEntity): List<Pair<CoachEventType, Int>> = t.events.split(';').mapNotNull { p ->
        p.split('=').takeIf { it.size == 2 }?.let { (k, v) -> runCatching { CoachEventType.valueOf(k) }.getOrNull()?.let { it to (v.toIntOrNull() ?: 0) } }
    }

    /** Summary rows shared by the PDF and CSV, already in the chosen units. */
    fun summary(t: TripEntity, route: RouteCheck.Result?, imperial: Boolean): List<Pair<String, String>> = buildList {
        add("Vehicle" to t.vehicleName)
        add("Started" to human.format(Date(t.startedAtMs)))
        add("Ended" to time.format(Date(t.endedAtMs)))
        add("Duration" to "${((t.endedAtMs - t.startedAtMs) / 60_000).coerceAtLeast(1)} min")
        add("Distance (car)" to ReportUnits.distance(t.distanceKm, imperial))
        route?.gpsKm?.let { add("Distance (GPS)" to ReportUnits.distance(it, imperial)) }
        t.maxSpeedKph?.let { add("Top speed" to ReportUnits.speed(it, imperial)) }
        add("Fuel used" to (t.fuelUsed?.let { ReportUnits.fuel(it, t.fuelUnit, imperial) + " (sensor estimate)" } ?: "Not available"))
        t.economy?.let { add("Economy" to ReportUnits.economy(it, t.fuelUnit, imperial) + " (sensor estimate)") }
        t.cost?.let { add("Fuel cost" to "₹" + ReportUnits.number(it, 0)) }
        t.efficiencyPct?.let { add("Against rated economy" to "${ReportUnits.number(it, 0)} %") }
        add("Eco score" to "${t.ecoScore} / 100")
        add("Harsh starts" to t.harshAccelerations.toString())
        add("Harsh stops" to t.harshBrakes.toString())
        add("Idling" to "${t.idleSeconds / 60} min")
        t.healthScore?.let { add("Car health at the end" to "$it / 100") }
        add("Data source" to if (t.source == "DEMO") "Demo (simulated car)" else "OBD-II adapter")
    }

    fun pdf(t: TripEntity, points: List<TripPointEntity>, imperial: Boolean): ReportFile {
        val route = points.takeIf { it.isNotEmpty() }?.let { RouteCheck.analyse(it) }
        val document = PdfDocument()
        val l = PdfReportWriter.Layout(document, t.source == "DEMO")
        l.cover("Trip report", "${t.vehicleName}  ·  ${human.format(Date(t.startedAtMs))}", "Trip #${t.id}")
        l.body(UnitText.localize(t.highlight, imperial))
        l.section("Summary")
        summary(t, route, imperial).forEach { (k, v) -> l.kv(k, v) }

        val ev = events(t)
        if (ev.isNotEmpty()) {
            l.section("Driving")
            ev.forEach { (type, n) -> l.bullet("${type.title}: $n") }
        }
        l.section("Tip for next time")
        l.body(UnitText.localize(t.tip, imperial))

        if (route != null) {
            l.section("Route and accuracy")
            l.body("${route.points} GPS fixes, ${route.usablePoints} clear enough to measure distance.")
            route.gpsKm?.let { gps ->
                val diff = (t.distanceKm - gps) / gps * 100
                l.bullet("The car counted ${ReportUnits.distance(t.distanceKm, imperial)}, GPS ${ReportUnits.distance(gps, imperial)} (${if (diff >= 0) "+" else ""}${ReportUnits.number(diff, 1)} %).")
            }
            RouteCheck.speedText(route)?.let { l.bullet(it) }
                ?: l.bullet("Speed not compared: needs at least ${RouteCheck.MIN_SPEED_SAMPLES} moments above 30 km/h with a clear GPS fix.")
        }

        l.section("About these figures")
        l.body(
            "Fuel and economy are estimated from the engine's sensors, not measured at the pump. The Fuel log in the app " +
                "gives the true figure from full-tank fills. Distance comes from the car's speed signal. " + ReportUnits.label(imperial) + ".",
        )
        l.finish()
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val name = "trip-${t.id}-${stamp.format(Date(t.startedAtMs))}.pdf"
        val file = File(dir, name)
        file.outputStream().use { document.writeTo(it) }
        document.close()
        return ReportFile(file = file, mimeType = "application/pdf", displayName = name)
    }

    fun csv(t: TripEntity, points: List<TripPointEntity>, imperial: Boolean): ReportFile {
        val route = points.takeIf { it.isNotEmpty() }?.let { RouteCheck.analyse(it) }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val name = "trip-${t.id}-${stamp.format(Date(t.startedAtMs))}.csv"
        val file = File(dir, name)
        val iso = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        file.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("\uFEFF")
            w.appendLine("# AutoPilot Intelligence trip export")
            w.appendLine("# units=${if (imperial) "imperial" else "metric"}")
            w.appendLine("field,value")
            summary(t, route, imperial).forEach { (k, v) -> w.appendLine("${esc(k)},${esc(v)}") }
            if (points.isNotEmpty()) {
                w.appendLine()
                w.appendLine("time,latitude,longitude,accuracy_m,gps_speed_${ReportUnits.speedUnit(imperial).replace("/", "")},car_speed_${ReportUnits.speedUnit(imperial).replace("/", "")}")
                points.forEach { p ->
                    w.appendLine(
                        listOf(
                            iso.format(Date(p.timeMs)),
                            String.format(Locale.US, "%.6f", p.lat),
                            String.format(Locale.US, "%.6f", p.lon),
                            ReportUnits.number(p.accuracyM.toDouble(), 0),
                            p.gpsSpeedKph?.let { ReportUnits.number(ReportUnits.speedValue(it.toDouble(), imperial), 1) } ?: "",
                            p.obdSpeedKph?.let { ReportUnits.number(ReportUnits.speedValue(it.toDouble(), imperial), 1) } ?: "",
                        ).joinToString(","),
                    )
                }
            }
        }
        return ReportFile(file = file, mimeType = "text/csv", displayName = name)
    }

    /** The route as GPX, which any maps app (Google Maps via My Maps, OsmAnd, Strava…) can open. */
    fun gpx(t: TripEntity, points: List<TripPointEntity>): ReportFile? {
        if (points.size < 2) return null
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val name = "trip-${t.id}-${stamp.format(Date(t.startedAtMs))}.gpx"
        val file = File(dir, name)
        file.bufferedWriter().use { w ->
            w.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            w.appendLine("""<gpx version="1.1" creator="AutoPilot Intelligence" xmlns="http://www.topografix.com/GPX/1/1">""")
            w.appendLine("  <trk><name>${xml(t.vehicleName)} ${human.format(Date(t.startedAtMs))}</name><trkseg>")
            points.forEach { p ->
                w.appendLine("""    <trkpt lat="${String.format(Locale.US, "%.6f", p.lat)}" lon="${String.format(Locale.US, "%.6f", p.lon)}"><time>${iso.format(Date(p.timeMs))}</time></trkpt>""")
            }
            w.appendLine("  </trkseg></trk>")
            w.appendLine("</gpx>")
        }
        return ReportFile(file = file, mimeType = "application/gpx+xml", displayName = name)
    }

    private fun esc(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
