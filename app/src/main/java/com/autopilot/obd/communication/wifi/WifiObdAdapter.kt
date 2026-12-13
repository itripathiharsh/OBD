package com.autopilot.obd.communication.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.autopilot.obd.communication.adapter.AdapterProfile
import com.autopilot.obd.communication.adapter.StreamObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Wi-Fi (TCP) transport for ELM327 adapters.
 *
 * Most Wi-Fi ELM327 units create an access point (often 192.168.0.10) and listen on TCP 35000.
 * The host and port are user-configurable because clone firmware does differ; we never silently
 * assume a specific IP.
 */
class WifiObdAdapter(
    private val context: Context,
    private val host: String,
    private val port: Int = 35000,
    private val connectTimeoutMs: Int = 8_000,
) : StreamObdAdapter(
    id = "tcp://$host:$port",
    displayName = "Wi-Fi ELM327 ($host:$port)",
    modeLabel = "Wi-Fi (TCP)",
) {
    private var socket: Socket? = null

    override var endpointDescription: String = "$host:$port"
        internal set

    override suspend fun openStreams(): Pair<InputStream, OutputStream> = withContext(Dispatchers.IO) {
        val normalisedHost = host.trim()
        if (normalisedHost.isEmpty()) throw ObdException(ObdError.Validation("Enter the adapter's IP address."))
        if (port !in 1..65535) throw ObdException(ObdError.Validation("Port must be between 1 and 65535."))

        val created = Socket()
        try {
            created.tcpNoDelay = true
            wifiNetwork(context, host)?.let { runCatching { it.bindSocket(created) } }
            created.connect(InetSocketAddress(normalisedHost, port), connectTimeoutMs)
            created.soTimeout = 12_000
        } catch (t: TimeoutCancellationException) {
            runCatching { created.close() }
            throw ObdException(ObdError.Transport("Connection to $normalisedHost:$port timed out."), t)
        } catch (t: Throwable) {
            runCatching { created.close() }
            throw ObdException(
                ObdError.Transport(
                    "Could not reach $normalisedHost:$port. Join the adapter's Wi-Fi network first.",
                    t.message,
                ),
                t,
            )
        }
        socket = created
        settle(250)
        created.inputStream to created.outputStream
    }

    override suspend fun closeStreams() {
        withContext(Dispatchers.IO) {
            runCatching { socket?.close() }
            socket = null
        }
    }

    override suspend fun getAdapterInfo(): AdapterInfo = AdapterInfo(
        name = "Wi-Fi ELM327",
        deviceIdentifier = endpointDescription,
        transport = "Wi-Fi TCP",
    )
}

/**
 * The adapter's Wi-Fi has no internet, so Android may keep mobile data as the default route.
 * Sockets are tied to Wi-Fi so they reach the adapter anyway.
 */
private fun wifiNetwork(context: Context, host: String): android.net.Network? {
    if (host.trim().startsWith("127.")) return null
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
    @Suppress("DEPRECATION")
    return cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
}

/** Detects whether we appear to be joined to a Wi-Fi OBD adapter's access point. */
class WifiStateInspector(private val context: Context) {

    data class State(val connectedSsid: String?, val isWifi: Boolean, val looksLikeAdapterAp: Boolean)

    fun inspect(): State {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val ssid = if (isWifi) currentSsid() else null
        val looksLikeAdapter = ssid?.uppercase()?.let { name ->
            listOf("OBD", "ELM", "WIFI", "V-LINK", "VGATE", "KONNWEI").any { name.contains(it) }
        } ?: false
        return State(ssid, isWifi, looksLikeAdapter)
    }

    @Suppress("DEPRECATION")
    private fun currentSsid(): String? {
        return runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val info = wm.connectionInfo
            info.ssid?.trim('"')
        }.getOrNull()?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }

    suspend fun testTcp(host: String, port: Int, timeoutMs: Int = 5_000): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { socket ->
                wifiNetwork(context, host)?.let { runCatching { it.bindSocket(socket) } }
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            true
        }.getOrDefault(false)
    }

    companion object {
        val commonDefaults = listOf(
            "192.168.0.10" to 35000,
            "192.168.1.5" to 35000,
            "192.168.4.1" to 35000,
            "10.0.0.1" to 35000,
        )
    }
}
