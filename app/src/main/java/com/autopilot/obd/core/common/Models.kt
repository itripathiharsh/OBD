package com.autopilot.obd.core.common

/** Where a value came from. DEMO values must never be presented as real readings. */
enum class DataSource(val label: String) {
    LIVE("Live"),
    DEMO("DEMO"),
    ESTIMATED("Estimated"),
    CACHED("Cached"),
}

/**
 * Availability of a single parameter. Unsupported/unavailable values are carried as null, never 0,
 * so a dashboard cannot accidentally show "0 rpm" for a PID the car does not implement.
 */
enum class DataStatus(val label: String) {
    SUPPORTED("Supported"),
    UNSUPPORTED("Not supported"),
    AVAILABLE("Live"),
    UNAVAILABLE("Unavailable"),
    STALE("Stale"),
    ESTIMATED("Estimated"),
    ERROR("Error");

    val isUsable: Boolean get() = this == AVAILABLE || this == ESTIMATED || this == STALE
}

/** One decoded parameter sample as it flows from the scheduler to UI and storage. */
data class SensorReading(
    val pid: Int,
    val name: String,
    val value: Double?,
    val unit: String,
    val status: DataStatus,
    val source: DataSource,
    val raw: String,
    val timestampMs: Long,
    val decimals: Int = 1,
) {
    val displayValue: String
        get() = when {
            status == DataStatus.SUPPORTED && value == null -> "Supported"
            status == DataStatus.UNSUPPORTED -> "Not supported"
            value == null -> "—"
            else -> formatFixed(value, decimals)
        }
}

data class AdapterInfo(
    val name: String,
    val firmware: String? = null,
    val deviceIdentifier: String? = null,
    val transport: String = "Unknown",
    val voltage: Double? = null,
    val supportsHeaders: Boolean? = null,
    val notes: List<String> = emptyList(),
) {
    val displayName: String get() = if (name.isBlank()) transport else name
}

enum class ConnectionState(val label: String, val isConnected: Boolean = false) {
    DISCONNECTED("Disconnected"),
    SCANNING("Scanning"),
    CONNECTING("Connecting"),
    INITIALISING("Initialising adapter"),
    HANDSHAKING("Verifying vehicle link"),
    CONNECTED("Connected", isConnected = true),
    RECONNECTING("Reconnecting"),
    ERROR("Connection error"),
}

enum class ConnectionMode { BLUETOOTH_CLASSIC, BLE, WIFI, USB, DEMO }

data class ConnectionQuality(val latencyMs: Long, val successRate: Double, val label: String)

/** OBD protocol as reported by ATDPN / ATDP. */
data class ObdProtocol(
    val number: String,
    val name: String,
    val family: ProtocolFamily,
    val isCan: Boolean,
) {
    companion object {
        fun fromDpn(raw: String): ObdProtocol? {
            val cleaned = raw.trim().uppercase().removePrefix("A")
            val code = cleaned.takeWhile { it.isDigit() }
            if (code.isBlank()) return null
            return fromCode(code.toInt())
        }

        fun fromCode(code: Int): ObdProtocol {
            // ELM327 protocol numbers: 1..12. Codes with 'A' prefix mean "auto-selected".
            return when (code) {
                1 -> ObdProtocol("1", "SAE J1850 PWM (41.6 kbit/s)", ProtocolFamily.J1850_PWM, false)
                2 -> ObdProtocol("2", "SAE J1850 VPW (10.4 kbit/s)", ProtocolFamily.J1850_VPW, false)
                3 -> ObdProtocol("3", "ISO 9141-2 (5 baud init)", ProtocolFamily.ISO_9141_2, false)
                4 -> ObdProtocol("4", "ISO 14230-4 KWP (5 baud init)", ProtocolFamily.KWP2000, false)
                5 -> ObdProtocol("5", "ISO 14230-4 KWP (fast init)", ProtocolFamily.KWP2000, false)
                6 -> ObdProtocol("6", "ISO 15765-4 CAN (11 bit, 500 kbit/s)", ProtocolFamily.ISO_15765_4_CAN, true)
                7 -> ObdProtocol("7", "ISO 15765-4 CAN (29 bit, 500 kbit/s)", ProtocolFamily.ISO_15765_4_CAN, true)
                8 -> ObdProtocol("8", "ISO 15765-4 CAN (11 bit, 250 kbit/s)", ProtocolFamily.ISO_15765_4_CAN, true)
                9 -> ObdProtocol("9", "ISO 15765-4 CAN (29 bit, 250 kbit/s)", ProtocolFamily.ISO_15765_4_CAN, true)
                10 -> ObdProtocol("A", "SAE J1939 CAN (29 bit, 250 kbit/s)", ProtocolFamily.J1939, true)
                11 -> ObdProtocol("B", "USER1 CAN", ProtocolFamily.ISO_15765_4_CAN, true)
                12 -> ObdProtocol("C", "USER2 CAN", ProtocolFamily.ISO_15765_4_CAN, true)
                else -> ObdProtocol(code.toString(), "Unknown protocol $code", ProtocolFamily.UNKNOWN, false)
            }
        }
    }
}

enum class ProtocolFamily(val label: String) {
    J1850_PWM("SAE J1850 PWM"),
    J1850_VPW("SAE J1850 VPW"),
    ISO_9141_2("ISO 9141-2"),
    KWP2000("ISO 14230-4 KWP2000"),
    ISO_15765_4_CAN("ISO 15765-4 CAN"),
    J1939("SAE J1939"),
    UNKNOWN("Unknown"),
}
