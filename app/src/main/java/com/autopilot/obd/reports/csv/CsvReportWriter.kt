package com.autopilot.obd.reports.csv

import android.content.Context
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.reports.ReportFile
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CSV export.
 *
 * Two modes:
 *  1. Live buffer export (no database needed) — every sample in the rolling buffer within a range.
 *  2. Stored telemetry export — batched Room samples for a vehicle and time range.
 *
 * The header is stable so the file can be opened in Excel or parsed by a script.
 */
class CsvReportWriter(
    private val context: Context,
    private val vehicleRepository: VehicleRepository,
    private val telemetryRepository: TelemetryRepository,
) {
    private val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val fileFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    /**
     * @param fromMs inclusive start. Defaults to the last 5 minutes.
     */
    suspend fun exportLive(
        readings: Map<Int, List<Pair<Long, Double>>>,
        vehicleName: String,
        source: String,
        fromMs: Long = System.currentTimeMillis() - 5 * 60_000,
    ): ReportFile {
        val rows = buildList {
            add(listOf("timestamp", "epoch_ms", "pid", "parameter", "raw_response", "decoded_value", "unit", "status", "data_source"))
            readings.entries.sortedBy { it.key }.forEach { (pid, values) ->
                val definition = PidRegistry.find(pid)
                values.filter { it.first >= fromMs }.forEach { (ts, value) ->
                    add(
                        listOf(
                            timestampFormat.format(Date(ts)),
                            ts.toString(),
                            "%02X".format(pid),
                            definition?.name ?: "PID %02X".format(pid),
                            "",
                            formatNumber(value, definition?.decimals ?: 2),
                            definition?.unit ?: "",
                            "AVAILABLE",
                            source,
                        ),
                    )
                }
            }
        }
        return write("autopilot-live-${fileFormat.format(Date())}.csv", vehicleName, rows, source)
    }

    /** One recording, one row per sample, metric units. */
    fun exportRecording(
        session: com.autopilot.obd.database.entities.RecordingSessionEntity,
        samples: List<com.autopilot.obd.database.entities.RecordingSampleEntity>,
    ): ReportFile {
        val rows = buildList {
            add(listOf("timestamp", "epoch_ms", "elapsed_s", "pid", "parameter", "decoded_value", "unit", "data_source"))
            samples.forEach { s ->
                val definition = PidRegistry.find(s.pid)
                add(
                    listOf(
                        timestampFormat.format(Date(s.timestampMs)),
                        s.timestampMs.toString(),
                        "%.3f".format(Locale.US, (s.timestampMs - session.startedAtMs) / 1000.0),
                        "%02X".format(s.pid),
                        definition?.name ?: "PID %02X".format(s.pid),
                        formatNumber(s.value, definition?.decimals ?: 2),
                        definition?.unit ?: "",
                        session.source,
                    ),
                )
            }
        }
        return write("autopilot-recording-${session.id}-${fileFormat.format(Date(session.startedAtMs))}.csv", session.vehicleName, rows, session.source)
    }

    /** Exports stored samples for a vehicle between [fromMs] and [toMs]. */
    suspend fun exportStored(vehicleId: Long, fromMs: Long, toMs: Long): ReportFile {
        val vehicle = vehicleRepository.findVehicle(vehicleId)
        val samples = telemetryRepository.samplesInRange(vehicleId, fromMs, toMs)
        val rows = buildList {
            add(listOf("timestamp", "epoch_ms", "pid", "parameter", "raw_response", "decoded_value", "unit", "status", "data_source"))
            samples.forEach { sample ->
                val definition = PidRegistry.find(sample.pid)
                add(
                    listOf(
                        timestampFormat.format(Date(sample.timestampMs)),
                        sample.timestampMs.toString(),
                        "%02X".format(sample.pid),
                        definition?.name ?: "PID %02X".format(sample.pid),
                        "",
                        formatNumber(sample.value, definition?.decimals ?: 2),
                        sample.unit,
                        sample.status,
                        sample.source,
                    ),
                )
            }
        }
        return write("autopilot-${fileFormat.format(Date())}.csv", vehicle?.name ?: "Vehicle", rows)
    }

    /** Current snapshot export: one row per parameter, useful for a quick share. */
    fun exportSnapshot(readings: Collection<SensorReading>, vehicleName: String): ReportFile {
        val rows = buildList {
            add(listOf("timestamp", "pid", "parameter", "raw_response", "decoded_value", "unit", "status", "data_source"))
            readings.sortedBy { it.pid }.forEach { reading ->
                rows@ run {
                    add(
                        listOf(
                            timestampFormat.format(Date(reading.timestampMs)),
                            "%02X".format(reading.pid),
                            reading.name,
                            reading.raw,
                            reading.value?.let { formatNumber(it, reading.decimals) } ?: "",
                            reading.unit,
                            reading.status.name,
                            reading.source.name,
                        ),
                    )
                }
            }
        }
        return write(
            "autopilot-snapshot-${fileFormat.format(Date())}.csv",
            vehicleName,
            rows,
            source = readings.firstOrNull { it.value != null }?.source?.name,
        )
    }

    /**
     * Writes one CSV file.
     *
     * A UTF-8 BOM is emitted first because Excel on Windows otherwise opens the file as ANSI and
     * renders `°` and `·` as mojibake. The three `#` preamble lines are metadata; `#` is the comment
     * prefix understood by pandas/R, and the real header follows immediately after them.
     */
    private fun write(name: String, vehicleName: String, rows: List<List<String>>, source: String? = null): ReportFile {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, name)
        file.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write("\uFEFF")
            writer.appendLine("# AutoPilot Intelligence telemetry export")
            writer.appendLine("# vehicle=$vehicleName")
            if (source != null) writer.appendLine("# data_source=$source")
            writer.appendLine("# generated=${timestampFormat.format(Date())}")
            rows.forEach { row ->
                writer.appendLine(row.joinToString(",") { escape(it) })
            }
        }
        return ReportFile(file = file, mimeType = "text/csv", displayName = name)
    }

    private fun formatNumber(value: Double, decimals: Int): String = "%.${decimals}f".format(Locale.US, value)

    private fun escape(field: String): String {
        val needsQuotes = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        val escaped = field.replace("\"", "\"\"")
        return if (needsQuotes) "\"$escaped\"" else escaped
    }
}
