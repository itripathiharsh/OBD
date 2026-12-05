package com.autopilot.obd.diagnostics.dtc

import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.diagnostics.readiness.ReadinessDecoder
import com.autopilot.obd.obd.elm327.Elm327Client
import kotlinx.coroutines.CancellationException

data class DtcScan(
    val stored: List<DiagnosticCode>,
    val pending: List<DiagnosticCode>,
    val permanent: List<DiagnosticCode>,
    val milOn: Boolean,
    val dtcCountFromStatus: Int?,
    val scanTimeMs: Long,
    val notes: List<String>,
)

/**
 * Reads diagnostic trouble codes for services 03, 07 and 0A.
 *
 * Important distinction: a "successful" adapter reply is not the same as a valid ECU reply. We
 * require the response service byte (0x43/0x47/0x4A) before treating a payload as data, and we
 * report "no codes" separately from "could not read".
 */
class DtcService(private val client: Elm327Client) {

    suspend fun scan(): DtcScan {
        val started = System.currentTimeMillis()
        val notes = mutableListOf<String>()

        val stored = readService(service = 0x03, notes = notes)
        val pending = readService(service = 0x07, notes = notes)
        val permanent = readService(service = 0x0A, notes = notes)
        val status = readMonitorStatus()

        return DtcScan(
            stored = stored,
            pending = pending,
            permanent = permanent,
            milOn = status?.milOn ?: false,
            dtcCountFromStatus = status?.dtcCount,
            scanTimeMs = System.currentTimeMillis() - started,
            notes = notes,
        )
    }

    private suspend fun readService(service: Int, notes: MutableList<String>): List<DiagnosticCode> {
        val command = "%02X".format(service)
        return try {
            val payload = client.queryPayload(command, expectedService = service, timeoutMs = 6_000)
            DtcParser.parse(service, payload)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            when (val error = (t as? ObdException)?.error ?: ObdError.Transport(t.message ?: "unknown")) {
                is ObdError.NoData -> notes += "Service $command is not supported by this vehicle."
                is ObdError.UnsupportedCommand -> notes += "Service $command rejected by the adapter."
                else -> notes += "Could not read service $command: ${error.userMessage}"
            }
            emptyList()
        }
    }

    /** Mode 01 PID 01: MIL state, DTC count and readiness bitmaps. */
    suspend fun readMonitorStatus(): MonitorStatus? {
        return try {
            val payload = client.queryPid(0x01, timeoutMs = 4_000)
            if (payload.size < 4) return null
            val a = payload[0]
            MonitorStatus(
                milOn = (a and 0x80) != 0,
                dtcCount = a and 0x7F,
                readiness = ReadinessDecoder.decode(payload),
                rawBytes = payload.copyOfRange(0, minOf(4, payload.size)),
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Service 04: clear stored codes and reset readiness.
     *
     * This is only called after the UI has shown the DTC list and received explicit confirmation.
     * We never retry a clear automatically: a partial clear leaves monitors in an unknown state.
     */
    suspend fun clearCodes(): ClearResult {
        return try {
            val response = client.send("04", 8_000)
            val ok = when (response) {
                is com.autopilot.obd.obd.elm327.ElmResponse.Data -> true
                else -> false
            }
            if (!ok) {
                return ClearResult(success = false, message = "The ECU did not acknowledge the clear request.")
            }
            ClearResult(success = true, message = "Clear request accepted by the ECU.")
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            ClearResult(success = false, message = "Clear failed: ${t.message ?: "unknown error"}")
        }
    }

    data class ClearResult(val success: Boolean, val message: String)
}

data class MonitorStatus(
    val milOn: Boolean,
    val dtcCount: Int,
    val readiness: Readiness,
    val rawBytes: IntArray,
) {
    override fun equals(other: Any?): Boolean =
        other is MonitorStatus && milOn == other.milOn && dtcCount == other.dtcCount &&
            rawBytes.contentEquals(other.rawBytes)

    override fun hashCode(): Int = 31 * (31 * milOn.hashCode() + dtcCount) + rawBytes.contentHashCode()
}
