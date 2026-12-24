package com.autopilot.obd.reports.pdf

import android.content.Context
import android.graphics.pdf.PdfDocument
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.newvehicle.NewChecklist
import com.autopilot.obd.newvehicle.NewLine
import com.autopilot.obd.newvehicle.NewVerdict
import com.autopilot.obd.newvehicle.Zone
import com.autopilot.obd.newvehicle.place
import com.autopilot.obd.newvehicle.report
import com.autopilot.obd.newvehicle.setup
import com.autopilot.obd.reports.ReportFile
import com.autopilot.obd.reports.pdf.PdfReportWriter.Palette
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.i18n.Lang
import com.autopilot.obd.ui.i18n.tr
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The check of a new vehicle as a PDF, in the language of the app. Every photo carries its date, time and VIN. */
class NewVehiclePdfWriter(private val context: Context) {

    /** [stamped] turns photo names into stamped copies. */
    fun export(v: NewVehicleEntity, stamped: (List<String>) -> Map<String, File>, imperial: Boolean = false): ReportFile {
        val r = v.report()
        val s = v.setup
        fun words(vararg parts: String) = UnitText.localize(parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ") { if (it.last() in ".!?।") it else it + if (Lang.isHindi) "।" else "." }, imperial)
        val document = PdfDocument()
        val l = PdfReportWriter.Layout(document, v.isDemo, tr("Made offline with CarReadout"))
        l.cover(tr("New vehicle check"), "${v.title} · ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(v.updatedAtMs))}", "#${v.id}")
        l.headline(tr(r.verdict.label), color(r.verdict))
        l.body(tr(r.advice))
        l.body(listOf(tr("%d%% done").format(r.progress), tr("%d open").format(r.issues.size)).joinToString(" · "))
        if (r.quick) l.body(tr("This is the 10-minute version. Many checks were left out."))

        l.section(tr("Your vehicle"))
        l.kv(tr("VIN"), v.vin ?: tr("Not entered"))
        l.kv(tr("Type"), "${tr(s.kind.label)} · ${tr(s.fuel.label)}")
        l.kv(tr("Odometer"), v.dashKm?.let { UnitText.localize("%,.0f km".format(it), imperial) } ?: tr("Not entered"))
        v.dealer?.let { l.kv(tr("Dealer"), it) }
        l.kv(tr("Visit"), tr(r.visit.label))

        fun note(n: NewLine) = if (n.note.isBlank()) "" else tr("Note: %s").format(n.note)
        val issues = r.issues
        if (issues.isNotEmpty()) {
            l.section(tr("Open problems"))
            issues.forEach { l.checkLine(r.place(it), tr(label(it)), color(it), words(it.detail, it.action, note(it))) }
        }
        val fixed = r.lines.filter { it.fixed && it.found }
        if (fixed.isNotEmpty()) {
            l.section(tr("Repaired"))
            fixed.forEach { l.checkLine(r.place(it), tr("Repaired"), Palette.green, words(it.detail, note(it))) }
        }

        // The photos come before the long list, because they are what the dealer has to answer.
        val shots = r.lines.flatMap { line -> line.photos.map { r.place(line) to it } }
        val files = if (shots.isEmpty()) emptyMap() else stamped(shots.map { it.second })
        val photos = shots.mapNotNull { (caption, name) -> files[name]?.let { caption to it } }
        if (photos.isNotEmpty()) {
            l.section(tr("Photos"))
            l.photos(photos, perRow = 2)
            l.body(tr("Date and time come from the phone's clock, and the VIN was typed in by the buyer."))
        }
        if (photos.size < shots.size) l.body(tr("Photos that could not be read: %d").format(shots.size - photos.size))

        l.section(tr("All checks"))
        Zone.entries.forEach { z ->
            val done = r.lines.filter { it.zone == z && it.status.judged }
            if (done.isNotEmpty()) {
                l.subHeader(tr(z.label(r.kind)))
                done.forEach { l.checkLine(it.title, tr(label(it)), color(it), words(it.detail, note(it), if (it.fromCar) tr("Read by the scan") else "")) }
            }
        }
        if (s.hasScan) {
            if (v.scanRefused) l.body(tr("OBD scan and engine tests: not done, because the dealer did not allow the adapter. This is not proof of a fault."))
            else l.body(tr("A clean scan does not prove that the car had no accident. It cannot see paint, body or tyres."))
        }

        l.section(tr("Not checked"))
        l.body(tr("These lines are unknown, not good."))
        val open = r.lines.filter { !it.status.judged && it.status != CheckStatus.NOT_AVAILABLE && it.zone.visit <= r.visit && it.zone != Zone.BEFORE }
        if (open.isEmpty()) l.body(tr("None."))
        // Without an adapter one line says it all, instead of twenty.
        val used = r.lines.any { it.fromCar && it.status.judged }
        open.filter { used || !it.fromCar }.forEach { l.bullet(r.place(it)) }
        if (!used && s.hasScan && !v.scanRefused) l.bullet(tr("Fault scan and engine tests with an OBD adapter"))

        l.section(tr("Never covered by this check"))
        NewChecklist.neverCovered.forEach { l.bullet(tr(it)) }
        l.body(tr("This is a buyer's own record. It is not a certificate or a warranty, and it does not replace a mechanic."))
        l.finish()

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "carreadout-new-vehicle-${v.id}-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.pdf")
        try { file.outputStream().use { document.writeTo(it) } } finally { document.close() }
        return ReportFile(file, "application/pdf", file.name)
    }

    private fun label(l: NewLine) = when { l.fixed -> "Repaired"; l.stops -> "Serious"; else -> l.status.label }
    private fun color(l: NewLine) = when { l.fixed || l.status == CheckStatus.GOOD -> Palette.green; l.status == CheckStatus.WATCH -> Palette.amber; l.status == CheckStatus.PROBLEM -> Palette.red; else -> Palette.muted }
    private fun color(v: NewVerdict) = when (v) { NewVerdict.REJECT -> Palette.red; NewVerdict.AFTER_REPAIRS -> Palette.amber; NewVerdict.ACCEPT -> Palette.green; NewVerdict.NOT_FINISHED -> Palette.muted }
}
