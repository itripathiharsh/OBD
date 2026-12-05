package com.autopilot.obd.core.logging

import java.util.ArrayDeque
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * In-memory diagnostic log.
 *
 * Privacy: we never persist VIN/telemetry here by default. Raw bytes are recorded only while a
 * user explicitly enables "verbose adapter log" in Settings, and the buffer is process-local.
 */
object DiagnosticLog {

    enum class Level { DEBUG, INFO, WARN, ERROR }

    data class Entry(
        val timestamp: Long,
        val level: Level,
        val tag: String,
        val message: String,
    )

    private const val MAX_ENTRIES = 500
    private val lock = ReentrantLock()
    private val buffer = ArrayDeque<Entry>(MAX_ENTRIES)

    @Volatile
    var verboseRawTraffic: Boolean = false

    private var processStart = System.currentTimeMillis()

    fun markProcessStart() {
        processStart = System.currentTimeMillis()
    }

    fun uptimeMillis(): Long = System.currentTimeMillis() - processStart

    fun d(tag: String, message: String) = append(Level.DEBUG, tag, message)
    fun i(tag: String, message: String) = append(Level.INFO, tag, message)
    fun w(tag: String, message: String) = append(Level.WARN, tag, message)
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        append(Level.ERROR, tag, message + (throwable?.let { ": ${it.message}" } ?: ""))
    }

    /** Raw adapter traffic, gated by [verboseRawTraffic]. Only called by the ELM327 client. */
    fun raw(direction: Char, payload: String) {
        if (!verboseRawTraffic) return
        append(Level.DEBUG, "RAW", "$direction ${redact(payload)}")
    }

    private fun redact(payload: String): String = payload

    private fun append(level: Level, tag: String, message: String) {
        lock.withLock {
            if (buffer.size >= MAX_ENTRIES) buffer.removeFirst()
            buffer.addLast(Entry(System.currentTimeMillis(), level, tag, message.take(2000)))
        }
    }

    fun snapshot(): List<Entry> = lock.withLock { buffer.toList() }

    fun clear() = lock.withLock { buffer.clear() }

    fun asText(): String = snapshot().joinToString("\n") { e ->
        val ms = e.timestamp % 100_000
        "${"%06d".format(ms)} ${e.level} ${e.tag}: ${e.message}"
    }
}
