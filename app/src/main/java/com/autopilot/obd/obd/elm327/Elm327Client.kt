package com.autopilot.obd.obd.elm327

import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ObdProtocol
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.obd.commands.CommandQueue
import com.autopilot.obd.obd.protocols.IsoTpAssembler
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Result of the ELM327 initialisation sequence.
 *
 * [warnings] lists anything the clone got wrong (e.g. it rejected ATH0). The connection screen shows
 * these so users understand why data might look different on their adapter.
 */
data class InitialisationResult(
    val adapterInfo: AdapterInfo,
    val protocol: ObdProtocol?,
    val protocolDescription: String?,
    val adapterVoltage: Double?,
    val warnings: List<String>,
    val initialisationTimeMs: Long,
) {
    val isUsable: Boolean get() = protocol != null || warnings.none { it.startsWith("FATAL") }
}

/**
 * ELM327 command client.
 *
 * Responsibilities:
 *  - run the init sequence (ATZ, ATE0, ATL0, ATS0, ATH0, ATSP0),
 *  - detect protocol via ATDP/ATDPN,
 *  - expose typed `query` for OBD services with multi-frame assembly,
 *  - classify every failure as an [ObdError] instead of raw strings.
 *
 * All traffic goes through [CommandQueue] so only one command is in flight at a time.
 */
