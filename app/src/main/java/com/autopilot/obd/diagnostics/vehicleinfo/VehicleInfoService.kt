package com.autopilot.obd.diagnostics.vehicleinfo

import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.obd.elm327.ElmResponse
import com.autopilot.obd.obd.protocols.IsoTpAssembler
import com.autopilot.obd.telemetry.decoding.PidBitmapDecoder
import kotlinx.coroutines.CancellationException

data class EcuInfo(val address: String, val role: String, val supportedPids: Int)

/** In-use monitor performance: how often a monitor completed vs how often conditions allowed it. */
data class MonitorRatio(val name: String, val completions: Int, val conditions: Int) {
    val ratio: Double? get() = if (conditions > 0) completions.toDouble() / conditions else null
}

data class VehicleInfoReport(
    val vin: String?,
    val calibrationIds: List<String>,
    val cvns: List<String>,
    val ecuName: String?,
    val ecus: List<EcuInfo>,
    val ignitionCycles: Int?,
    val obdConditionCount: Int?,
    val monitorRatios: List<MonitorRatio>,
    val supportedInfoTypes: Set<Int>,
    val readAtMs: Long,
)

/**
 * Service 09 vehicle information plus a bus survey of which ECUs answer OBD requests.
 * Every field is optional: many vehicles implement only the VIN.
 */
class VehicleInfoService(private val client: Elm327Client) {

    suspend fun read(isCan: Boolean, knownVin: String?, ecus: List<EcuInfo>): VehicleInfoReport {
        val supported = supportedInfoTypes()
        fun has(pid: Int) = supported.isEmpty() || pid in supported
        val vin = knownVin ?: if (has(0x02)) ascii(query(0x02), isCan)?.filter { it.isLetterOrDigit() }?.takeIf { it.length >= 11 }?.take(17) else null
        val cal = if (has(0x04)) query(0x04)?.let { chunks(it, isCan, 16).map { c -> c.toAscii() }.filter { s -> s.length > 2 } } ?: emptyList() else emptyList()
        val cvn = if (has(0x06)) query(0x06)?.let { chunks(it, isCan, 4).map { c -> c.joinToString("") { b -> "%02X".format(b) } } } ?: emptyList() else emptyList()
        val name = if (has(0x0A)) ascii(query(0x0A), isCan)?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.length > 2 } else null
        var ratios = emptyList<MonitorRatio>()
        var ign: Int? = null
        var cond: Int? = null
        val iptPid = when {
            0x08 in supported -> 0x08
            0x0B in supported -> 0x0B
            else -> null
        }
        if (iptPid != null) {
            query(iptPid)?.let { payload ->
                val data = if (isCan) payload.drop(3) else payload.drop(2)
                val words = data.chunked(2).filter { it.size == 2 }.map { (it[0] shl 8) or it[1] }
                if (words.size >= 2) {
                    cond = words[0]
                    ign = words[1]
                    val names = if (iptPid == 0x08) SPARK_IPT else COMPRESSION_IPT
                    ratios = names.mapIndexedNotNull { index, n ->
                        val comp = words.getOrNull(2 + index * 2) ?: return@mapIndexedNotNull null
                        val cnd = words.getOrNull(3 + index * 2) ?: return@mapIndexedNotNull null
                        MonitorRatio(n, comp, cnd)
                    }.filter { it.conditions > 0 || it.completions > 0 }
                }
            }
        }
        return VehicleInfoReport(vin, cal, cvn, name, ecus, ign, cond, ratios, supported, System.currentTimeMillis())
    }

    /**
     * Sends 0100 with headers on and lists every responder. Must run while nothing else uses the
     * adapter, because headers change the shape of every reply.
     */
    suspend fun surveyEcus(): List<EcuInfo> {
        return try {
            client.setHeaders(true)
            val response = client.send("0100", 5_000)
            val frames = (response as? ElmResponse.Data)?.frames ?: return emptyList()
            frames.groupBy { it.header ?: "?" }.mapNotNull { (header, group) ->
                val payload = IsoTpAssembler.assemble(group.map { IsoTpAssembler.Frame(it.bytes, it.raw, it.header) })
                if (payload.size < 6 || payload[0] != 0x41) return@mapNotNull null
                val count = PidBitmapDecoder.decode(0x00, payload.copyOfRange(2, 6)).count { it % 0x20 != 0 }
                EcuInfo(header, role(header), count)
            }.sortedBy { it.address }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DiagnosticLog.w("EcuSurvey", "ECU survey failed: ${t.message}")
            emptyList()
        } finally {
            runCatching { client.setHeaders(false) }
        }
    }

    private suspend fun supportedInfoTypes(): Set<Int> = try {
        val payload = client.queryPayload("0900", expectedService = 0x09, expectedPid = 0x00, timeoutMs = 4_000)
        val bytes = payload.drop(2).takeLast(4).toIntArray()
        if (bytes.size == 4) PidBitmapDecoder.decode(0x00, bytes) else emptySet()
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        emptySet()
    }

    private suspend fun query(pid: Int): IntArray? = try {
        client.queryPayload("09%02X".format(pid), expectedService = 0x09, expectedPid = pid, timeoutMs = 6_000)
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        DiagnosticLog.i("Mode09", "Info type %02X unavailable: %s".format(pid, t.message))
        null
    }

    /** CAN replies carry a data-item count byte after the PID; older protocols do not. */
    private fun chunks(payload: IntArray, isCan: Boolean, size: Int): List<List<Int>> =
        (if (isCan) payload.drop(3) else payload.drop(2)).chunked(size).filter { it.size == size }

    private fun ascii(payload: IntArray?, isCan: Boolean): String? =
        payload?.let { (if (isCan) it.drop(3) else it.drop(2)).toAscii() }

    private fun List<Int>.toAscii(): String =
        filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim()

    companion object {
        private val SPARK_IPT = listOf("Catalyst B1", "Catalyst B2", "O2 sensor B1", "O2 sensor B2", "EGR / VVT", "Secondary air", "EVAP", "Rear O2 B1", "Rear O2 B2")
        internal val COMPRESSION_IPT = listOf("NMHC catalyst", "NOx catalyst", "NOx adsorber", "PM filter", "Exhaust gas sensor", "EGR / VVT", "Boost pressure", "Fuel system")

        fun role(header: String): String = when (header.uppercase()) {
            "7E8", "18DAF110" -> "Engine control (ECM)"
            "7E9", "18DAF118", "18DAF11D" -> "Transmission (TCM)"
            "7EA" -> "Hybrid / secondary module"
            "7EB", "7EC", "7ED", "7EE", "7EF" -> "Emissions-related module"
            else -> if (header.length == 8) "Module ${header.takeLast(2)}" else "Module $header"
        }
    }
}
