package com.autopilot.obd.communication.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.autopilot.obd.communication.adapter.AdapterProfile
import com.autopilot.obd.communication.adapter.DiscoveredAdapter
import com.autopilot.obd.communication.adapter.StreamObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Bluetooth Classic (SPP/RFCOMM) transport for ELM327 adapters.
 *
 * Most inexpensive OBD-II Bluetooth adapters are Bluetooth Classic SPP devices with names like
 * "OBDII", "V-LINK" or "ELM327". They must be paired in Android system settings first; we show the
 * bonded devices and connect over the well-known SPP UUID.
 */
class BluetoothClassicAdapter(
    private val context: Context,
    private val device: BluetoothDevice,
    profile: AdapterProfile? = null,
) : StreamObdAdapter(
    id = device.address,
    displayName = device.name?.takeIf { it.isNotBlank() } ?: "Bluetooth adapter ${device.address}",
    modeLabel = "Bluetooth Classic",
    commandTerminator = profile?.commandTerminator ?: "\r",
) {
    private var socket: BluetoothSocket? = null
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    override var endpointDescription: String = device.address
        internal set

    override suspend fun openStreams(): Pair<InputStream, OutputStream> = withContext(Dispatchers.IO) {
        if (!hasPermission()) {
            throw ObdException(ObdError.PermissionDenied("BLUETOOTH_CONNECT"))
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw ObdException(ObdError.UnsupportedHardware("This device has no Bluetooth adapter."))
        if (!adapter.isEnabled) {
            throw ObdException(ObdError.Transport("Bluetooth is switched off. Turn it on and try again."))
        }

        val created = try {
            device.createRfcommSocketToServiceRecord(sppUuid)
        } catch (t: Throwable) {
            // Fallback used by some clones that do not advertise SPP properly (reflection channel 1).
            try {
                val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                method.invoke(device, 1) as BluetoothSocket
            } catch (inner: Throwable) {
                throw ObdException(ObdError.Transport("Could not create an RFCOMM socket to this adapter.", inner.message), inner)
            }
        }

        try {
            adapter.cancelDiscovery()
            created.connect()
        } catch (t: Throwable) {
            runCatching { created.close() }
            throw ObdException(
                ObdError.Transport(
                    "Bluetooth connection failed. Make sure the adapter is powered and paired.",
                    t.message,
                ),
                t,
            )
        }

        socket = created
        endpointDescription = "${device.address} · SPP"
        settle(200)
        created.inputStream to created.outputStream
    }

    override suspend fun closeStreams() {
        withContext(Dispatchers.IO) {
            runCatching { socket?.inputStream?.close() }
            runCatching { socket?.outputStream?.close() }
            runCatching { socket?.close() }
            socket = null
        }
    }

    override suspend fun getAdapterInfo(): AdapterInfo = AdapterInfo(
        name = displayName,
        deviceIdentifier = device.address,
        transport = "Bluetooth Classic (SPP)",
    )

    private fun hasPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        val knownNameHints = listOf("OBD", "ELM", "V-LINK", "VLINK", "VGATE", "KONNWEI", "VEEPEAK", "BAFX", "SCAN")
    }
}

/**
 * Lists paired Bluetooth Classic devices and filters likely OBD adapters.
 *
 * We deliberately show *all* bonded devices (some adapters have opaque names) but sort plausible
 * OBD adapters first and label the rest as "possible", so the user can always choose manually.
 */
class BluetoothClassicDiscovery(private val context: Context) {

    @SuppressLint("MissingPermission")
    fun listBondedDevices(): List<DiscoveredAdapter> {
        if (!hasConnectPermission()) return emptyList()
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return emptyList()
        val adapter: BluetoothAdapter = manager.adapter ?: return emptyList()
        return adapter.bondedDevices.orEmpty().mapNotNull { device ->
            val name = try {
                device.name
            } catch (t: SecurityException) {
                null
            } ?: "Unknown device"
            DiscoveredAdapter(
                id = device.address,
                name = name,
                detail = device.address,
                mode = ConnectionMode.BLUETOOTH_CLASSIC,
                bonded = true,
                profile = AdapterProfile.matchingName(name),
            )
        }.sortedByDescending { looksLikeObd(it.name) }
    }

    private fun looksLikeObd(name: String): Boolean =
        BluetoothClassicAdapter.knownNameHints.any { name.uppercase().contains(it) }

    private fun hasConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun findDevice(address: String): BluetoothDevice? {
        if (!hasConnectPermission()) return null
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return null
        return try {
            manager.adapter?.getRemoteDevice(address)
        } catch (t: IllegalArgumentException) {
            null
        }
    }
}
