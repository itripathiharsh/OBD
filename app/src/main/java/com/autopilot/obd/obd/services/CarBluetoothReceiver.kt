package com.autopilot.obd.obd.services

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Listens for the phone joining or leaving a Bluetooth device. When it is the car the user picked in
 * Settings, the app connects to the saved adapter in the background, or saves the trip and disconnects.
 *
 * Android allows a foreground service to start from this broadcast because it needs BLUETOOTH_CONNECT.
 */
class CarBluetoothReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val joined = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        val address = device?.address ?: return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val container = ServiceLocator.container(app)
                val settings = withTimeoutOrNull(3_000) { container.settingsRepository.settings.first() } ?: return@launch
                val state = container.sessionController.session.value.connectionState
                val action = AutoStart.decide(
                    enabled = settings.autoStart,
                    carAddress = settings.autoStartDevice,
                    eventAddress = address,
                    joined = joined,
                    hasSavedAdapter = SavedAdapter.from(settings) != null,
                    alreadyConnected = state != ConnectionState.DISCONNECTED && state != ConnectionState.ERROR,
                )
                when (action) {
                    AutoStart.Action.START -> {
                        DiagnosticLog.i("Drive", "Car Bluetooth joined: connecting in the background")
                        DriveService.start(app, DriveService.ACTION_AUTO_START)
                    }
                    // Only a running service has anything to stop; never start one just to stop it.
                    AutoStart.Action.STOP -> if (DriveService.running) DriveService.start(app, DriveService.ACTION_CAR_GONE)
                    AutoStart.Action.NONE -> Unit
                }
            } catch (t: Throwable) {
                DiagnosticLog.w("Drive", "Car Bluetooth event not handled: ${t.message}")
            } finally {
                pending.finish()
            }
        }
    }
}
