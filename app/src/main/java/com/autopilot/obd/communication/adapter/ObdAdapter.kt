package com.autopilot.obd.communication.adapter

import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionState
import kotlinx.coroutines.flow.Flow

/**
 * Transport-agnostic byte link to a physical OBD adapter.
 *
 * Implementations must:
 *  - deliver raw text bytes exactly as the adapter sent them (no reinterpretation),
 *  - never throw from [connectionState],
 *  - release sockets/streams in [close] even after a failed connect.
 */
interface ObdAdapter {
    val id: String
    val displayName: String
    val modeLabel: String

    suspend fun connect()

    suspend fun disconnect()

    suspend fun sendCommand(command: String): String

    fun connectionState(): Flow<ConnectionState>

    suspend fun getAdapterInfo(): AdapterInfo

    /** True when the underlying link is currently usable. */
    val isOpen: Boolean

    /** Free-form technical detail shown in the connection screen (MAC, host:port, etc). */
    val endpointDescription: String
}

/** A candidate discovered by [AdapterDiscoveryManager] or entered manually. */
data class DiscoveredAdapter(
    val id: String,
    val name: String,
    val detail: String,
    val mode: com.autopilot.obd.core.common.ConnectionMode,
    val rssi: Int? = null,
    val bonded: Boolean = false,
    val profile: AdapterProfile? = null,
)

/**
 * Known ELM327 variants. Clone firmware can differ in:
 *  - GATT service/characteristic UUIDs (BLE),
 *  - default baud rate and line endings,
 *  - whether AT commands like ATH0/ATS0 are implemented,
 *  - response timing (some need a longer timeout).
 *
 * Profiles make those differences data instead of hardcoded assumptions.
 */
data class AdapterProfile(
    val key: String,
    val displayName: String,
    val notes: String,
    val serviceUuid: String? = null,
    val writeCharUuid: String? = null,
    val notifyCharUuid: String? = null,
    val writeType: BleWriteType = BleWriteType.DEFAULT,
    val commandTerminator: String = "\r",
    val timeoutMs: Long = 4_000,
    val needsLineFeed: Boolean = false,
    val defaultTcpPort: Int = 35000,
    val namePatterns: List<String> = emptyList(),
) {
    companion object {
        val GENERIC_BLE = AdapterProfile(
            key = "generic_ble",
            displayName = "Generic BLE ELM327",
            notes = "Uses the common FFE0/FFE1 UART bridge. Many cheap BLE adapters follow this layout.",
            serviceUuid = "0000ffe0-0000-1000-8000-00805f9b34fb",
            writeCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
            notifyCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
            namePatterns = listOf("OBD", "ELM", "V-LINK", "Vgate", "KONNWEI", "VEEPEAK"),
        )

        val HM10 = AdapterProfile(
            key = "hm10",
            displayName = "HM-10 / CC2541 bridge",
            notes = "HM-10 style serial bridge commonly used by older BLE OBD adapters.",
            serviceUuid = "0000ffe0-0000-1000-8000-00805f9b34fb",
            writeCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
            notifyCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
        )

        val NORDIC_UART = AdapterProfile(
            key = "nordic_uart",
            displayName = "Nordic UART (NUS)",
            notes = "Nordic UART service used by some premium BLE adapters.",
            serviceUuid = "6e400001-b5a3-f393-e0a9-e50e24dcca9e",
            writeCharUuid = "6e400002-b5a3-f393-e0a9-e50e24dcca9e",
            notifyCharUuid = "6e400003-b5a3-f393-e0a9-e50e24dcca9e",
        )

        val OBDLINK_MX_BLE = AdapterProfile(
            key = "obdlink_mx",
            displayName = "OBDLink MX+ (BLE)",
            notes = "OBDLink adapters use a proprietary GATT layout; verification against your unit is recommended.",
            serviceUuid = "0000ffe0-0000-1000-8000-00805f9b34fb",
            writeCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
            notifyCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
        )

        val WIFI_GENERIC = AdapterProfile(
            key = "wifi_generic",
            displayName = "Generic Wi-Fi ELM327",
            notes = "Wi-Fi adapters usually create their own access point and listen on 192.168.0.10:35000.",
            defaultTcpPort = 35000,
        )

        val USB_GENERIC = AdapterProfile(
            key = "usb_generic",
            displayName = "USB serial ELM327 (FTDI/CH340/CP210x)",
            notes = "USB serial adapters need an Android USB host stack and a supported bridge chip.",
            timeoutMs = 5_000,
        )

        val ALL = listOf(GENERIC_BLE, HM10, NORDIC_UART, OBDLINK_MX_BLE, WIFI_GENERIC, USB_GENERIC)

        fun matchingName(name: String): AdapterProfile? {
            val upper = name.uppercase()
            return ALL.firstOrNull { profile -> profile.namePatterns.any { upper.contains(it.uppercase()) } }
        }
    }
}

enum class BleWriteType { DEFAULT, NO_RESPONSE, SIGNED }
