package com.autopilot.obd.diagnostics.dtc

import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.diagnostics.readiness.ReadinessDecoder
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.obd.elm327.ElmResponse
import com.autopilot.obd.obd.protocols.IsoTpAssembler
import kotlinx.coroutines.CancellationException

/** Whether a code list was really read. An empty list only means "no codes" when this is [OK]. */
enum class CodeRead(val label: String) {
    OK("Read"),
    UNSUPPORTED("Not offered by this car"),
    PARTIAL("Partly read"),
    FAILED("Could not read"),
}

data class DtcScan(
    val stored: List<DiagnosticCode>,
    val pending: List<DiagnosticCode>,
    val permanent: List<DiagnosticCode>,
    /** Check-engine lamp as commanded by the ECU; null when the ECU did not say. */
    val milOn: Boolean?,
    val dtcCountFromStatus: Int?,
    val scanTimeMs: Long,
    val notes: List<String>,
    val storedRead: CodeRead = CodeRead.OK,
    val pendingRead: CodeRead = CodeRead.OK,
    val permanentRead: CodeRead = CodeRead.OK,
) {
    val codeCount: Int get() = stored.size + pending.size + permanent.size

    /** The car gave nothing usable at all: this is a failed scan, not a clean one. */
    val nothingRead: Boolean get() = milOn == null && codeCount == 0 &&
        storedRead != CodeRead.OK && pendingRead != CodeRead.OK && permanentRead != CodeRead.OK

    /** True only when the car positively reported no stored and no pending codes. */
    val confirmedClean: Boolean get() = codeCount == 0 && milOn == false && storedRead == CodeRead.OK &&
        pendingRead in setOf(CodeRead.OK, CodeRead.UNSUPPORTED) && permanentRead in setOf(CodeRead.OK, CodeRead.UNSUPPORTED)
}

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

        val stored = readService(0x03)
        val pending = readService(0x07)
        val permanent = readService(0x0A)
        val status = readMonitorStatus()
        lastStatus = status

        var storedRead = stored.read
        // Older cars may stay silent when no code is stored. Believe that only if the car's own counter says 0.
        if (storedRead == CodeRead.UNSUPPORTED) storedRead = if (status?.dtcCount == 0) CodeRead.OK else CodeRead.FAILED
        if (storedRead == CodeRead.OK && status != null && status.dtcCount > stored.codes.size) {
            storedRead = CodeRead.PARTIAL
            notes += "The car counts ${status.dtcCount} stored code(s) but ${stored.codes.size} could be read. Scan again."
        } else if (storedRead == CodeRead.PARTIAL) {
            notes += "The stored-code list arrived incomplete. Scan again."
        } else if (storedRead == CodeRead.FAILED) {
            notes += "Stored codes could not be read: ${stored.reason ?: "the car did not answer"}"
        }
        when (pending.read) {
            CodeRead.UNSUPPORTED -> notes += "This car does not offer pending codes."
            CodeRead.OK -> Unit
            else -> notes += "Pending codes could not be read${pending.reason?.let { ": $it" } ?: "."}"
        }
        when (permanent.read) {
            CodeRead.UNSUPPORTED -> notes += "This car does not offer permanent codes."
            CodeRead.OK -> Unit
            else -> notes += "Permanent codes could not be read${permanent.reason?.let { ": $it" } ?: "."}"
        }
        if (status == null) notes += "The check-engine lamp state could not be read."

        return DtcScan(
            stored = stored.codes.distinctBy { it.code },
            pending = pending.codes.distinctBy { it.code },
            permanent = permanent.codes.distinctBy { it.code },
            milOn = status?.milOn,
            dtcCountFromStatus = status?.dtcCount,
            scanTimeMs = System.currentTimeMillis() - started,
            notes = notes,
            storedRead = storedRead,
            pendingRead = pending.read,
            permanentRead = permanent.read,
        )
    }

    /** Monitor status from the last [scan], so callers need not ask the car twice. */
    var lastStatus: MonitorStatus? = null
        private set

    private data class ServiceRead(val codes: List<DiagnosticCode>, val read: CodeRead, val reason: String? = null)

    private suspend fun readService(service: Int): ServiceRead {
        val command = "%02X".format(service)
        return try {
            // Every module's answer is decoded on its own, then the lists are combined.
            val parts = client.queryMessages(command, expectedService = service, timeoutMs = 6_000)
                .map { DtcParser.parseMessage(service, it, client.isCan) }
            ServiceRead(parts.flatMap { it.codes }, if (parts.all { it.complete }) CodeRead.OK else CodeRead.PARTIAL)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val error = (t as? ObdException)?.error ?: ObdError.Transport(t.message ?: "unknown")
            ServiceRead(emptyList(), if (error.isMissingCapability) CodeRead.UNSUPPORTED else CodeRead.FAILED, error.userMessage)
        }
    }

    /** Mode 01 PID 01: MIL state, DTC count and readiness bitmaps. */
    suspend fun readMonitorStatus(): MonitorStatus? {
        return try {
            // Asked without the "one reply only" suffix: the lamp may be requested by the gearbox module.
            val replies = client.queryMessages("0101", expectedService = 0x01, expectedPid = 0x01, timeoutMs = 4_000)
                .map { it.drop(2).take(4).toIntArray() }.filter { it.size == 4 }
            if (replies.isEmpty()) return null
            MonitorStatus(
                milOn = replies.any { (it[0] and 0x80) != 0 },
                dtcCount = replies.sumOf { it[0] and 0x7F },
                readiness = ReadinessDecoder.merge(replies.map { ReadinessDecoder.decode(it) }),
                rawBytes = replies.first(),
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
            // Only a 44 reply is an acknowledgement. 7F 04 xx is a refusal.
            val response = client.send("04", 8_000)
            val replies = (response as? ElmResponse.Data)?.frames.orEmpty()
                .let { f -> IsoTpAssembler.messages(f.map { IsoTpAssembler.Frame(it.bytes, it.raw, it.header) }) }
            val refusal = replies.filter { it[0] == 0x7F && it.getOrNull(1) == 0x04 }.mapNotNull { it.getOrNull(2) }
            val refused = refusal.firstOrNull { it != 0x78 }
            when {
                replies.any { it[0] == 0x44 } -> ClearResult(
                    true,
                    "Clear request accepted by the ECU." + if (refused != null) " Another module refused it, so some codes may remain." else "",
                )
                refused != null -> ClearResult(false, clearRefusal(refused))
                0x78 in refusal -> ClearResult(false, "The ECU asked for more time and never confirmed the clear. Scan again to see what is stored.")
                else -> ClearResult(false, "The ECU did not acknowledge the clear request.")
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            ClearResult(success = false, message = "Clear failed: ${t.message ?: "unknown error"}")
        }
    }

    private fun clearRefusal(nrc: Int): String = when (nrc) {
        0x22 -> "The ECU refused to clear the codes: conditions are not right. Switch the engine off, leave the ignition on and try again."
        0x11, 0x12 -> "The ECU refused: it does not support clearing codes this way."
        0x21 -> "The ECU was busy and did not clear the codes. Try again in a moment."
        0x33 -> "The ECU refused: this car needs a workshop tool to clear codes."
        else -> "The ECU refused to clear the codes (reason %02X).".format(nrc)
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
