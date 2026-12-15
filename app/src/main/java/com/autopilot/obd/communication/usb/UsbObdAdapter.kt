package com.autopilot.obd.communication.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.autopilot.obd.communication.adapter.AdapterProfile
import com.autopilot.obd.communication.adapter.DiscoveredAdapter
import com.autopilot.obd.communication.adapter.StreamObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.core.logging.DiagnosticLog
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

/**
 * ELM327 over USB OTG.
 *
 * Android has no serial driver of its own, so the USB-to-serial chip inside the adapter is driven with the
 * open-source usb-serial-for-android library (MIT): FTDI, CH340/CH341, CP210x, Prolific PL2303 and CDC-ACM.
 * These cover nearly all USB ELM327 cables.
 *
 * The chip's serial speed is not reported over USB, and ELM327 cables are sold at 38400 (the ELM327 default),
 * 115200, 9600 or 230400 baud. Each is tried with "ATI" until the reply contains "ELM" or a prompt.
 */
class UsbObdAdapter(
    private val context: Context,
    private val device: UsbDevice,
) : StreamObdAdapter(
    id = "usb:${device.deviceId}",
    displayName = device.productName ?: device.deviceName ?: "USB OBD adapter",
    modeLabel = "USB OTG",
) {
    private var port: UsbSerialPort? = null
    private var baud: Int? = null
    private var chip: String = vendorName(device.vendorId)

    override var endpointDescription: String = "VID %04X PID %04X".format(device.vendorId, device.productId)
        private set

    override suspend fun openStreams(): Pair<InputStream, OutputStream> = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(UsbManager::class.java)
            ?: throw ObdException(ObdError.UnsupportedHardware("This phone has no USB host support.", null))
        if (!manager.hasPermission(device)) {
            throw ObdException(ObdError.Transport("USB access was not allowed. Plug the adapter in again and tap Allow."))
        }
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
            ?: throw ObdException(
                ObdError.UnsupportedHardware(
                    "This USB device is not a serial adapter the app can drive (${vendorName(device.vendorId)}). " +
                        "Supported chips: FTDI, CH340/CH341, CP210x, PL2303 and CDC-ACM.",
                    describeInterfaces(device),
                ),
            )
        chip = driver.javaClass.simpleName.removeSuffix("SerialDriver")
        val connection = manager.openDevice(driver.device)
            ?: throw ObdException(ObdError.Transport("Could not open the USB device. Unplug it and plug it in again."))
        val p = driver.ports.first()
        try {
            p.open(connection)
            runCatching { p.dtr = true }
            runCatching { p.rts = true }
            val found = BAUD_RATES.firstOrNull { rate -> answersAt(p, rate) }
                ?: throw ObdException(
                    ObdError.Transport(
                        "The USB adapter did not answer at any common speed (${BAUD_RATES.joinToString()} baud). " +
                            "It may not be an ELM327, or it needs the car's power: plug it into the car first.",
                    ),
                )
            baud = found
            port = p
            endpointDescription = "$chip · $found baud · VID %04X PID %04X".format(device.vendorId, device.productId)
            DiagnosticLog.i("USB", "Opened $chip at $found baud")
            PortInput(p) to PortOutput(p)
        } catch (t: Throwable) {
            runCatching { p.close() }
            throw t
        }
    }

    /** Sends "ATI" at [rate] and checks the reply looks like an ELM327. */
    private fun answersAt(p: UsbSerialPort, rate: Int): Boolean {
        p.setParameters(rate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        runCatching { p.purgeHwBuffers(true, true) }
        // A lone CR first ends any half-received garbage from the previous speed.
        runCatching { p.write("\r".toByteArray(), 300) }
        Thread.sleep(150)
        drain(p, 150)
        p.write("ATI\r".toByteArray(), 500)
        val reply = drain(p, 1_500, stopAtPrompt = true)
        DiagnosticLog.d("USB", "Probe $rate baud: ${reply.trim().take(40)}")
        return reply.contains("ELM", ignoreCase = true) || reply.contains("STN", ignoreCase = true) || reply.contains("OBD", ignoreCase = true)
    }

    private fun drain(p: UsbSerialPort, forMs: Long, stopAtPrompt: Boolean = false): String {
        val out = StringBuilder()
        val buf = ByteArray(256)
        val until = System.currentTimeMillis() + forMs
        while (System.currentTimeMillis() < until) {
            val n = runCatching { p.read(buf, 100) }.getOrDefault(0)
            if (n > 0) {
                out.append(String(buf, 0, n, Charsets.US_ASCII))
                if (stopAtPrompt && out.contains('>')) break
            }
        }
        return out.toString()
    }

    override suspend fun closeStreams() {
        withContext(Dispatchers.IO) {
            runCatching { port?.close() }
            port = null
        }
    }

    override suspend fun getAdapterInfo(): AdapterInfo = AdapterInfo(
        name = displayName,
        deviceIdentifier = endpointDescription,
        transport = "USB OTG",
        notes = listOfNotNull(baud?.let { "USB chip $chip at $it baud." }),
    )

    /** Blocking reads with a short timeout; 0 bytes means "nothing yet", which the read loop skips. */
    private class PortInput(private val p: UsbSerialPort) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) > 0) one[0].toInt() and 0xFF else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!p.isOpen) return -1
            // The library reads whole USB packets, so the buffer must hold at least one (64 bytes).
            val tmp = ByteArray(maxOf(len, 64))
            val n = try { p.read(tmp, 200) } catch (e: java.io.IOException) { if (!p.isOpen) return -1 else throw e }
            if (n <= 0) return 0
            val c = minOf(n, len)
            System.arraycopy(tmp, 0, b, off, c)
            return c
        }

        override fun close() { runCatching { p.close() } }
    }

    private class PortOutput(private val p: UsbSerialPort) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) = p.write(b.copyOfRange(off, off + len), 1_000)
        override fun close() { runCatching { p.close() } }
    }

    fun describeInterfaces(device: UsbDevice): String = buildString {
        append("${device.interfaceCount} interface(s): ")
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            append("[%d class=0x%02X] ".format(i, intf.interfaceClass))
        }
    }.trim()

    companion object {
        /** ELM327 default first, then the speeds USB cables are commonly set to. */
        val BAUD_RATES = listOf(38_400, 115_200, 9_600, 230_400, 500_000)

        /** True when the library has a driver for this device. */
        fun isSupported(device: UsbDevice): Boolean = UsbSerialProber.getDefaultProber().probeDevice(device) != null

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
                detail = "%s · VID %04X PID %04X%s".format(
                    UsbObdAdapter.vendorName(device.vendorId),
                    device.vendorId,
                    device.productId,
                    if (UsbObdAdapter.isSupported(device)) "" else " · not a supported serial chip",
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
        // Android writes the answer into the intent as an extra, so it must be mutable (explicit, by package).
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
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
