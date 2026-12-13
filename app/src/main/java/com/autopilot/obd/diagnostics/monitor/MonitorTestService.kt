package com.autopilot.obd.diagnostics.monitor

import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.telemetry.decoding.PidBitmapDecoder
import kotlinx.coroutines.CancellationException
import java.util.Locale

/** One on-board monitor test result (Mode 06, ISO 15765-4 format). */
data class MonitorTest(
    val mid: Int,
    val tid: Int,
    val testName: String,
    val value: Double?,
    val min: Double?,
    val max: Double?,
    val unit: String,
    val rawValue: Int,
    val rawMin: Int,
    val rawMax: Int,
    val passed: Boolean,
    val scalingKnown: Boolean,
) {
    /** Value and both limits at zero is how an ECU reports a test that has not run since the last clear. */
    val notRun: Boolean get() = rawValue == 0 && rawMin == 0 && rawMax == 0 && mid !in 0xA1..0xAD

    /**
     * Passing, but within 15% of a limit the ECU really uses. A limit parked at the end of the number
     * range (0, FFFF, 8000/7FFF) means "no limit on this side" and is ignored.
     */
    val nearLimit: Boolean get() {
        if (!passed || notRun || mid in 0xA1..0xAD) return false
        val hasMin = rawMin != 0 && rawMin != -0x8000
        val hasMax = rawMax != 0xFFFF && rawMax != 0x7FFF
        val v = rawValue.toDouble()
        val span = (rawMax - rawMin).toDouble()
        return when {
            hasMin && hasMax -> minOf(v - rawMin, rawMax - v) < span * 0.15
            hasMax -> rawMax > 0 && v > rawMax * 0.85
            hasMin -> rawMin > 0 && v < rawMin * 1.15
            else -> false
        }
    }
}

data class MonitorGroup(val mid: Int, val name: String, val tests: List<MonitorTest>) {
    val failed: Int get() = tests.count { !it.passed && !it.notRun }
    val notRun: Int get() = tests.count { it.notRun }
}

data class MisfireCylinder(val cylinder: Int, val currentCycle: Int?, val averageLast10: Int?)

data class MonitorTestReport(
    val supported: Boolean,
    val groups: List<MonitorGroup>,
    val misfire: List<MisfireCylinder>,
    val misfireTotalCurrent: Int?,
    val note: String?,
    val readAtMs: Long,
    val durationMs: Long,
) {
    val testCount: Int get() = groups.sumOf { it.tests.size }
    val failedCount: Int get() = groups.sumOf { it.failed }
    val notRunCount: Int get() = groups.sumOf { it.notRun }
    val passedCount: Int get() = testCount - failedCount - notRunCount
}

/**
 * Service 06: results of the ECU's own non-continuous monitor tests, with the limits it applied.
 *
 * This is the deepest generic data OBD-II offers: the ECU reports each test's measured value and its
 * pass window, so a test that passed narrowly is visible before it ever sets a code. Misfire monitor IDs
 * (A2..AD) give per-cylinder misfire counts. Only the CAN (ISO 15765-4) layout is decoded; older K-line
 * cars use a different, manufacturer-scaled format.
 */
class MonitorTestService(private val client: Elm327Client) {

    suspend fun read(isCan: Boolean): MonitorTestReport {
        val started = System.currentTimeMillis()
        if (!isCan) {
            return MonitorTestReport(false, emptyList(), emptyList(), null,
                "Monitor test results are decoded for CAN vehicles only (ISO 15765-4). This vehicle uses an older protocol.",
                started, 0)
        }
        val mids = supportedMids()
        if (mids.isEmpty()) {
            return MonitorTestReport(false, emptyList(), emptyList(), null,
                "The ECU did not report any Service 06 monitor IDs.", started, System.currentTimeMillis() - started)
        }
        val groups = mutableListOf<MonitorGroup>()
        val misfire = mutableListOf<MisfireCylinder>()
        var misfireTotal: Int? = null
        for (mid in mids) {
            val records = try {
                val payload = client.queryPayload("06%02X".format(mid), expectedService = 0x06, expectedPid = mid, timeoutMs = 3_000)
                parseRecords(payload)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                DiagnosticLog.w("Mode06", "MID %02X failed: %s".format(mid, t.message))
                continue
            }
            if (records.isEmpty()) continue
            if (mid in 0xA1..0xAD) {
                val current = records.firstOrNull { it.tid == 0x0C }?.rawValue
                val average = records.firstOrNull { it.tid == 0x0B }?.rawValue
                if (mid == 0xA1) misfireTotal = current else misfire += MisfireCylinder(mid - 0xA1, current, average)
            }
            groups += MonitorGroup(mid, midName(mid), records)
        }
        return MonitorTestReport(true, groups, misfire.sortedBy { it.cylinder }, misfireTotal, null, started, System.currentTimeMillis() - started)
    }

