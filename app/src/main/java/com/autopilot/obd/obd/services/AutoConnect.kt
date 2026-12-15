package com.autopilot.obd.obd.services

import android.bluetooth.BluetoothManager
import android.content.Context
import com.autopilot.obd.communication.adapter.AdapterProfile
import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.communication.ble.BleObdAdapter
import com.autopilot.obd.communication.bluetooth.BluetoothClassicAdapter
import com.autopilot.obd.communication.bluetooth.BluetoothClassicDiscovery
import com.autopilot.obd.communication.wifi.WifiObdAdapter
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.vehicle.profiles.AppSettings
import com.autopilot.obd.vehicle.profiles.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * The real adapter used last, remembered so the app can connect again without the Connect screen.
 * Demo and USB are never remembered: demo is not a car, and USB has no driver.
 */
data class SavedAdapter(val id: String, val mode: ConnectionMode, val name: String) {

    /** Rebuilds the adapter; null when it cannot be (no Bluetooth permission, bad address). */
    fun build(context: Context): ObdAdapter? = when (mode) {
        ConnectionMode.BLUETOOTH_CLASSIC -> BluetoothClassicDiscovery(context).findDevice(id)
            ?.let { BluetoothClassicAdapter(context, it, AdapterProfile.matchingName(name)) }
        ConnectionMode.BLE -> BleObdAdapter(context, id, AdapterProfile.matchingName(name) ?: AdapterProfile.GENERIC_BLE, name)
        ConnectionMode.WIFI -> parseTcp(id)?.let { (host, port) -> WifiObdAdapter(context, host, port) }
        else -> null
    }

    val usesBluetooth: Boolean get() = mode == ConnectionMode.BLUETOOTH_CLASSIC || mode == ConnectionMode.BLE

    companion object {
        fun from(s: AppSettings): SavedAdapter? {
            val id = s.lastAdapterId?.takeIf { it.isNotBlank() } ?: return null
            val mode = s.lastTransport?.let { runCatching { ConnectionMode.valueOf(it) }.getOrNull() } ?: return null
            if (mode == ConnectionMode.DEMO || mode == ConnectionMode.USB) return null
            if (mode == ConnectionMode.WIFI && parseTcp(id) == null) return null
            val name = s.lastAdapterName?.takeIf { it.isNotBlank() } ?: when (mode) {
                ConnectionMode.WIFI -> "Wi-Fi adapter"
                else -> "your adapter"
            }
            return SavedAdapter(id, mode, name)
        }

        fun parseTcp(id: String): Pair<String, Int>? {
            val m = Regex("^tcp://(.+):(\\d{1,5})$").find(id) ?: return null
            val port = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return m.groupValues[1] to port
        }
    }
}

/**
 * What to do when the phone joins or leaves a Bluetooth device. Pure, so it can be tested.
 *
 * The trigger is the car's own Bluetooth (stereo or hands-free), chosen by the user: a cheap ELM327 never
 * connects to the phone by itself, so it cannot be the trigger.
 */
object AutoStart {
    enum class Action { NONE, START, STOP }

    fun decide(
        enabled: Boolean,
        carAddress: String?,
        eventAddress: String?,
        joined: Boolean,
        hasSavedAdapter: Boolean,
        alreadyConnected: Boolean,
    ): Action {
        if (!enabled || carAddress.isNullOrBlank() || eventAddress == null) return Action.NONE
        if (!carAddress.equals(eventAddress, ignoreCase = true)) return Action.NONE
        return if (joined) {
            if (hasSavedAdapter && !alreadyConnected) Action.START else Action.NONE
        } else {
            Action.STOP
        }
    }
}

/** Connects to the saved adapter. Shared by the app screen and the background drive service. */
class AutoConnector(
    private val context: Context,
    private val session: ObdSessionController,
    private val settings: SettingsRepository,
) {
    suspend fun saved(): SavedAdapter? = SavedAdapter.from(settings.settings.first())

    fun bluetoothOn(): Boolean = runCatching {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }.getOrDefault(false)

    /** One attempt. Fails with a plain message when there is nothing to connect to. */
    suspend fun connectSaved(): Result<Unit> {
        val saved = saved() ?: return fail("No adapter saved yet. Connect once from the Connect screen.")
        if (saved.usesBluetooth && !bluetoothOn()) return fail("Bluetooth is off.")
        val adapter = saved.build(context) ?: return fail("${saved.name} is not available. Allow Bluetooth access, or connect once from the Connect screen.")
        return session.connect(adapter, saved.mode)
    }

    private fun fail(message: String): Result<Unit> = Result.failure(ObdException(ObdError.Unknown(message)))
}
