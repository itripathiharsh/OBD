package com.autopilot.obd.obd.services

import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.telemetry.decoding.PidBitmapDecoder
import com.autopilot.obd.vehicle.vin.VinParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Discovers the PIDs a vehicle actually implements.
 *
 * We only probe the eight standard support-bitmap ranges (01/20/40/60/80/A0/C0/E0) and never blast
 * every possible PID at the adapter. Ranges that the ECU says do not exist are skipped, and the
 * discovery loop stops as soon as a bitmap answers "no next range".
 */
class PidDiscoveryService(private val client: Elm327Client) {

    data class Result(
        val supportedPids: Set<Int>,
        val rangesProbed: List<Int>,
        val failedRanges: List<Int>,
        val durationMs: Long,
    ) {
        val supportedCount: Int get() = supportedPids.size
    }

    suspend fun discover(): Result = coroutineScope {
        val started = System.currentTimeMillis()
        val supported = linkedSetOf<Int>()
        val probed = mutableListOf<Int>()
        val failed = mutableListOf<Int>()
        var base: Int? = 0x00

        while (base != null) {
            val range = base
            probed += range
            val bytes = try {
                // Every module's list counts: the gearbox module can answer before the engine module.
                client.queryMessages("01%02X".format(range), expectedService = 0x01, expectedPid = range, timeoutMs = 3_000)
                    .map { it.drop(2).take(4) }.filter { it.size == 4 }
                    .reduceOrNull { a, b -> a.zip(b) { x, y -> x or y } }?.toIntArray()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                DiagnosticLog.w("PidDiscovery", "Support range %02X failed: %s".format(range, t.message))
                failed += range
                null
            }
            if (bytes == null || bytes.size < 4) {
                // If the very first range fails we cannot build a support map. Stop rather than hammering.
                if (range == 0x00) break
                base = PidBitmapDecoder.nextRangeBase(range)
                continue
            }
            val rangePids = PidBitmapDecoder.decode(range, bytes)
            supported += rangePids
            base = if (PidBitmapDecoder.hasNextRange(range, bytes) && range < 0xE0) {
                PidBitmapDecoder.nextRangeBase(range)
            } else {
                null
            }
        }

        Result(
            supportedPids = supported.filter { it % 0x20 != 0 }.toSet(),
            rangesProbed = probed,
            failedRanges = failed,
            durationMs = System.currentTimeMillis() - started,
        )
    }

    /**
     * Reads mode 09 PID 02 (VIN). Multi-frame, so we use the assembler. VIN is ASCII and may be
     * padded with 0x00/0xFF, which we strip.
     */
    enum class VinSource(val label: String) { MODE_09("OBD Mode 09"), UDS_F190("UDS 22 F190"), MANUAL("Entered manually") }
    data class VinRead(val vin: String, val source: VinSource)

    /** Mode 09 PID 02 with a VIN validity check. */
    suspend fun readVin(client: Elm327Client = this.client): String? = try {
        VinParser.fromMode09(client.queryPayload("0902", expectedService = 0x09, expectedPid = 0x02, timeoutMs = 6_000))
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        DiagnosticLog.i("Vin", "Mode 09 VIN not available: ${t.message}")
        null
    }

    /**
     * UDS ReadDataByIdentifier F190, sent physically to the engine ECU (7E0). Many ECUs that do not
     * answer Mode 09 still answer this. Only valid on 11-bit CAN; must run before polling starts
     * (or inside the scheduler gate) because it changes the transmit header.
     */
    suspend fun readVinUds(): String? {
        return try {
            if (!client.sendRaw("ATSH7E0", 2_000).contains("OK")) return null
            val response = client.send("22F190", 5_000) as? com.autopilot.obd.obd.elm327.ElmResponse.Data ?: return null
            val all = response.frames.flatMap { it.bytes.toList() }
            val start = (0..all.size - 3).firstOrNull { all[it] == 0x62 && all[it + 1] == 0xF1 && all[it + 2] == 0x90 } ?: return null
            VinParser.fromUds(all.drop(start).toIntArray())
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DiagnosticLog.i("Vin", "UDS F190 VIN not available: ${t.message}")
            null
        } finally {
            runCatching { client.sendRaw("ATSH7DF", 2_000) }
        }
    }

    /** Mode 09 first, then UDS F190 on 11-bit CAN. Null means ask the user. */
    suspend fun identify(can11Bit: Boolean): VinRead? {
        readVin()?.let { return VinRead(it, VinSource.MODE_09) }
        if (can11Bit) readVinUds()?.let { return VinRead(it, VinSource.UDS_F190) }
        return null
    }

    /** Mode 09 PID 04: Calibration ID(s). Often multi-frame and sometimes unsupported. */
    suspend fun readCalibrationId(): List<String> {
        return try {
            val payload = client.queryPayload("0904", expectedService = 0x09, expectedPid = 0x04, timeoutMs = 6_000)
            val text = payload.drop(2).map { it.toChar() }.joinToString("")
            text.split('\u0000', '\uffff').map { it.trim() }.filter { it.length > 3 }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            emptyList()
        }
    }

    /** Mode 09 PID 0A: ECU name string. */
    suspend fun readEcuName(): String? {
        return try {
            val payload = client.queryPayload("090A", expectedService = 0x09, expectedPid = 0x0A, timeoutMs = 6_000)
            payload.drop(2).map { it.toChar() }.joinToString("").trim().takeIf { it.length > 2 }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
    }
}