    private suspend fun supportedMids(): List<Int> {
        val result = mutableListOf<Int>()
        var base: Int? = 0x00
        while (base != null) {
            val range = base
            val bytes = try {
                client.queryMessages("06%02X".format(range), expectedService = 0x06, expectedPid = range, timeoutMs = 3_000)
                    .map { it.drop(2).take(4) }.filter { it.size == 4 }
                    .reduceOrNull { a, b -> a.zip(b) { x, y -> x or y } }?.toIntArray()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                null
            }
            if (bytes == null || bytes.size < 4) break
            result += PidBitmapDecoder.decode(range, bytes).filter { it % 0x20 != 0 }
            base = if (PidBitmapDecoder.hasNextRange(range, bytes) && range < 0xE0) range + 0x20 else null
        }
        return result.sorted()
    }


    /** SAE J1979 Appendix E unit-and-scaling IDs (the common ones). Unknown IDs are shown raw. */
    internal class Scaling(val factor: Double, val offset: Double, val unit: String) {
        fun apply(raw: Int) = raw * factor + offset

        companion object {
            private val table: Map<Int, Scaling> = buildMap {
                fun put(id: Int, f: Double, u: String, o: Double = 0.0) { put(id, Scaling(f, o, u)) }
                put(0x01, 1.0, ""); put(0x02, 0.1, ""); put(0x03, 0.01, ""); put(0x04, 0.001, "")
                put(0x05, 0.0000305, ""); put(0x06, 0.000305, ""); put(0x07, 0.25, "rpm"); put(0x08, 0.01, "km/h")
                put(0x09, 1.0, "km/h"); put(0x0A, 0.000122, "V"); put(0x0B, 0.001, "V"); put(0x0C, 0.01, "V")
                put(0x0D, 0.00390625, "mA"); put(0x0E, 0.001, "A"); put(0x0F, 0.01, "A"); put(0x10, 1.0, "ms")
                put(0x11, 100.0, "ms"); put(0x12, 1.0, "s"); put(0x13, 1.0, "mΩ"); put(0x14, 1.0, "Ω")
                put(0x15, 1.0, "kΩ"); put(0x16, 0.1, "°C", -40.0); put(0x17, 0.01, "kPa"); put(0x18, 0.0117, "kPa")
                put(0x19, 0.079, "kPa"); put(0x1A, 1.0, "kPa"); put(0x1B, 10.0, "kPa"); put(0x1C, 0.01, "°")
                put(0x1D, 0.5, "°"); put(0x1E, 0.0000305, "λ"); put(0x1F, 0.05, "AFR"); put(0x20, 0.0039062, "")
                put(0x21, 1.0, "mHz"); put(0x22, 1.0, "Hz"); put(0x23, 1.0, "kHz"); put(0x24, 1.0, "counts")
                put(0x25, 1.0, "km"); put(0x26, 0.1, "mV/ms"); put(0x27, 0.01, "g/s"); put(0x28, 1.0, "g/s")
                put(0x29, 0.25, "Pa/s"); put(0x2A, 0.001, "kg/h"); put(0x2B, 1.0, "switches"); put(0x2C, 0.01, "g/cyl")
                put(0x2D, 0.01, "mg/stroke"); put(0x2E, 1.0, ""); put(0x2F, 0.01, "%"); put(0x30, 0.001526, "%")
                put(0x31, 0.001, "L"); put(0x34, 1.0, "min"); put(0x35, 10.0, "ms"); put(0x36, 0.01, "g")
                put(0x37, 0.1, "g"); put(0x38, 1.0, "g"); put(0x39, 0.01, "%", -327.68); put(0x3A, 0.001, "g")
                put(0x3F, 0.01, "L")
                put(0x81, 1.0, ""); put(0x82, 0.1, ""); put(0x83, 0.01, ""); put(0x84, 0.001, "")
                put(0x85, 0.0000305, ""); put(0x86, 0.000305, ""); put(0x8A, 0.000122, "V"); put(0x8B, 0.001, "V")
                put(0x8C, 0.01, "V"); put(0x8D, 0.00390625, "mA"); put(0x8E, 0.001, "A"); put(0x90, 1.0, "ms")
                put(0x96, 0.1, "°C"); put(0x99, 0.1, "kPa"); put(0x9C, 0.01, "°"); put(0x9D, 0.5, "°")
                put(0xA8, 1.0, "g/s"); put(0xA9, 0.25, "Pa/s"); put(0xAD, 0.01, "mg/stroke"); put(0xAE, 0.1, "mg/stroke")
                put(0xAF, 0.01, "%"); put(0xB0, 0.003052, "%"); put(0xB1, 2.0, "mV/s"); put(0xFC, 0.01, "kPa")
                put(0xFD, 0.001, "kPa"); put(0xFE, 0.25, "Pa")
            }

            fun of(id: Int): Scaling? = table[id]
        }
    }

