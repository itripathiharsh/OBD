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
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.database.entities.milState
import com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService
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
        freezeFrame: FreezeFrameService.Frame?,
        imperial: Boolean = false,
    ): ReportFile {
        val document = PdfDocument()
        val layout = Layout(document, scan.isDemo)
        val frame = freezeFrame
        val diesel = FuelKind.parse(vehicle?.fuelType).takeIf { it != FuelKind.UNKNOWN }?.let { it == FuelKind.DIESEL }
        val isClear = scan.source == "CLEAR_EVENT"

        layout.cover(
            title = if (isClear) "Code clear record" else "Diagnostic report",
            subtitle = "${vehicle?.name ?: "Vehicle"}  ·  ${dateFormat.format(Date(scan.timestampMs))}",
            reportId = "Scan #$scanId",
        )

        if (!isClear) {
            layout.statRow(
                statItems(scan),
                highlight = when (scan.milState()) { true -> Palette.red; false -> Palette.green; null -> Palette.muted },
            )
        }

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
        layout.kv("Data source", if (scan.isDemo) "DEMO - simulated values, not a real vehicle" else if (isClear) "Code clear by the user" else "Live vehicle")

        layout.section("Diagnostic trouble codes")
        readWarnings(scan).forEach { layout.body(it) }
        if (codes.isEmpty()) {
            layout.body(noCodesText(scan))
        } else {
            val order = listOf("STORED", "PENDING", "PERMANENT", "CLEARED")
            codes.groupBy { it.kind }
                .toSortedMap(compareBy { order.indexOf(it).let { i -> if (i < 0) order.size else i } })
                .forEach { (kind, group) ->
                    layout.subHeader("${kind.lowercase().replaceFirstChar { it.uppercase() }} (${group.size})")
                    group.forEach { code ->
                        val info = GenericDtcLibrary.lookup(code.code)
                        val verdict = com.autopilot.obd.diagnostics.dtc.DtcInterpreter.explain(code.code, code.description, frame, diesel)
                        layout.codeBlock(
                            code = code.code,
                            title = info?.summary ?: code.description ?: verdict.title,
                            detail = buildString {
                                append("Urgency: ${verdict.urgency.label}. ${verdict.urgencyReason} ")
                                append("Check first (generic reference, not a diagnosis): " + verdict.likelyParts.joinToString("; ") + ".")
                                verdict.context?.let { append(" $it") }
                                if (verdict.manufacturerSpecific) append(" Manufacturer-specific code: the generic OBD standard does not define it.")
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

        if (frame != null) {
            layout.section("Freeze frame")
            layout.body("What the sensors read at the moment the car stored the fault.")
            frame.dtc?.let { layout.bullet("Triggering code: $it") }
            frame.values.forEach { v -> layout.bullet("${PidRegistry.find(v.pid)?.name ?: v.name}: " + (v.value?.let { com.autopilot.obd.reports.ReportUnits.pid(v.pid, it, imperial) } ?: "not reported")) }
        }

        layout.section("Limitations of a generic scan")
        layout.body(
            "This report uses standard OBD-II (SAE J1979 / ISO 15031-5) services only. Manufacturer-specific " +
                "modules, ABS, airbag and body systems are not read; a transmission controller is included only if it " +
                "answers standard requests. Generic code descriptions " +
                "are standard definitions and may not match the manufacturer's own interpretation. " +
                "A stored code indicates a detected condition, not a failed component, and clearing a code " +
                "does not repair the underlying fault.",
        )

        layout.finish()

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "carreadout-diagnostic-${fileFormat.format(Date())}.pdf")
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

    companion object {
        /** A dash means "not read"; it must never look like a zero. */
        internal fun statItems(scan: DiagnosticScanEntity): List<Pair<String, String>> {
            fun count(n: Int, read: String) = if (n == 0 && read != "OK") "-" else n.toString()
            return listOf(
                "MIL" to when (scan.milState()) { true -> "ON"; false -> "OFF"; null -> "?" },
                "Stored" to count(scan.storedCount, scan.storedRead),
                "Pending" to count(scan.pendingCount, scan.pendingRead),
                "Permanent" to count(scan.permanentCount, scan.permanentRead),
            )
        }

        internal fun readWarnings(scan: DiagnosticScanEntity): List<String> = listOfNotNull(
            "Stored codes could not be fully read. This report cannot show that the car is free of faults.".takeIf { scan.storedRead != "OK" },
            "Pending codes could not be read.".takeIf { scan.pendingRead in setOf("FAILED", "PARTIAL") },
            "Permanent codes could not be read.".takeIf { scan.permanentRead in setOf("FAILED", "PARTIAL") },
            "This car does not offer pending codes.".takeIf { scan.pendingRead == "UNSUPPORTED" },
            "This car does not offer permanent codes.".takeIf { scan.permanentRead == "UNSUPPORTED" },
            "The car did not report the check-engine light.".takeIf { scan.milState() == null },
        )

        internal fun noCodesText(scan: DiagnosticScanEntity): String = when {
            scan.source == "CLEAR_EVENT" -> "No codes were listed when the clear was sent."
            scan.storedRead != "OK" -> "No codes are listed because they could not be read. This is not a clean result."
            scan.pendingRead == "OK" && scan.permanentRead == "OK" -> "The ECU reported no stored, pending or permanent codes at scan time."
            else -> "The ECU reported no codes in the lists that were read."
        }
    }

    internal object Palette {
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

    internal class Layout(private val document: PdfDocument, private val demo: Boolean, private val footer: String? = null) {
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
                canvas!!.drawText("CarReadout", margin, y + 8f, pMuted)
                canvas!!.drawLine(margin, y + 16f, right, y + 16f, stroke)
                y += 34f
            }
        }

        private fun closePage() {
            val p = page ?: return
            val c = canvas!!
            c.drawLine(margin, pageHeight - 40f, right, pageHeight - 40f, stroke)
            val note = if (demo) "DEMO data - simulated, not from a real vehicle" else footer ?: "Generated offline by CarReadout"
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
            c.drawText("CARREADOUT", margin, 60f, paint(9f, Color.rgb(148, 163, 184), true))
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
                val numColor = if (i == 0) highlight else if (value == "-") Palette.muted else if (value != "0") Palette.amber else Palette.green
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

        /** One inspection line: coloured dot, title, result, and the explanation under it. */
        fun checkLine(title: String, status: String, color: Int, detail: String) {
            val lines = if (detail.isBlank()) emptyList() else wrap(detail, right - margin - 14f, pMuted)
            ensure(16f + lines.size * 11.5f)
            val c = canvas!!
            fill.color = color
            c.drawCircle(margin + 3f, y + 6f, 3f, fill)
            c.drawText(title, margin + 14f, y + 9f, pBold)
            val p = paint(9f, color, true)
            c.drawText(status, right - p.measureText(status), y + 9f, p)
            y += 14f
            lines.forEach { c.drawText(it, margin + 14f, y + 7f, pMuted); y += 11.5f }
            y += 5f
        }

        fun headline(text: String, color: Int) {
            ensure(30f)
            canvas!!.drawText(text, margin, y + 14f, paint(17f, color, true))
            y += 26f
        }

        /** Photos in rows, each with a caption. */
        fun photos(items: List<Pair<String, java.io.File>>, perRow: Int = 3) {
            val gap = 10f
            val w = (right - margin - (perRow - 1) * gap) / perRow
            val h = w * 0.75f
            items.chunked(perRow).forEach { row ->
                ensure(h + 22f)
                val c = canvas!!
                row.forEachIndexed { i, (caption, file) ->
                    val bmp = android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return@forEachIndexed
                    val x = margin + i * (w + gap)
                    val scale = minOf(w / bmp.width, h / bmp.height)
                    val dw = bmp.width * scale
                    val dh = bmp.height * scale
                    c.drawBitmap(bmp, null, RectF(x + (w - dw) / 2, y + (h - dh) / 2, x + (w + dw) / 2, y + (h + dh) / 2), null)
                    c.drawText(wrap(caption, w, pMuted).first(), x, y + h + 12f, pMuted)
                }
                y += h + 22f
            }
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
