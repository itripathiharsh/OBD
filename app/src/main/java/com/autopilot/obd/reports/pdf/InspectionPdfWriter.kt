package com.autopilot.obd.reports.pdf

import android.content.Context
import android.graphics.pdf.PdfDocument
import com.autopilot.obd.database.entities.InspectionEntity
import com.autopilot.obd.inspection.Check
import com.autopilot.obd.inspection.CheckSource
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.Checklist
import com.autopilot.obd.inspection.Section
import com.autopilot.obd.inspection.Verdict
import com.autopilot.obd.inspection.report
import com.autopilot.obd.reports.ReportFile
import com.autopilot.obd.reports.pdf.PdfReportWriter.Palette
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Used-car inspection as a PDF. Says for every line who checked it, and lists what nobody checked. */
class InspectionPdfWriter(private val context: Context) {

    private var imperial = false

    fun export(i: InspectionEntity, photo: (String) -> File, imperial: Boolean = false): ReportFile {
        this.imperial = imperial
        val r = i.report()
        val document = PdfDocument()
        val l = PdfReportWriter.Layout(document, i.isDemo)
        l.cover("Used-car inspection", "${i.title} · ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(i.updatedAtMs))}", "Inspection #${i.id}")
        l.headline(r.verdict.label + (r.score?.let { " · $it / 100" } ?: ""), verdictColor(r.verdict))
        l.body(r.verdict.advice)
        if (r.score == null) l.body("No total score: ${r.progress}% of the checks are done. A total needs every main area.")

        if (r.leftOut.isNotEmpty()) l.body("Not in the score, too few checks: ${r.leftOut.joinToString { it.label }}.")

        l.section("Car")
        l.kv("Registration", i.registration ?: "Not entered")
        l.kv("Year", i.year?.toString() ?: "Not entered")
        l.kv("Dashboard", i.dashKm?.let { if (imperial) "%,.0f mi".format(it * 0.621371) else "%,.0f km".format(it) } ?: "Not entered")
        l.kv("Number on papers", i.paperVin ?: "Not entered")
        l.kv("VIN from the car", i.carVin ?: "Not read")
        i.askingPrice?.let { l.kv("Asking price", "%,.0f".format(it)) }

        l.section("Scores")
        r.sections.forEach { s ->
            l.checkLine(s.section.label, s.score?.let { "$it / 100" } ?: "No score", scoreColor(s.score), "${s.judged} of ${s.total} checks done" + if (s.score == null) ". Too few for a score." else ".")
        }

        if (r.problems.isNotEmpty() || r.warnings.isNotEmpty()) {
            l.section("What to act on")
            (r.problems + r.warnings).forEach { c ->
                l.checkLine(c.title, if (c.critical && c.status == CheckStatus.PROBLEM) "Serious" else c.status.label, statusColor(c), sentences(c.detail, c.action, note(c)))
            }
        }

        l.section("All checks")
        Section.entries.forEach { section ->
            val done = r.checks.filter { it.section == section && it.status.judged }
            if (done.isNotEmpty()) {
                l.subHeader(section.label)
                done.forEach { l.checkLine(it.title, it.status.label, statusColor(it), sentences(it.detail, note(it), source(it))) }
            }
        }

        val photos = r.checks.flatMap { c -> c.photos.map { c.title to photo(it) } }.filter { it.second.exists() }
        if (photos.isNotEmpty()) { l.section("Photos"); l.photos(photos) }

        l.section("Not checked")
        l.body("These lines are unknown, not good.")
        r.open.forEach { l.bullet("${it.title}${if (it.status == CheckStatus.NOT_AVAILABLE) " (the car does not report it)" else ""}") }

        l.section("Never covered by this inspection")
        Checklist.neverCovered.forEach(l::bullet)
        l.body("This is a buyer's aid based on standard OBD-II data and the observations of the person who filled it in. It is not a certificate or a warranty, and it does not replace a mechanic's inspection.")
        l.finish()

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "carreadout-inspection-${i.id}-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.pdf")
        try { file.outputStream().use { document.writeTo(it) } } finally { document.close() }
        return ReportFile(file, "application/pdf", file.name)
    }

    /** Checklist answers are short labels without a full stop. */
    private fun sentences(vararg parts: String) = com.autopilot.obd.ui.format.UnitText.localize(
        parts.filter { it.isNotBlank() }.joinToString(" ") { if (it.last() in ".!?") it else "$it." },
        imperial,
    )
    /** The reader of the PDF is often someone else, so "you" would be wrong here. */
    private fun source(c: Check) = if (c.source == CheckSource.YOU) "Checked by a person" else c.source.label
    private fun note(c: Check) = if (c.note.isBlank()) "" else "Note: ${c.note}"
    private fun statusColor(c: Check) = when (c.status) { CheckStatus.GOOD -> Palette.green; CheckStatus.WATCH -> Palette.amber; CheckStatus.PROBLEM -> Palette.red; else -> Palette.muted }
    private fun scoreColor(s: Int?) = when { s == null -> Palette.muted; s >= 80 -> Palette.green; s >= 60 -> Palette.amber; else -> Palette.red }
    private fun verdictColor(v: Verdict) = when (v) { Verdict.AVOID -> Palette.red; Verdict.NEGOTIATE -> Palette.amber; Verdict.LOOKS_GOOD -> Palette.green; Verdict.NOT_FINISHED -> Palette.muted }
}