    companion object {
        /** Records are `MID TID UASID V(2) MIN(2) MAX(2)`, repeated, after the 0x46 service byte. */
        internal fun parseRecords(payload: IntArray): List<MonitorTest> {
            val out = mutableListOf<MonitorTest>()
            var i = 1
            while (i + 8 < payload.size) {
                val mid = payload[i]
                val tid = payload[i + 1]
                val uasid = payload[i + 2]
                val signed = uasid >= 0x80
                fun word(at: Int): Int {
                    val w = (payload[at] shl 8) or payload[at + 1]
                    return if (signed && w > 0x7FFF) w - 0x10000 else w
                }
                val v = word(i + 3)
                val lo = word(i + 5)
                val hi = word(i + 7)
                val scale = Scaling.of(uasid)
                out += MonitorTest(
                    mid = mid,
                    tid = tid,
                    testName = testName(mid, tid),
                    value = scale?.let { it.apply(v) },
                    min = scale?.let { it.apply(lo) },
                    max = scale?.let { it.apply(hi) },
                    unit = scale?.unit ?: "",
                    rawValue = v,
                    rawMin = lo,
                    rawMax = hi,
                    passed = v in lo..hi,
                    scalingKnown = scale != null,
                )
                i += 9
            }
            return out
        }

        fun midName(mid: Int): String = when (mid) {
            in 0x01..0x10 -> "Oxygen sensor ${o2Position(mid - 0x01)}"
            in 0x21..0x24 -> "Catalyst bank ${mid - 0x20}"
            in 0x31..0x34 -> "EGR bank ${mid - 0x30}"
            in 0x35..0x38 -> "VVT bank ${mid - 0x34}"
            0x39 -> "EVAP leak (0.150\")"
            0x3A -> "EVAP leak (0.090\")"
            0x3B -> "EVAP leak (0.040\")"
            0x3C -> "EVAP leak (0.020\")"
            0x3D -> "Purge flow"
            in 0x41..0x50 -> "Oxygen sensor heater ${o2Position(mid - 0x41)}"
            in 0x61..0x64 -> "Heated catalyst bank ${mid - 0x60}"
            in 0x71..0x74 -> "Secondary air ${mid - 0x70}"
            in 0x81..0x84 -> "Fuel system bank ${mid - 0x80}"
            in 0x85..0x88 -> "Boost pressure bank ${mid - 0x84}"
            in 0x90..0x91 -> "NOx adsorber bank ${mid - 0x8F}"
            in 0x98..0x99 -> "NOx catalyst bank ${mid - 0x97}"
            0xA1 -> "Misfire (all cylinders)"
            in 0xA2..0xAD -> "Misfire cylinder ${mid - 0xA1}"
            in 0xB0..0xB1 -> "Particulate filter bank ${mid - 0xAF}"
            else -> "Monitor %02X".format(mid)
        }

        private fun o2Position(index: Int) = "B${index / 4 + 1}S${index % 4 + 1}"

        fun testName(mid: Int, tid: Int): String {
            if (mid in 0xA1..0xAD) return when (tid) {
                0x0B -> "Misfires, average of last 10 drive cycles"
                0x0C -> "Misfires, current or last drive cycle"
                else -> "Misfire test %02X".format(tid)
            }
            if (mid in 0x01..0x10) return when (tid) {
                0x01 -> "Rich-to-lean threshold voltage"
                0x02 -> "Lean-to-rich threshold voltage"
                0x03 -> "Low voltage for switch-time calculation"
                0x04 -> "High voltage for switch-time calculation"
                0x05 -> "Rich-to-lean switch time"
                0x06 -> "Lean-to-rich switch time"
                0x07 -> "Minimum sensor voltage"
                0x08 -> "Maximum sensor voltage"
                0x09 -> "Time between transitions"
                0x0A -> "Sensor period"
                else -> manufacturer(tid)
            }
            return manufacturer(tid)
        }

        private fun manufacturer(tid: Int) =
            if (tid >= 0x80) "Manufacturer test %02X".format(Locale.US, tid) else "Standard test %02X".format(Locale.US, tid)
    }
}