class Elm327Client(
    private val adapter: ObdAdapter,
    val queue: CommandQueue = CommandQueue(),
) {
    private val tag = "ELM327"

    @Volatile
    private var echoEnabled = false

    /** Send a raw AT/PID command and return the adapter's raw text (used for init + adapter info). */
    suspend fun sendRaw(command: String, timeoutMs: Long = queue.currentTimeoutMs): String =
        queue.execute(command, timeoutMs) {
            DiagnosticLog.raw('>', command)
            val response = adapter.sendCommand(command)
            DiagnosticLog.raw('<', response.ifBlank { "<empty>" })
            response
        }

    /** Sends a command and parses the response into a typed [ElmResponse]. */
    suspend fun send(command: String, timeoutMs: Long = queue.currentTimeoutMs): ElmResponse {
        return try {
            val raw = sendRaw(command, timeoutMs)
            ElmResponseParser.parse(raw, echoOf = if (echoEnabled) command else null)
        } catch (t: Throwable) {
            if (!isTimeout(t)) throw t
            ElmResponse.NoReply
        }
    }

    /**
     * No answer in time, whichever layer noticed first. A cancelled caller also looks like a timeout
     * when an outer limit expires, so that case is passed on as the cancellation it is.
     */
    private suspend fun isTimeout(t: Throwable): Boolean {
        if (t is TimeoutCancellationException) currentCoroutineContext().ensureActive()
        return t is TimeoutCancellationException || (t as? ObdException)?.error is ObdError.Timeout
    }

    /**
     * Sends an OBD request (e.g. "010C") and returns the assembled payload bytes.
     *
     * Validation: the response must begin with the expected service+0x40 byte (0x41 for mode 01) and
     * the PID echo for mode 01/02. This prevents a stale conversation from being decoded as the wrong
     * parameter, which is a real risk on clone adapters with delayed replies.
     */
    suspend fun queryPayload(
        command: String,
        expectedService: Int,
        expectedPid: Int? = null,
        timeoutMs: Long = queue.currentTimeoutMs,
    ): IntArray {
        val response = send(command, timeoutMs)
        when (response) {
            is ElmResponse.Data -> {
                val frames = IsoTpAssembler.selectEngineFrames(
                    response.frames.map { IsoTpAssembler.Frame(it.bytes, it.raw, it.header) },
                )
                // One valid message is enough. Older non-CAN cars spread a Service 09 text over several
                // lines that each repeat the service byte, so only those are joined.
                val joinLines = expectedService == 0x09 && isCan != true
                val first = if (joinLines) null else IsoTpAssembler.messages(frames).firstOrNull {
                    it[0] == expectedService + 0x40 && (expectedPid == null || it.getOrNull(1) == expectedPid)
                }
                if (first != null) return first
                val payload = IsoTpAssembler.assemble(frames.filterNot { isPending(it.bytes) }.ifEmpty { frames })
                if (payload.isEmpty()) throw ObdException(ObdError.Validation("Empty response for $command", response.toString()))
                val service = payload[0]
                val expectedResponseService = expectedService + 0x40
                if (service == 0x7F) {
                    // Negative response: 7F <service> <NRC>. 0x12 = subFunctionNotSupported/unsupported.
                    val nrc = payload.getOrElse(2) { 0x00 }
                    throw ObdException(
                        if (nrc == 0x12) ObdError.UnsupportedCommand(command)
                        else ObdError.Protocol("ECU rejected $command (NRC 0x%02X)".format(nrc), response.toString()),
                    )
                }
                if (service != expectedResponseService) {
                    throw ObdException(
                        ObdError.Validation(
                            "Unexpected service byte 0x%02X for $command (expected 0x%02X)".format(service, expectedResponseService),
                            payload.joinToString(" ") { "%02X".format(it) },
                        ),
                    )
                }
                if (expectedPid != null) {
                    val echoedPid = payload.getOrElse(1) { -1 }
                    if (echoedPid != expectedPid) {
                        throw ObdException(
                            ObdError.Validation(
                                "PID echo mismatch for $command: got 0x%02X".format(echoedPid),
                                payload.joinToString(" ") { "%02X".format(it) },
                            ),
                        )
                    }
                }
                return payload
            }
            else -> throw ObdException(failure(response, command))
        }
    }

    /** Unrecognised adapter text is a failed read. It must never be mistaken for "the car has nothing". */
    private fun failure(response: ElmResponse, command: String): ObdError =
        response.toObdError(command) ?: ObdError.Protocol("The adapter sent an unreadable reply to $command.", response.toString())

    /** `7F xx 78`: "request received, answer follows". */
    private fun isPending(bytes: IntArray): Boolean {
        val i = bytes.indexOf(0x7F)
        return i in 0..1 && bytes.getOrNull(i + 2) == 0x78
    }

    /** Protocol seen at the last handshake; null before it. */
    @Volatile var protocol: ObdProtocol? = null
    val isCan: Boolean? get() = protocol?.isCan

    /**
     * Every control unit's answer to one request, one payload each. Throws when nobody gave a valid
     * answer, so "could not read" is never confused with "nothing to report".
     */
    suspend fun queryMessages(
        command: String,
        expectedService: Int,
        expectedPid: Int? = null,
        timeoutMs: Long = queue.currentTimeoutMs,
    ): List<IntArray> {
        val response = send(command, timeoutMs)
        if (response !is ElmResponse.Data) throw ObdException(failure(response, command))
        val all = IsoTpAssembler.messages(response.frames.map { IsoTpAssembler.Frame(it.bytes, it.raw, it.header) })
        val valid = all.filter { it[0] == expectedService + 0x40 && (expectedPid == null || it.getOrNull(1) == expectedPid) }
        if (valid.isNotEmpty()) return valid
        val negative = all.firstOrNull { it[0] == 0x7F }
        throw ObdException(
            when {
                negative == null -> ObdError.Validation("Unexpected reply to $command", response.toString())
                negative.getOrNull(2) in setOf(0x11, 0x12) -> ObdError.UnsupportedCommand(command)
                else -> ObdError.Protocol("ECU rejected $command (NRC 0x%02X)".format(negative.getOrElse(2) { 0 }), response.toString())
            },
        )
    }

    /** Mode 01 query: returns bytes after the "41 <pid>" header. */
    suspend fun queryPid(pid: Int, timeoutMs: Long = queue.currentTimeoutMs): IntArray {
        val base = "01%02X".format(pid)
        // A trailing "1" tells the adapter to stop after one ECU reply instead of waiting out its
        // full timeout. Some clones do not accept it ("?"), so we fall back permanently if they refuse.
        val command = if (responseCountSuffix) base + "1" else base
        val payload = try {
            queryPayload(command, expectedService = 0x01, expectedPid = pid, timeoutMs = timeoutMs)
        } catch (e: ObdException) {
            if (responseCountSuffix && e.error is ObdError.UnsupportedCommand) {
                responseCountSuffix = false
                DiagnosticLog.w(tag, "Adapter rejected the response-count suffix; using plain PID requests")
                queryPayload(base, expectedService = 0x01, expectedPid = pid, timeoutMs = timeoutMs)
            } else {
                throw e
            }
        }
        return payload.copyOfRange(minOf(2, payload.size), payload.size)
    }

    @Volatile
    private var responseCountSuffix = true

    /** Runs the init sequence. Never leaves the adapter in an unknown state: each step is verified. */
    suspend fun initialise(): InitialisationResult {
        val started = System.currentTimeMillis()
        val warnings = mutableListOf<String>()
        answers = 0

        // ATZ: full adapter reset. Some clones reply with a banner only; timing varies.
        try {
            queue.currentTimeoutMs = 5_000
            if (sendRaw("ATZ", 5_000).isNotBlank()) answers++
            delay(600) // clone resets can take up to ~1 s to be ready
        } catch (t: Throwable) {
            if (!isTimeout(t)) throw t
            warnings += "Adapter did not acknowledge ATZ (reset). Continuing carefully."
        }
        queue.currentTimeoutMs = 4_000

        // ATE0: disable command echo so responses do not include what we sent.
        echoEnabled = !expectOk("ATE0", allowNoOk = true)
        if (echoEnabled) warnings += "Adapter kept command echo on (ATE0 unsupported). Responses will be filtered."

        // ATL0: no line feeds after <CR>. Reduces parsing ambiguity.
        if (!expectOk("ATL0", allowNoOk = true)) warnings += "Adapter rejected ATL0 (line feeds)."

        // ATS0: no spaces between hex bytes.
        if (!expectOk("ATS0", allowNoOk = true)) warnings += "Adapter rejected ATS0 (spaces)."

        // ATH0: hide CAN/ISO headers. We re-enable them temporarily when multi-ECU parsing is needed.
        if (!expectOk("ATH0", allowNoOk = true)) warnings += "Adapter rejected ATH0 (headers)."

        // Five commands and not one reply: this is not an ELM327, or it is not listening.
        if (answers == 0) {
            throw ObdException(ObdError.Protocol("Connected, but the device never answered. It may not be an OBD adapter, or another app is using it. Unplug it, plug it in again and retry."))
        }

        // ATSP0: automatic protocol selection. Required before any vehicle request.
        if (send("ATSP0", 6_000) is ElmResponse.Unsupported) {
            warnings += "Adapter rejected ATSP0 (auto protocol). Try selecting a protocol manually."
        }

        // A warm-up request makes the adapter negotiate with the ECU and tells us if the car is alive.
        val handshake = send("0100", 8_000)
        val vehicleResponded = handshake is ElmResponse.Data
        if (!vehicleResponded) {
            when (handshake) {
                ElmResponse.UnableToConnect ->
                    warnings += "Vehicle did not respond (UNABLE TO CONNECT). Check ignition is ON."
                ElmResponse.NoData ->
                    warnings += "Adapter reached no ECU (NO DATA). Check the adapter is seated and ignition is ON."
                is ElmResponse.BusError ->
                    warnings += "Bus error during handshake. The protocol may be wrong for this vehicle."
                else -> warnings += "No valid response to the OBD handshake."
            }
        }

        // Once the ECU answers, tighten timing for fast live data (done after the handshake because
        // protocol search on slow K-line cars needs the default long timeouts).
        if (vehicleResponded) {
            expectOk("ATAT2", allowNoOk = true)
            expectOk("ATST32", allowNoOk = true)
        }

        // ATDP shows the protocol description, ATDPN the numeric code. Both are needed for display.
        val dpn = send("ATDPN", 5_000)
        val vehicle = send("ATRV", 3_000)

        val protocol = extractFirstLine(dpn)?.let { ObdProtocol.fromDpn(it) }
            ?.takeIf { vehicleResponded }
        this.protocol = protocol
        val dp = extractFirstLine(send("ATDP", 5_000))

        val firmware = extractFirstLine(send("ATI", 3_000))
        val voltage = voltageFrom(extractFirstLine(vehicle))

        val info = AdapterInfo(
            name = firmware?.takeIf { it.isNotBlank() } ?: adapter.displayName,
            firmware = firmware,
            deviceIdentifier = adapter.id,
            transport = adapter.modeLabel,
            voltage = voltage,
            notes = if (warnings.isEmpty()) emptyList() else warnings,
        )

        val elapsed = System.currentTimeMillis() - started
        DiagnosticLog.i(tag, "Initialised in ${elapsed}ms, protocol=${protocol?.number}, warnings=$warnings")

        return InitialisationResult(
            adapterInfo = info,
            protocol = protocol,
            protocolDescription = dp,
            adapterVoltage = voltage,
            warnings = warnings,
            initialisationTimeMs = elapsed,
        )
    }

    /** ATZ banner + ATI give a reasonable idea of the clone. */
    suspend fun readAdapterIdentity(): String? = extractFirstLine(send("ATI", 3_000))

    /** Re-reads protocol after the adapter renegotiated (e.g. after a reconnect). */
    suspend fun readProtocol(): ObdProtocol? =
        extractFirstLine(send("ATDPN", 4_000))?.let { ObdProtocol.fromDpn(it) }

    suspend fun readProtocolDescription(): String? = extractFirstLine(send("ATDP", 4_000))

    suspend fun readVoltage(): Double? = voltageFrom(extractFirstLine(send("ATRV", 3_000)))

    /** Enables headers (ATH1). Needed for multi-ECU diagnostics; removed again afterwards. */
    suspend fun setHeaders(enabled: Boolean) {
        sendRaw(if (enabled) "ATH1" else "ATH0", 2_000)
    }

    private var answers = 0

    private suspend fun expectOk(command: String, allowNoOk: Boolean): Boolean {
        val raw = try {
            sendRaw(command, 2_000)
        } catch (t: Throwable) {
            if (!isTimeout(t)) throw t
            return false
        }
        if (raw.isNotBlank()) answers++
        val parsed = ElmResponseParser.parse(raw)
        val ok = raw.contains("OK", ignoreCase = true)
        if (!ok && !allowNoOk) DiagnosticLog.w(tag, "Command $command did not return OK: $raw")
        return ok || parsed is ElmResponse.Data
    }

    private fun extractFirstLine(response: ElmResponse): String? = when (response) {
        is ElmResponse.Data -> response.frames.firstOrNull()?.raw
        is ElmResponse.Message -> response.raw
        else -> null
    }

    private fun voltageFrom(line: String?): Double? {
        val match = line?.let { Regex("([0-9]+\\.[0-9]+)V?").find(it) } ?: return null
        return match.groupValues[1].toDoubleOrNull()?.takeIf { it in 5.0..30.0 }
    }

    /** Convenience for tests/diagnostics: last measured round-trip latency. */
    fun averageLatencyMs(): Long = queue.stats.value.averageLatencyMs.coerceAtLeast(0)
}
