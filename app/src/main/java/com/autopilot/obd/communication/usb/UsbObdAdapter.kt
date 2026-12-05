package com.autopilot.obd.communication.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.autopilot.obd.communication.adapter.AdapterProfile
import com.autopilot.obd.communication.adapter.DiscoveredAdapter
import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * USB OTG transport boundary.
 *
 * Android has no built-in serial stack: a usable device needs either a CDC-ACM class interface the
 * OS exposes, or a chip-specific driver (FTDI FT232, CH340, CP210x). We do **not** ship proprietary
 * drivers, and we do not pretend a device is supported when it is not.
 *
 * This class therefore:
 *  - enumerates attached USB devices and describes their interfaces,
 *  - reports clearly when a device requires an unsupported vendor driver,
 *  - requests USB permission through the OS dialog,
 *  - is written against an [UsbSerialDriver] abstraction so a driver can be plugged in without
 *    touching the rest of the app.
 */
class UsbSerialDriverUnavailable(message: String) : Exception(message)

interface UsbSerialDriver {
    suspend fun open(device: UsbDevice, manager: UsbManager)
    suspend fun read(): ByteArray
    suspend fun write(bytes: ByteArray)
    suspend fun close()
}

class UsbObdAdapter(
    private val context: Context,
    private val device: UsbDevice,
) : ObdAdapter {

    override val id: String = "usb:${device.deviceId}"
    override val displayName: String = device.productName ?: device.deviceName ?: "USB OBD adapter"
    override val modeLabel: String = "USB OTG"
    override var isOpen: Boolean = false
        private set

    override var endpointDescription: String =
        "VID %04X PID %04X".format(device.vendorId, device.productId)
        private set

    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)

    override fun connectionState(): StateFlow<ConnectionState> = _state.asStateFlow()

    override suspend fun connect() {
        _state.value = ConnectionState.ERROR
        throw ObdException(
            ObdError.UnsupportedHardware(
                "USB serial is not enabled for this adapter. Generic ELM327 USB units need a vendor driver " +
                    "(FTDI/CH340/CP210x) which this release does not bundle. Bluetooth and Wi-Fi adapters are fully supported.",
                describeInterfaces(device),
            ),
        )
    }

    override suspend fun disconnect() {
        _state.value = ConnectionState.DISCONNECTED
    }

    override suspend fun sendCommand(command: String): String =
        throw ObdException(ObdError.NotConnected("USB adapter is not connected"))

    override suspend fun getAdapterInfo(): AdapterInfo = AdapterInfo(
        name = displayName,
        deviceIdentifier = endpointDescription,
        transport = "USB OTG",
        notes = listOf("Driver not bundled in this release."),
    )

    fun describeInterfaces(device: UsbDevice): String = buildString {
        append("${device.interfaceCount} interface(s): ")
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            append("[%d class=0x%02X] ".format(i, intf.interfaceClass))
        }
    }.trim()

    companion object {
        /**
         * Returns true when the interface class is something Android can reach without a vendor driver.
         * CDC-ACM (0x02) is the only class we can *theoretically* drive through the list of endpoints,
         * and even then a driver implementation is required.
         */
        fun isPotentiallySupported(device: UsbDevice): Boolean {
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                if (intf.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA ||
                    intf.interfaceClass == UsbConstants.USB_CLASS_COMM
                ) {
                    return true
                }
            }
            return false
        }

        fun vendorName(vid: Int): String = when (vid) {
            0x0403 -> "FTDI"
            0x1A86 -> "WCH (CH340/CH341)"
            0x10C4 -> "Silicon Labs (CP210x)"
            0x067B -> "Prolific (PL2303)"
            else -> "Unknown vendor"
        }
    }
}

/** Lists USB devices and requests access. */
class UsbDiscoveryManager(private val context: Context) {

    companion object {
        const val ACTION_USB_PERMISSION = "com.autopilot.obd.USB_PERMISSION"
    }

    fun listDevices(): List<DiscoveredAdapter> {
        val manager = context.getSystemService(UsbManager::class.java) ?: return emptyList()
        return manager.deviceList.values.map { device ->
            DiscoveredAdapter(
                id = "usb:${device.deviceId}",
                name = device.productName ?: device.deviceName ?: "USB device",
                detail = "%s · VID %04X PID %04X".format(
                    UsbObdAdapter.vendorName(device.vendorId),
                    device.vendorId,
                    device.productId,
                ),
                mode = ConnectionMode.USB,
                profile = AdapterProfile.USB_GENERIC,
            )
        }
    }

    fun find(deviceId: Int): UsbDevice? =
        context.getSystemService(UsbManager::class.java)?.deviceList?.values?.firstOrNull { it.deviceId == deviceId }

    fun hasPermission(device: UsbDevice): Boolean =
        context.getSystemService(UsbManager::class.java)?.hasPermission(device) == true

    fun requestPermission(device: UsbDevice) {
        val manager = context.getSystemService(UsbManager::class.java) ?: return
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
            flags,
        )
        manager.requestPermission(device, intent)
    }
}

/** Receives the OS USB permission result. Registered in the manifest. */
class UsbPermissionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == UsbDiscoveryManager.ACTION_USB_PERMISSION) {
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            UsbPermissionState.update(granted)
        }
    }
}

object UsbPermissionState {
    private val _result = CompletableDeferred<Boolean>()
    private var deferred: CompletableDeferred<Boolean> = CompletableDeferred()
    private val _granted = MutableStateFlow<Boolean?>(null)
    val granted: StateFlow<Boolean?> = _granted.asStateFlow()

    fun update(granted: Boolean) {
        _granted.value = granted
        if (!deferred.isCompleted) deferred.complete(granted)
    }

    fun reset(): CompletableDeferred<Boolean> {
        deferred = CompletableDeferred()
        _granted.value = null
        return deferred
    }

    fun current(): CompletableDeferred<Boolean> = deferred
}
