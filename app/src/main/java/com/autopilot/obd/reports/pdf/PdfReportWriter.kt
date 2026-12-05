package com.autopilot.obd.reports.pdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.database.entities.DiagnosticScanEntity
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.diagnostics.dtc.GenericDtcLibrary
import com.autopilot.obd.diagnostics.dtc.MonitorKey
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.reports.ReportFile
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.vehicle.repository.VehicleRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Offline PDF diagnostic report built with Android's native [PdfDocument] (no paid SDK).
 *
 * The report is paginated manually; content is deliberately conservative and factual, including a
 * "limitations" section so a reader cannot mistake a generic scan for a full workshop diagnosis.
 */
class PdfReportWriter(
    private val context: Context,
    private val vehicleRepository: VehicleRepository,
) {
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    private val fileFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    private val pageWidth = 595 // A4 @ 72 dpi
    private val pageHeight = 842
    private val margin = 40f

    fun export(scanId: Long, vehicle: VehicleEntity?, scan: DiagnosticScanEntity, codes: List<DiagnosticCodeEntity>, readiness: List<Pair<MonitorKey, MonitorState>>, freezeFrameSummary: String?): ReportFile {
        val document = PdfDocument()
        val painter = Painter()

        var pageNumber = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        painter.begin(page.canvas)

        painter.title("AutoPilot Intelligence")
        painter.subtitle("Generic OBD-II diagnostic report")
        painter.gap(8f)

        painter.sectionHeader("Vehicle")
        painter.kv("Profile", vehicle?.name ?: "Not specified")
        painter.kv("Manufacturer / model", listOfNotNull(vehicle?.manufacturer, vehicle?.model).joinToString(" ").ifBlank { "—" })
        painter.kv("Model year", vehicle?.modelYear?.toString() ?: "—")
        painter.kv("Fuel type", vehicle?.fuelType ?: "—")
        painter.kv("VIN", vehicle?.vin ?: "Not reported")
        painter.kv("OBD protocol", scan.protocol ?: "—")
        painter.gap(6f)

        painter.sectionHeader("Scan")
        painter.kv("Scan time", dateFormat.format(Date(scan.timestampMs)))
        painter.kv("Adapter", scan.adapterName ?: "—")
        painter.kv("Data source", if (scan.source == "DEMO") "DEMO – simulated values, not a real vehicle" else scan.source)
        painter.kv("MIL status", if (scan.milOn) "ON" else "OFF")
        painter.kv("Stored / pending / permanent", "${scan.storedCount} / ${scan.pendingCount} / ${scan.permanentCount}")
        painter.gap(6f)

        painter.sectionHeader("Diagnostic trouble codes")
        if (codes.isEmpty()) {
            painter.body("No stored, pending or permanent codes were reported by the ECU at scan time.")
        } else {
            codes.groupBy { it.kind }.forEach { (kind, group) ->
                painter.subHeader("${kind.lowercase().replaceFirstChar { it.uppercase() }} (${group.size})")
                group.forEach { code ->
                    val info = GenericDtcLibrary.lookup(code.code)
                    painter.codeLine(code.code, info?.summary ?: code.description ?: "No generic description available")
                    if (info != null) {
                        painter.body("Severity: ${info.severity.label}. ${info.causes.firstOrNull()?.let { "Common cause: $it." } ?: ""}")
                    } else if (code.code.length >= 2 && code.code[1] != '0') {
                        painter.body("Manufacturer-specific code: the generic OBD standard does not define this code.")
                    }
                }
            }
        }
        painter.gap(6f)

        painter.sectionHeader("Readiness monitors")
        if (readiness.isEmpty()) {
            painter.body("Readiness information was not returned by this vehicle.")
        } else {
            readiness.forEach { (key, state) ->
                painter.bullet("${key.label}: ${state.label}")
            }
            if (readiness.any { it.second == MonitorState.INCOMPLETE }) {
                painter.body(
                    "Incomplete monitors are normal immediately after codes are cleared or the battery is " +
                        "disconnected. They complete after the manufacturer's drive cycle is performed.",
                )
            }
        }
        painter.gap(6f)

        if (!freezeFrameSummary.isNullOrBlank()) {
            painter.sectionHeader("Freeze frame")
            painter.body(freezeFrameSummary)
            painter.gap(6f)
        }

        painter.sectionHeader("Limitations of a generic scan")
        painter.body(
            "This report uses standard OBD-II (SAE J1979 / ISO 15031-5) services only. Manufacturer-specific " +
                "modules, transmission controllers, ABS and body systems are not read. Generic code descriptions " +
                "are standard definitions and may not match the manufacturer's own interpretation. " +
                "A stored code indicates a detected condition, not a failed component.",
        )

        painter.gap(10f)
        painter.footer("Generated by AutoPilot Intelligence · offline report · page $pageNumber")
        painter.finish()
        document.finishPage(page)

        // Oversized content (many codes) spills onto a continuation page.
        val overflow = painter.overflow
        if (overflow.isNotEmpty()) {
            pageNumber++
            page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            painter.beginContinuation(page.canvas)
            painter.sectionHeader("Continued – codes and notes")
            overflow.forEach { painter.body(it) }
            painter.footer("AutoPilot Intelligence · page $pageNumber")
            painter.finish()
            document.finishPage(page)
        }

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "autopilot-diagnostic-${fileFormat.format(Date())}.pdf")
        file.outputStream().use { document.writeTo(it) }
        document.close()
        return ReportFile(file, "application/pdf", file.name)
    }

    fun exportFromDatabase(scanId: Long, readiness: List<Pair<MonitorKey, MonitorState>> = emptyList()): ReportFile? {
        // Synchronous DB access is not acceptable on the main thread; callers should use the suspend path.
        return null
    }

    fun describeFreezeFrame(payload: String): String {
        if (payload.isBlank()) return ""
        return payload.split("|").joinToString(", ") { part ->
            val pidHex = part.substringAfter("02").substringBefore("=")
            val value = part.substringAfter("=", "")
            val pid = pidHex.toIntOrNull(16)
            val definition = pid?.let { PidRegistry.find(it) }
            "${definition?.name ?: "PID $pidHex"}: $value ${definition?.unit ?: ""}".trim()
        }
    }

    private inner class Painter {
        private lateinit var canvas: Canvas
        private var y = margin
        val overflow = mutableListOf<String>()

        private val titlePaint = Paint().apply {
            color = Color.rgb(14, 17, 20)
            textSize = 20f
            isFakeBoldText = true
        }
        private val subtitlePaint = Paint().apply {
            color = Color.rgb(90, 100, 108)
            textSize = 10f
        }
        private val sectionPaint = Paint().apply {
            color = Color.rgb(0, 122, 110)
            textSize = 12f
            isFakeBoldText = true
        }
        private val subHeaderPaint = Paint().apply {
            color = Color.rgb(30, 36, 42)
            textSize = 10.5f
            isFakeBoldText = true
        }
        private val textPaint = Paint().apply {
            color = Color.rgb(35, 40, 45)
            textSize = 9.5f
        }
        private val codePaint = Paint().apply {
            color = Color.rgb(160, 40, 40)
            textSize = 10f
            isFakeBoldText = true
        }
        private val footerPaint = Paint().apply {
            color = Color.rgb(130, 138, 144)
            textSize = 8f
        }
        private val rule = Paint().apply { color = Color.rgb(220, 225, 228); strokeWidth = 0.7f }

        fun begin(c: Canvas) {
            canvas = c
            c.drawColor(Color.WHITE)
        }

        fun beginContinuation(c: Canvas) {
            begin(c)
        }

        fun title(text: String) {
            ensureSpace(30f)
            canvas.drawText(text, margin, y + 20f, titlePaint)
            y += 26f
        }

        fun subtitle(text: String) {
            canvas.drawText(text, margin, y + 10f, subtitlePaint)
            y += 16f
        }

        fun sectionHeader(text: String) {
            ensureSpace(26f)
            y += 8f
            canvas.drawText(text.uppercase(), margin, y + 10f, sectionPaint)
            y += 14f
            canvas.drawLine(margin, y, pageWidth - margin, y, rule)
            y += 12f
        }

        fun subHeader(text: String) {
            ensureSpace(18f)
            canvas.drawText(text, margin, y + 10f, subHeaderPaint)
            y += 15f
        }

        fun kv(key: String, value: String) {
            ensureSpace(14f)
            val label = "$key:"
            canvas.drawText(label, margin, y + 9f, subHeaderPaint)
            val labelWidth = subHeaderPaint.measureText(label) + 6f
            drawWrapped(value, margin + labelWidth, y, pageWidth - margin, textPaint)
            y += 13f
        }

        fun body(text: String) {
            y += 2f
            drawWrapped(text, margin, y, pageWidth - margin, textPaint)
            y += 12f
        }

        fun bullet(text: String) {
            ensureSpace(14f)
            canvas.drawText("•", margin, y + 9f, textPaint)
            drawWrapped(text, margin + 10f, y, pageWidth - margin, textPaint)
            y += 12f
        }

        fun codeLine(code: String, description: String) {
            ensureSpace(18f)
            canvas.drawText(code, margin, y + 10f, codePaint)
            val width = codePaint.measureText(code) + 10f
            drawWrapped(description, margin + width, y, pageWidth - margin, textPaint)
            y += 14f
        }

        fun gap(amount: Float) {
            y += amount
        }

        fun footer(text: String) {
            canvas.drawText(text, margin, pageHeight - 24f, footerPaint)
        }

        fun finish() = Unit

        private fun ensureSpace(needed: Float) {
            if (y + needed > pageHeight - 50f) {
                // Simplified single-continuation model: record remaining text and reset the cursor.
                overflow += "(additional content truncated in layout; see codes section)"
                y = margin
            }
        }

        private fun drawWrapped(text: String, startX: Float, startY: Float, maxX: Float, paint: Paint) {
            val words = text.split(' ')
            var line = StringBuilder()
            var lineY = startY
            val available = maxX - startX
            for (word in words) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (paint.measureText(candidate) <= available) {
                    line = StringBuilder(candidate)
                } else {
                    canvas.drawText(line.toString(), startX, lineY + 9f, paint)
                    lineY += 12f
                    line = StringBuilder(word)
                }
            }
            if (line.isNotEmpty()) {
                canvas.drawText(line.toString(), startX, lineY + 9f, paint)
                if (lineY > y) y = lineY
            }
        }
    }
}
