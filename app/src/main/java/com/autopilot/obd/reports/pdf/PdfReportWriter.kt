package com.autopilot.obd.reports.pdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
 * Content flows across as many A4 pages as it needs: every block asks [Layout.ensure] for room and a
 * new page (with header and footer) is started when it does not fit. The report ends with a
 * limitations section so a reader cannot mistake a generic scan for a full workshop diagnosis.
 */
class PdfReportWriter(
    private val context: Context,
    @Suppress("unused") private val vehicleRepository: VehicleRepository,
) {
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    private val fileFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    fun export(
        scanId: Long,
        vehicle: VehicleEntity?,
        scan: DiagnosticScanEntity,
        codes: List<DiagnosticCodeEntity>,
        readiness: List<Pair<MonitorKey, MonitorState>>,
        freezeFrameSummary: String?,
    ): ReportFile {
        val document = PdfDocument()
        val layout = Layout(document, scan.source == "DEMO")

        layout.cover(
            title = "Diagnostic report",
            subtitle = "${vehicle?.name ?: "Vehicle"}  ·  ${dateFormat.format(Date(scan.timestampMs))}",
            reportId = "Scan #$scanId",
        )

        layout.statRow(
            listOf(
                "MIL" to if (scan.milOn) "ON" else "OFF",
                "Stored" to scan.storedCount.toString(),
                "Pending" to scan.pendingCount.toString(),
                "Permanent" to scan.permanentCount.toString(),
            ),
            highlight = if (scan.milOn) Palette.red else Palette.green,
        )

        layout.section("Vehicle")
        layout.kv("Profile", vehicle?.name ?: "Not specified")
        layout.kv("Make / model", listOfNotNull(vehicle?.manufacturer, vehicle?.model).joinToString(" ").ifBlank { "Not specified" })
        layout.kv("Model year", vehicle?.modelYear?.toString() ?: "Not specified")
        layout.kv("Fuel type", vehicle?.fuelType ?: "Not specified")
        layout.kv("VIN", vehicle?.vin ?: "Not reported by the vehicle")

        layout.section("Scan")
        layout.kv("Scan time", dateFormat.format(Date(scan.timestampMs)))
        layout.kv("Adapter", scan.adapterName ?: "Not recorded")
        layout.kv("OBD protocol", scan.protocol ?: "Not recorded")
        layout.kv("Data source", if (scan.source == "DEMO") "DEMO - simulated values, not a real vehicle" else scan.source)

        layout.section("Diagnostic trouble codes")
        if (codes.isEmpty()) {
            layout.body("The ECU reported no stored, pending or permanent codes at scan time.")
        } else {
            val order = listOf("STORED", "PENDING", "PERMANENT", "CLEARED")
            codes.groupBy { it.kind }
                .toSortedMap(compareBy { order.indexOf(it).let { i -> if (i < 0) order.size else i } })
                .forEach { (kind, group) ->
                    layout.subHeader("${kind.lowercase().replaceFirstChar { it.uppercase() }} (${group.size})")
                    group.forEach { code ->
                        val info = GenericDtcLibrary.lookup(code.code)
                        val verdict = com.autopilot.obd.diagnostics.dtc.DtcInterpreter.explain(code.code, code.description)
                        layout.codeBlock(
                            code = code.code,
                            title = info?.summary ?: code.description ?: "No generic description available",
                            detail = buildString {
                                append("Urgency: ${verdict.urgency.label}. ${verdict.urgencyReason} ")
                                append("Check first (generic reference, not a diagnosis): " + verdict.likelyParts.joinToString("; ") + ".")
                                if (code.code.length >= 2 && code.code[1] != '0' && info == null) append(" Manufacturer-specific code: the generic OBD standard does not define it.")
                            },
                        )
                    }
                }
        }

        layout.section("Readiness monitors")
        if (readiness.isEmpty()) {
            layout.body("Readiness information was not returned by this vehicle.")
        } else {
            readiness.forEach { (key, state) -> layout.statusLine(key.label, state.label, state) }
            if (readiness.any { it.second == MonitorState.INCOMPLETE }) {
                layout.body(
                    "Incomplete monitors are normal immediately after codes are cleared or the battery is " +
                        "disconnected. They complete after the manufacturer's drive cycle is performed.",
                )
            }
        }

        if (!freezeFrameSummary.isNullOrBlank()) {
            layout.section("Freeze frame")
            freezeFrameSummary.lines().filter { it.isNotBlank() }.forEach { layout.bullet(it) }
        }

        layout.section("Limitations of a generic scan")
        layout.body(
            "This report uses standard OBD-II (SAE J1979 / ISO 15031-5) services only. Manufacturer-specific " +
                "modules, transmission controllers, ABS and body systems are not read. Generic code descriptions " +
                "are standard definitions and may not match the manufacturer's own interpretation. " +
                "A stored code indicates a detected condition, not a failed component, and clearing a code " +
                "does not repair the underlying fault.",
        )

        layout.finish()

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "autopilot-diagnostic-${fileFormat.format(Date())}.pdf")
        file.outputStream().use { document.writeTo(it) }
        document.close()
        return ReportFile(file, "application/pdf", file.name)
    }

    /**
     * Turns the stored freeze-frame payload (`02XX=value|...|dtc=P0303`) into one readable line per
     * parameter, using the registry for names and units.
     */
    fun describeFreezeFrame(payload: String): String {
        if (payload.isBlank()) return ""
        return payload.split("|").mapNotNull { part ->
            val key = part.substringBefore("=", "")
            val value = part.substringAfter("=", "")
            when {
                key == "dtc" -> "Triggering code: $value"
                key.length == 4 && key.startsWith("02") -> {
                    val definition = key.substring(2).toIntOrNull(16)?.let { PidRegistry.find(it) }
                    val name = definition?.name ?: "PID ${key.substring(2)}"
                    if (value == "n/a") "$name: not reported" else "$name: ${value.trimEnd('0').trimEnd('.')} ${definition?.unit ?: ""}".trim()
                }
                else -> null
            }
        }.joinToString("\n")
    }

    private object Palette {
        val ink = Color.rgb(15, 23, 42)
        val text = Color.rgb(51, 65, 85)
        val muted = Color.rgb(100, 116, 139)
        val line = Color.rgb(226, 232, 240)
        val surface = Color.rgb(248, 250, 252)
        val brand = Color.rgb(37, 99, 235)
        val green = Color.rgb(22, 163, 74)
        val amber = Color.rgb(217, 119, 6)
        val red = Color.rgb(220, 38, 38)
    }

    private class Layout(private val document: PdfDocument, private val demo: Boolean) {
        private val pageWidth = 595
        private val pageHeight = 842
        private val margin = 44f
        private val bottom = pageHeight - 56f
        private val right = pageWidth - margin

        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var pageNumber = 0
        private var y = 0f

        private fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            isFakeBoldText = bold
        }

        private val pBody = paint(9.5f, Palette.text)
        private val pBold = paint(9.5f, Palette.ink, true)
        private val pMuted = paint(8.5f, Palette.muted)
        private val pSection = paint(11f, Palette.ink, true)
        private val pCode = paint(10.5f, Palette.ink, true)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.line; strokeWidth = 0.8f; style = Paint.Style.STROKE }

        private fun newPage() {
            closePage()
            pageNumber++
            val p = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            page = p
            canvas = p.canvas.also { it.drawColor(Color.WHITE) }
            y = margin
            if (pageNumber > 1) {
                canvas!!.drawText("AutoPilot Intelligence", margin, y + 8f, pMuted)
                canvas!!.drawLine(margin, y + 16f, right, y + 16f, stroke)
                y += 34f
            }
        }

        private fun closePage() {
            val p = page ?: return
            val c = canvas!!
            c.drawLine(margin, pageHeight - 40f, right, pageHeight - 40f, stroke)
            val note = if (demo) "DEMO data - simulated, not from a real vehicle" else "Generated offline by AutoPilot Intelligence"
            c.drawText(note, margin, pageHeight - 24f, pMuted)
            val label = "Page $pageNumber"
            c.drawText(label, right - pMuted.measureText(label), pageHeight - 24f, pMuted)
            document.finishPage(p)
            page = null
            canvas = null
        }

        fun finish() = closePage()

        /** Starts a new page if [needed] points do not fit on the current one. */
        private fun ensure(needed: Float) {
            if (page == null) newPage()
            if (y + needed > bottom) newPage()
        }

        fun cover(title: String, subtitle: String, reportId: String) {
            newPage()
            val c = canvas!!
            fill.color = Palette.ink
            c.drawRect(0f, 0f, pageWidth.toFloat(), 120f, fill)
            fill.color = Palette.brand
            c.drawRect(margin, 36f, margin + 28f, 40f, fill)
            c.drawText("AUTOPILOT INTELLIGENCE", margin, 60f, paint(9f, Color.rgb(148, 163, 184), true))
            c.drawText(title, margin, 88f, paint(24f, Color.WHITE, true))
            c.drawText(subtitle, margin, 106f, paint(10f, Color.rgb(203, 213, 225)))
            val idWidth = pMuted.measureText(reportId)
            c.drawText(reportId, right - idWidth, 60f, paint(9f, Color.rgb(148, 163, 184)))
            if (demo) {
                val tag = "DEMO DATA"
                val w = paint(8.5f, Color.WHITE, true).measureText(tag) + 16f
                fill.color = Palette.amber
                c.drawRoundRect(RectF(right - w, 74f, right, 92f), 9f, 9f, fill)
                c.drawText(tag, right - w + 8f, 86f, paint(8.5f, Color.WHITE, true))
            }
            y = 144f
        }

        fun statRow(items: List<Pair<String, String>>, highlight: Int) {
            ensure(64f)
            val c = canvas!!
            val gap = 10f
            val w = (right - margin - gap * (items.size - 1)) / items.size
            items.forEachIndexed { i, (label, value) ->
                val x = margin + i * (w + gap)
                fill.color = Palette.surface
                c.drawRoundRect(RectF(x, y, x + w, y + 54f), 8f, 8f, fill)
                c.drawRoundRect(RectF(x, y, x + w, y + 54f), 8f, 8f, stroke)
                val numColor = if (i == 0) highlight else if (value != "0") Palette.amber else Palette.green
                c.drawText(value, x + 12f, y + 30f, paint(20f, numColor, true))
                c.drawText(label.uppercase(), x + 12f, y + 45f, paint(7.5f, Palette.muted, true))
            }
            y += 70f
        }

        fun section(text: String) {
            ensure(44f)
            y += 14f
            val c = canvas!!
            fill.color = Palette.brand
            c.drawRect(margin, y - 9f, margin + 3f, y + 4f, fill)
            c.drawText(text.uppercase(), margin + 10f, y + 3f, pSection)
            y += 12f
            c.drawLine(margin, y, right, y, stroke)
            y += 14f
        }

        fun subHeader(text: String) {
            ensure(24f)
            canvas!!.drawText(text, margin, y + 8f, pBold)
            y += 18f
        }

        fun kv(key: String, value: String) {
            val labelWidth = 120f
            val lines = wrap(value, right - margin - labelWidth, pBody)
            ensure(lines.size * 13f + 4f)
            val c = canvas!!
            c.drawText(key, margin, y + 8f, pMuted)
            lines.forEachIndexed { i, line -> c.drawText(line, margin + labelWidth, y + 8f + i * 13f, pBody) }
            y += lines.size * 13f + 4f
        }

        fun body(text: String) {
            val lines = wrap(text, right - margin, pBody)
            lines.forEach { line ->
                ensure(14f)
                canvas!!.drawText(line, margin, y + 9f, pBody)
                y += 13f
            }
            y += 4f
        }

        fun bullet(text: String) {
            val lines = wrap(text, right - margin - 12f, pBody)
            ensure(lines.size * 13f + 2f)
            val c = canvas!!
            fill.color = Palette.brand
            c.drawCircle(margin + 3f, y + 6f, 1.8f, fill)
            lines.forEachIndexed { i, line -> c.drawText(line, margin + 12f, y + 9f + i * 13f, pBody) }
            y += lines.size * 13f + 2f
        }

        fun statusLine(label: String, state: String, kind: MonitorState) {
            ensure(16f)
            val c = canvas!!
            val color = when (kind) {
                MonitorState.COMPLETE -> Palette.green
                MonitorState.INCOMPLETE -> Palette.amber
                MonitorState.UNSUPPORTED -> Palette.muted
            }
            fill.color = color
            c.drawCircle(margin + 3f, y + 6f, 3f, fill)
            c.drawText(label, margin + 14f, y + 9f, pBody)
            c.drawText(state, margin + 200f, y + 9f, paint(9.5f, color, true))
            y += 15f
        }

        fun codeBlock(code: String, title: String, detail: String?) {
            val titleLines = wrap(title, right - margin - 70f, pBold)
            val detailLines = detail?.let { wrap(it, right - margin - 70f, pBody) } ?: emptyList()
            val height = 10f + titleLines.size * 13f + detailLines.size * 12.5f + 8f
            ensure(height + 6f)
            val c = canvas!!
            fill.color = Palette.surface
            c.drawRoundRect(RectF(margin, y, right, y + height), 6f, 6f, fill)
            c.drawText(code, margin + 10f, y + 17f, paint(10.5f, Palette.red, true))
            titleLines.forEachIndexed { i, line -> c.drawText(line, margin + 70f, y + 17f + i * 13f, pBold) }
            detailLines.forEachIndexed { i, line ->
                c.drawText(line, margin + 70f, y + 17f + titleLines.size * 13f + i * 12.5f - 1f, pBody)
            }
            y += height + 6f
        }

        private fun wrap(text: String, maxWidth: Float, p: Paint): List<String> {
            val out = mutableListOf<String>()
            text.split('\n').forEach { paragraph ->
                var line = StringBuilder()
                for (word in paragraph.split(' ')) {
                    val candidate = if (line.isEmpty()) word else "$line $word"
                    if (p.measureText(candidate) <= maxWidth || line.isEmpty()) {
                        line = StringBuilder(candidate)
                    } else {
                        out += line.toString()
                        line = StringBuilder(word)
                    }
                }
                out += line.toString()
            }
            return out
        }
    }
}
