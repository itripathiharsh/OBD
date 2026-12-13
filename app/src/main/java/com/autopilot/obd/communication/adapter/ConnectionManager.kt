package com.autopilot.obd.communication.adapter

import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.ObdProtocol
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.core.errors.toObdError
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.obd.elm327.InitialisationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Orchestrates the whole adapter lifecycle:
 *
 *   connect transport -> run ELM327 init -> verify vehicle handshake -> read protocol -> discover PIDs
 *
 * Connection is only reported as CONNECTED after initialisation *and* a valid vehicle handshake, so
 * the UI never claims success for an adapter that is powered but not talking to a car.
 *
 * A health monitor watches the command queue; when the link dies it moves to RECONNECTING and retries
 * for a minute, then reports an error that the user can act on.
 */
class ConnectionManager(
    private val scope: CoroutineScope,
    private val retryForMs: Long = 60_000,
) {
    private val tag = "Connection"

    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ConnectionEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ConnectionEvent> = _events.asSharedFlow()

    var adapter: ObdAdapter? = null
        private set
    var client: Elm327Client? = null
        private set
    var initialisation: InitialisationResult? = null
        private set
    var protocol: ObdProtocol? = null
        private set

    private var healthJob: Job? = null
    private val connectionGeneration = AtomicInteger(0)

    val isConnected: Boolean get() = _state.value == ConnectionState.CONNECTED

    /**
     * Connects and initialises [newAdapter].
     *
     * On failure the adapter is closed and the state becomes ERROR with a user-facing message; no
     * half-initialised adapter is left behind.
     */
    suspend fun connect(
        newAdapter: ObdAdapter,
        timeouts: AdapterTimeouts = AdapterTimeouts(),
    ): InitialisationResult {
        disconnectInternal(notify = false)
        val generation = connectionGeneration.incrementAndGet()
        _state.value = ConnectionState.CONNECTING
        adapter = newAdapter
        val client = Elm327Client(newAdapter, com.autopilot.obd.obd.commands.CommandQueue(timeouts.commandTimeoutMs))
        this.client = client

        try {
            newAdapter.connect()
            _state.value = ConnectionState.INITIALISING
            val result = client.initialise()
            initialisation = result
            _state.value = ConnectionState.HANDSHAKING
            protocol = result.protocol

            val vehicleAlive = result.protocol != null || result.warnings.none { it.contains("No valid response") }
            if (result.protocol == null) {
                _state.value = ConnectionState.ERROR
                val reason = result.warnings.firstOrNull() ?: "The vehicle did not answer the OBD handshake."
                _events.tryEmit(ConnectionEvent.Failed(reason))
                throw ObdException(
                    ObdError.UnableToConnect("initialisation").let {
                        ObdError.Protocol(
                            "Connected to the adapter, but the vehicle did not respond. $reason",
                            it.detail,
                        )
                    },
                )
            }

            _state.value = ConnectionState.CONNECTED
            client.queue.resetStats()
            startHealthMonitor(generation)
            _events.tryEmit(ConnectionEvent.Connected(result))
            DiagnosticLog.i(tag, "Handshake OK: ${result.protocol?.name} (${result.initialisationTimeMs} ms)")
            return result
        } catch (t: Throwable) {
            // A timeout is a failed connection, not a cancelled one. A real cancellation must still
            // release the adapter, or the next attempt finds it busy.
            if (t is CancellationException && t !is TimeoutCancellationException) {
                withContext(NonCancellable) { runCatching { newAdapter.disconnect() } }
                if (generation == connectionGeneration.get()) _state.value = ConnectionState.DISCONNECTED
                throw t
            }
            val error = if (t is TimeoutCancellationException) ObdError.Timeout("connect") else (t as? ObdException)?.error ?: t.toObdError()
            _state.value = ConnectionState.ERROR
            runCatching { newAdapter.disconnect() }
            _events.tryEmit(ConnectionEvent.Failed(error.userMessage))
            DiagnosticLog.e(tag, "Connect failed", t)
            throw ObdException(error, t)
        }
    }

    /** Explicit user disconnect: no automatic reconnection afterwards. */
    suspend fun disconnect() {
        disconnectInternal(notify = true)
    }

    private suspend fun disconnectInternal(notify: Boolean) {
        connectionGeneration.incrementAndGet()
        healthJob?.cancel()
        healthJob = null
        val current = adapter
        runCatching { current?.disconnect() }
        adapter = null
        client = null
        initialisation = null
        protocol = null
        _state.value = ConnectionState.DISCONNECTED
        if (notify) _events.tryEmit(ConnectionEvent.Disconnected)
    }

    /**
     * Health monitor: polls the transport state and the queue stats. A transport that closes on its
     * own (ignition off, adapter unplugged) triggers bounded automatic reconnection.
     */
    private fun startHealthMonitor(generation: Int) {
        healthJob?.cancel()
        healthJob = scope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                delay(1_500)
                if (generation != connectionGeneration.get()) break
                val a = adapter ?: break
                if (!a.isOpen) {
                    consecutiveFailures++
                    if (consecutiveFailures >= 2) {
                        handleLinkLoss(generation, "Adapter link closed")
                        if (_state.value != ConnectionState.CONNECTED) break // gave up, or the user took over
                        consecutiveFailures = 0
                    }
                    continue
                }
                consecutiveFailures = 0
                val stats = client?.queue?.stats?.value
                if (stats != null && stats.timeouts > 0 && stats.failedPolls()) {
                    DiagnosticLog.w(tag, "Repeated command timeouts detected")
                }
            }
        }
    }

    private fun com.autopilot.obd.obd.commands.QueueStats.failedPolls(): Boolean =
        failures > 0 && completed + failures > 5 && failures * 2 > completed

    /**
     * Keeps trying for [retryForMs]. Cheap adapters restart when the engine cranks, so a drop of several
     * seconds is normal and must not end the trip or the recording. ERROR is reported once, at the end.
     */
    private suspend fun handleLinkLoss(generation: Int, reason: String) {
        if (generation != connectionGeneration.get()) return
        val a = adapter ?: return
        _state.value = ConnectionState.RECONNECTING
        val giveUpAt = System.nanoTime() + retryForMs * 1_000_000
        var attempt = 0
        while (System.nanoTime() < giveUpAt) {
            attempt++
            _events.tryEmit(ConnectionEvent.Reconnecting(attempt))
            DiagnosticLog.w(tag, "Link lost ($reason); attempt $attempt")
            delay(if (attempt <= 2) 1_200 else 3_000)
            if (generation != connectionGeneration.get()) return
            try {
                runCatching { a.disconnect() }
                a.connect()
                val c = client ?: return
                val result = c.initialise()
                if (generation != connectionGeneration.get()) return
                if (result.protocol != null) {
                    initialisation = result
                    protocol = result.protocol
                    _state.value = ConnectionState.CONNECTED
                    _events.tryEmit(ConnectionEvent.Reconnected(result))
                    return
                }
            } catch (t: Throwable) {
                if (t is CancellationException && t !is TimeoutCancellationException) throw t
                DiagnosticLog.w(tag, "Reconnect attempt failed: ${t.message}")
            }
        }
        if (generation != connectionGeneration.get()) return
        runCatching { a.disconnect() }
        _state.value = ConnectionState.ERROR
        _events.tryEmit(ConnectionEvent.Failed("Could not reconnect automatically. Please reconnect manually."))
    }

    fun currentProtocol(): ObdProtocol? = protocol ?: run {
        val c = client ?: return null
        protocol
    }
}

data class AdapterTimeouts(
    val commandTimeoutMs: Long = 4_000,
    val initialisationTimeoutMs: Long = 20_000,
)

sealed interface ConnectionEvent {
    data class Connected(val result: InitialisationResult) : ConnectionEvent
    data class Reconnected(val result: InitialisationResult) : ConnectionEvent
    data class Reconnecting(val attempt: Int) : ConnectionEvent
    data class Failed(val message: String) : ConnectionEvent
    data object Disconnected : ConnectionEvent
}
