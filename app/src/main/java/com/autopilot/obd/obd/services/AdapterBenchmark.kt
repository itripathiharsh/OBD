package com.autopilot.obd.obd.services

import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.obd.elm327.ElmResponse
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

/**
 * Measures the adapter's real request latency and checks whether its firmware claim is genuine.
 *
 * No ATZ: a reset would drop the protocol and header settings of the live session. Everything here
 * is read-only and safe while connected.
 *
 * Clone checks. Elm Electronics' own firmware went 1.0 … 1.4b, then 2.0 … 2.3; there was never a
 * v1.5, so a "v1.5" banner is always a clone. Commands were added in specific versions (AT CSM in
 * 1.4, AT AMC in 2.0), so a chip that claims a version but rejects that version's commands is a
 * clone. Clones usually work for basic OBD, but tend to be slower and to fumble multi-frame
 * replies.
 */
class AdapterBenchmark(private val client: Elm327Client) {

    data class Probe(val command: String, val introducedIn: String, val accepted: Boolean)

    data class Result(
        val identity: String?,
        val claimedVersion: Double?,
        val stnChip: String?,
        val voltage: Double?,
        val protocol: String?,
        val latencies: List<Long>,
        val failures: Int,
        val probes: List<Probe>,
        val verdict: String,
        val clone: Boolean?,
    ) {
        val averageMs: Long? = latencies.takeIf { it.isNotEmpty() }?.average()?.roundToInt()?.toLong()
        val minMs: Long? = latencies.minOrNull()
        val maxMs: Long? = latencies.maxOrNull()
        /** Rough PID throughput the scheduler can expect. */
        val requestsPerSecond: Double? = averageMs?.takeIf { it > 0 }?.let { 1000.0 / it }
        val speedRating: String
            get() = when (val a = averageMs) {
                null -> "Unknown"
                in 0..60 -> "Excellent"
                in 61..120 -> "Good"
                in 121..250 -> "Fair"
                else -> "Slow"
            }
    }

    /** Runs the benchmark. Call inside the scheduler's exclusive section so polling pauses. */
    suspend fun run(samplesPerPid: Int = 5, pids: List<Int> = listOf(0x0C, 0x0D)): Result {
        val identity = line(client.send("ATI", 3_000))
        val version = parseVersion(identity)
        val stn = line(client.send("STI", 2_000))?.takeIf { it.contains("STN", ignoreCase = true) }
        val voltage = runCatching { client.readVoltage() }.getOrNull()
        val protocol = runCatching { client.readProtocolDescription() }.getOrNull()

        val probes = listOf(
            Probe("ATPPS", "1.1", accepted(client.send("ATPPS", 2_000))),
            Probe("ATCSM1", "1.4", accepted(client.send("ATCSM1", 2_000))),
            Probe("ATAMC", "2.0", accepted(client.send("ATAMC", 2_000))),
        )

        val latencies = mutableListOf<Long>()
        var failures = 0
        repeat(samplesPerPid) {
            for (pid in pids) {
                val t0 = System.nanoTime()
                try {
                    client.queryPid(pid, 2_000)
                    latencies += (System.nanoTime() - t0) / 1_000_000
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    failures++
                }
            }
        }
        val (verdict, clone) = verdict(version, stn, probes)
        return Result(identity, version, stn, voltage, protocol, latencies, failures, probes, verdict, clone)
    }

    private fun line(r: ElmResponse): String? = when (r) {
        is ElmResponse.Data -> r.frames.firstOrNull()?.raw
        is ElmResponse.Message -> r.raw
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }

    private fun accepted(r: ElmResponse): Boolean = r !is ElmResponse.Unsupported && r !is ElmResponse.NoReply && r !is ElmResponse.Error

    companion object {
        fun parseVersion(identity: String?): Double? =
            identity?.let { Regex("""v?(\d+)\.(\d+)""", RegexOption.IGNORE_CASE).find(it) }
                ?.let { "${it.groupValues[1]}.${it.groupValues[2]}".toDoubleOrNull() }

        fun verdict(version: Double?, stn: String?, probes: List<Probe>): Pair<String, Boolean?> {
            if (stn != null) return "Genuine STN-based adapter ($stn): fast and reliable." to false
            if (version == null) return "Could not read the firmware version." to null
            if (version == 1.5) return "Reports v1.5, a version Elm Electronics never released: this is a clone." to true
            val rejected = probes.filter { !it.accepted && (it.introducedIn.toDoubleOrNull() ?: 99.0) <= version }
            if (rejected.isNotEmpty()) {
                return ("Claims v$version but rejects ${rejected.joinToString { it.command }} " +
                    "(added in v${rejected.first().introducedIn}): this is a clone. Basic OBD works; multi-frame replies may be slow.") to true
            }
            return "Firmware v$version passes the command checks." to false
        }
    }
}
