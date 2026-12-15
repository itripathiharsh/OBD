package com.autopilot.obd.communication.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.autopilot.obd.communication.adapter.AdapterProfile
import com.autopilot.obd.communication.adapter.BleWriteType
import com.autopilot.obd.communication.adapter.DiscoveredAdapter
import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.core.logging.DiagnosticLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import java.util.UUID

/**
 * BLE transport for ELM327 adapters.
 *
 * GATT layouts differ between vendors, so the adapter has a configurable [AdapterProfile] and can
 * also fall back to **auto-discovery**: it looks for a writable characteristic and a notifying
 * characteristic on the first available service. This means unknown clones usually work without the
 * user having to guess UUIDs, while profiles remain available for tricky units.
 *
 * Flow control: many BLE ELM327 modules accept ~20-byte writes and reply in notifications. We write
 * in MTU-sized chunks, wait for the write callback, and assemble notifications until the `>` prompt.
 */
class BleObdAdapter(
    private val context: Context,
    private val deviceAddress: String,
    private var profile: AdapterProfile = AdapterProfile.GENERIC_BLE,
    deviceName: String? = null,
) : ObdAdapter {

    override val id: String = deviceAddress
    override val displayName: String = deviceName?.takeIf { it.isNotBlank() } ?: "BLE adapter $deviceAddress"
    override val modeLabel: String = "Bluetooth LE"
    override var isOpen: Boolean = false
        private set

    override var endpointDescription: String = deviceAddress
        private set

    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    private val responseChannel = Channel<String>(Channel.BUFFERED)
    private val writeMutex = Mutex()
    @Volatile private var negotiatedChunk = 20
    private val buffer = StringBuilder()

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var writeChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var notifyChar: BluetoothGattCharacteristic? = null

    private var ready = CompletableDeferred<Unit>()

    override fun connectionState(): StateFlow<ConnectionState> = _state.asStateFlow()

    @SuppressLint("MissingPermission")
    override suspend fun connect() {
        if (!hasPermissions()) throw ObdException(ObdError.PermissionDenied("BLUETOOTH_CONNECT"))
        if (isOpen) return
        _state.value = ConnectionState.CONNECTING
        ready = CompletableDeferred()
        val manager = context.getSystemService(BluetoothManager::class.java)
            ?: throw ObdException(ObdError.UnsupportedHardware("Bluetooth is not available on this device."))
        val adapter = manager.adapter ?: throw ObdException(ObdError.UnsupportedHardware("Bluetooth is not available."))
        if (!adapter.isEnabled) throw ObdException(ObdError.Transport("Bluetooth is switched off."))

        val device = try {
            adapter.getRemoteDevice(deviceAddress)
        } catch (t: IllegalArgumentException) {
            throw ObdException(ObdError.Transport("Invalid BLE address $deviceAddress"), t)
        }

        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, callback, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }

        try {
            withTimeout(15_000) { ready.await() }
        } catch (t: TimeoutCancellationException) {
            disconnectInternal()
            throw ObdException(ObdError.Timeout("BLE connect", "GATT did not become ready within 15 s"))
        }
        isOpen = true
        _state.value = ConnectionState.CONNECTED
        endpointDescription = "$deviceAddress · ${profile.displayName}"
        DiagnosticLog.i("BLE", "Connected to $displayName using ${profile.displayName}")
    }

    override suspend fun disconnect() {
        isOpen = false
        disconnectInternal()
        _state.value = ConnectionState.DISCONNECTED
    }

    @SuppressLint("MissingPermission")
    private fun disconnectInternal() {
        runCatching { notifyChar?.let { c -> gatt?.setCharacteristicNotification(c, false) } }
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        writeChar = null
        notifyChar = null
        negotiatedChunk = 20
        buffer.clear()
    }

    /**
     * Writes [command] and waits for the adapter's `>` prompt.
     *
     * Some BLE modules never emit `>` reliably. We keep an inactivity timeout as a fallback and
     * return whatever has arrived, letting the ELM327 parser classify it.
     */
    @SuppressLint("MissingPermission")
    override suspend fun sendCommand(command: String): String {
        val characteristic = writeChar ?: throw ObdException(ObdError.NotConnected("BLE characteristic not ready"))
        val g = gatt ?: throw ObdException(ObdError.NotConnected("GATT not connected"))
        while (responseChannel.tryReceive().isSuccess) { /* drain stale */ }
        buffer.clear()

        val payload = (command + profile.commandTerminator).toByteArray(Charsets.US_ASCII)
        writeMutex.withLock {
            val chunkSize = negotiatedChunk
            var offset = 0
            while (offset < payload.size) {
                val end = minOf(offset + chunkSize, payload.size)
                val chunk = payload.copyOfRange(offset, end)
                val ok = writeChunk(g, characteristic, chunk)
                if (!ok) throw ObdException(ObdError.Transport("BLE write failed"))
                offset = end
                if (offset < payload.size) kotlinx.coroutines.delay(10)
            }
        }

        return try {
            withTimeout(profile.timeoutMs + 4_000) {
                while (true) {
                    val chunk = responseChannel.receive()
                    if (chunk == DISCONNECTED) throw ObdException(ObdError.NotConnected("BLE link dropped"))
                    buffer.append(chunk)
                    if (buffer.contains(">")) {
                        val text = buffer.toString().substringBefore(">")
                        buffer.clear()
                        return@withTimeout text
                    }
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } catch (t: TimeoutCancellationException) {
            val partial = buffer.toString()
            buffer.clear()
            if (partial.isNotBlank()) {
                DiagnosticLog.w("BLE", "No prompt from adapter; returning partial response")
                partial
            } else {
                throw ObdException(ObdError.Timeout(command, "BLE notification timeout"))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeChunk(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, data: ByteArray): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                characteristic,
                data,
                writeType(characteristic),
            ) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = writeType(characteristic)
            @Suppress("DEPRECATION")
            characteristic.value = data
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    private fun writeType(c: BluetoothGattCharacteristic): Int =
        chooseWriteType(c.properties, preferNoResponse = profile.writeType == BleWriteType.NO_RESPONSE)

    override suspend fun getAdapterInfo(): AdapterInfo = AdapterInfo(
        name = displayName,
        deviceIdentifier = deviceAddress,
        transport = "Bluetooth LE",
        notes = listOf(profile.displayName, profile.notes),
    )

    private val callback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    // Negotiate MTU once per connection, then discover services (see onMtuChanged).
                    val asked = runCatching { gatt.requestMtu(185) }.getOrDefault(false)
                    if (!asked) gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    isOpen = false
                    _state.value = if (status == BluetoothGatt.GATT_SUCCESS) ConnectionState.DISCONNECTED else ConnectionState.ERROR
                    if (!ready.isCompleted) ready.completeExceptionally(ObdException(ObdError.Transport("BLE disconnected during setup")))
                    responseChannel.trySend(DISCONNECTED)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ready.completeExceptionally(ObdException(ObdError.Protocol("GATT service discovery failed ($status)")))
                return
            }
            val resolved = resolveCharacteristics(gatt)
            if (resolved == null) {
                ready.completeExceptionally(
                    ObdException(
                        ObdError.UnsupportedHardware(
                            "This BLE adapter does not expose a usable serial characteristic. " +
                                "Try selecting a different adapter profile in connection settings.",
                        ),
                    ),
                )
                return
            }
            val (write, notify) = resolved
            writeChar = write
            notifyChar = notify
            gatt.setCharacteristicNotification(notify, true)
            val descriptor = notify.getDescriptor(CLIENT_CONFIG_UUID)
            if (descriptor != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(descriptor)
                }
            } else {
                ready.complete(Unit)
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == CLIENT_CONFIG_UUID && !ready.isCompleted) {
                ready.complete(Unit)
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            responseChannel.trySend(String(value, Charsets.US_ASCII))
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            responseChannel.trySend(String(value, Charsets.US_ASCII))
        }

        @SuppressLint("MissingPermission") // only reached on a connection opened with the permission
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            DiagnosticLog.d("BLE", "MTU negotiated: $mtu (status $status)")
            if (status == BluetoothGatt.GATT_SUCCESS) negotiatedChunk = (mtu - 3).coerceIn(20, 180)
            gatt.discoverServices()
        }
    }

    /**
     * Chooses characteristics:
     *  1. the profile's explicit UUIDs when present on the device,
     *  2. otherwise the first service exposing both a writable and a notifying characteristic.
     */
    @SuppressLint("MissingPermission")
    private fun resolveCharacteristics(gatt: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        if (profile.serviceUuid != null && profile.writeCharUuid != null && profile.notifyCharUuid != null) {
            val service = gatt.getService(UUID.fromString(profile.serviceUuid))
            if (service != null) {
                val write = service.getCharacteristic(UUID.fromString(profile.writeCharUuid))
                val notify = service.getCharacteristic(UUID.fromString(profile.notifyCharUuid))
                if (write != null && notify != null) return write to notify
            }
            DiagnosticLog.w("BLE", "Profile ${profile.key} UUIDs not found; falling back to auto-discovery")
        }

        for (service in gatt.services) {
            val characteristics = service.characteristics ?: continue
            val notify = characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            }
            val write = characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            }
            if (notify != null && write != null) {
                DiagnosticLog.i("BLE", "Auto-discovered serial profile in service ${service.uuid}")
                return write to notify
            }
        }
        return null
    }

    private fun hasPermissions(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val connect = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val scan = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        return connect && scan
    }

    companion object {
        private const val DISCONNECTED = "\u0000DISCONNECTED"

        /**
         * What the characteristic itself allows decides first; the profile only chooses when it allows
         * both. Using the wrong kind makes Android drop the write, and the adapter looks dead.
         */
        fun chooseWriteType(properties: Int, preferNoResponse: Boolean): Int {
            val withResponse = properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
            val without = properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
            val noResponse = if (withResponse == without) preferNoResponse else without
            return if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        private val CLIENT_CONFIG_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

/** BLE scanner that surfaces name, address and RSSI, flagging likely OBD adapters. */
class BleScanner(private val context: Context) {

    private var callback: ScanCallback? = null

    @SuppressLint("MissingPermission")
    fun start(onFound: (DiscoveredAdapter) -> Unit, onError: (String) -> Unit, durationMs: Long = 15_000) {
        if (!hasScanPermission()) {
            onError("Bluetooth scan permission is required to find BLE adapters.")
            return
        }
        val manager = context.getSystemService(BluetoothManager::class.java)
        val scanner = manager?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            onError("BLE scanning is not available on this device.")
            return
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val existing = callback
        if (existing != null) {
            runCatching { scanner.stopScan(existing) }
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name
                val profile = name?.let { AdapterProfile.matchingName(it) } ?: AdapterProfile.GENERIC_BLE
                onFound(
                    DiscoveredAdapter(
                        id = result.device.address,
                        name = name?.takeIf { it.isNotBlank() } ?: "Unnamed BLE device",
                        detail = "${result.device.address} · RSSI ${result.rssi} dBm",
                        mode = ConnectionMode.BLE,
                        rssi = result.rssi,
                        profile = profile,
                    ),
                )
            }

            override fun onScanFailed(errorCode: Int) {
                onError("BLE scan failed (code $errorCode). Check Bluetooth and permissions.")
            }
        }
        callback = cb
        scanner.startScan(null, settings, cb)
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!hasScanPermission()) return
        val cb = callback ?: return
        runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(cb)
        }
        callback = null
    }

    private fun hasScanPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED
    }
}
