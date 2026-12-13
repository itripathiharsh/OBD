package com.autopilot.obd.diagnostics.freeze_frame

import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.telemetry.pid.PidRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Reads freeze-frame data (service 02).
 *
 * A freeze frame is the snapshot the ECU stored when it set a DTC. Request format:
 * `02 <PID> <frame#>`. Frame 0 is the most common one; the frame number is part of the request so
 * the ECU knows which stored snapshot to return.
 *
 * We do not assume every vehicle stores the same PIDs: each request is individually probed and
 * unsupported fields are simply absent from the result.
 */
class FreezeFrameService(private val client: Elm327Client) {

    /** PIDs commonly present in a freeze frame, in display order. */
    val candidatePids: List<Int> = listOf(
        0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11,
        0x06, 0x07, 0x08, 0x09, 0x42, 0x2F, 0x33, 0x1F,
    )

    data class Frame(
        val frameNumber: Int,
        val dtc: String?,
        val values: List<FreezeFrameValue>,
        val timestampMs: Long,
    )

    data class FreezeFrameValue(
        val pid: Int,
        val name: String,
        val value: Double?,
        val unit: String,
        val raw: String,
        val decimals: Int,
    )

    /**
     * Reads the DTC that caused the freeze frame (service 02 PID 02) and the stored values.
     *
     * Returns null when the vehicle has no freeze frame stored, which is normal after a code clear.
     */
    suspend fun read(frameNumber: Int = 0): Frame? {
        val replies = try {
            client.queryMessages(request(frameNumber, 0x02), expectedService = 0x02, expectedPid = 0x02, timeoutMs = 5_000)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val error = (t as? ObdException)?.error
            if (error is ObdError.NoData || error is ObdError.UnsupportedCommand) return null
            throw t // a failed read is not "no freeze frame"; the caller reports it
        }

        // Payload: 42 02 <frame> <DTC hi> <DTC lo>. Code 0000 means the ECU has no snapshot stored, and
        // any values it still returns are then meaningless.
        val dtc = replies.map { it.drop(3).take(2) }.firstOrNull { it.size == 2 && (it[0] != 0 || it[1] != 0) }
            ?.let { com.autopilot.obd.diagnostics.dtc.DtcParser.decodePair(it[0], it[1]).code } ?: return null

        val values = mutableListOf<FreezeFrameValue>()
        for (pid in candidatePids) {
            if (pid == 0x02) continue
            val definition = PidRegistry.find(pid) ?: continue
            val payload = try {
                client.queryPayload(request(frameNumber, pid), expectedService = 0x02, expectedPid = pid, timeoutMs = 3_000)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                continue
            }
            // For service 02 the first data byte after the PID echo is the frame number, then PID data.
            val pidData = payload.drop(2).drop(1).toIntArray()
            val decoded = definition.decoder(pidData)
            values += FreezeFrameValue(
                pid = pid,
                name = definition.shortName,
                value = decoded,
                unit = definition.unit,
                raw = payload.joinToString(" ") { "%02X".format(it) },
                decimals = definition.decimals,
            )
            delay(20) // tiny gap keeps clone adapters stable during a burst of frame requests
        }

        return Frame(frameNumber = frameNumber, dtc = dtc, values = values, timestampMs = System.currentTimeMillis())
    }

    companion object {
        /** Rebuilds a frame from its stored form (`02XX=value|...|dtc=P0303`), for reports on saved scans. */
        fun fromStored(payload: String, frameNumber: Int = 0, timestampMs: Long = 0): Frame? {
            val parts = payload.split("|").filter { "=" in it }.associate { it.substringBefore("=") to it.substringAfter("=") }
            if (parts.isEmpty()) return null
            val values = parts.filterKeys { it.length == 4 && it.startsWith("02") }.mapNotNull { (k, v) ->
                val d = k.substring(2).toIntOrNull(16)?.let { PidRegistry.find(it) } ?: return@mapNotNull null
                FreezeFrameValue(d.pid, d.shortName, v.replace(',', '.').toDoubleOrNull(), d.unit, "", d.decimals)
            }
            return Frame(frameNumber, parts["dtc"], values, timestampMs)
        }
    }

    private fun request(frameNumber: Int, pid: Int): String =
        "02%02X%02X".format(pid, frameNumber)
}
