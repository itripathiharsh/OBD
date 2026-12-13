package com.autopilot.obd.communication.adapter

import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.core.logging.DiagnosticLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.TimeoutCancellationException
import java.io.InputStream
import java.io.OutputStream

/**
 * Shared implementation for any byte-stream OBD adapter (Bluetooth SPP, Wi-Fi TCP, USB CDC).
 *
 * Key protocol detail: an ELM327 terminates every reply with the `>` prompt. We therefore read
 * continuously into a buffer and only complete a command when `>` arrives, which is far more
 * reliable than sleeping and hoping all bytes arrived — clone adapters vary hugely in timing.
 *
 * The read loop runs on [Dispatchers.IO] and is cancelled on disconnect. A broken pipe flips state
 * to DISCONNECTED so the health monitor can trigger recovery.
 */
abstract class StreamObdAdapter(
    final override val id: String,
    final override val displayName: String,
    final override val modeLabel: String,
    protected val commandTerminator: String = "\r",
) : ObdAdapter {

    private val _state = MutableStateFlow(com.autopilot.obd.core.common.ConnectionState.DISCONNECTED)
    private var scope: CoroutineScope? = null
    private var readerJob: Job? = null
    private val responseChannel = Channel<String>(Channel.BUFFERED)
    private val buffer = StringBuilder()
    private val writeLock = Any()

    @Volatile
    protected var input: InputStream? = null

    @Volatile
    protected var output: OutputStream? = null

    @Volatile
    override var isOpen: Boolean = false
        protected set

    override fun connectionState(): StateFlow<com.autopilot.obd.core.common.ConnectionState> = _state.asStateFlow()

    protected fun updateState(state: com.autopilot.obd.core.common.ConnectionState) {
        _state.value = state
    }

    /** Opens the underlying transport and returns its streams. */
    protected abstract suspend fun openStreams(): Pair<InputStream, OutputStream>

    /** Closes the transport. Must tolerate being called when already closed. */
    protected abstract suspend fun closeStreams()

    override suspend fun connect() {
        if (isOpen) return
        updateState(com.autopilot.obd.core.common.ConnectionState.CONNECTING)
        try {
            val (i, o) = openStreams()
            input = i
            output = o
            isOpen = true
            val s = CoroutineScope(Dispatchers.IO + SupervisorJob())
            scope = s
            readerJob = s.launch { readLoop(i) }
            updateState(com.autopilot.obd.core.common.ConnectionState.CONNECTED)
            DiagnosticLog.i("Adapter", "Connected to $displayName ($endpointDescription)")
        } catch (t: Throwable) {
            isOpen = false
            updateState(com.autopilot.obd.core.common.ConnectionState.ERROR)
            DiagnosticLog.e("Adapter", "Connect failed for $displayName", t)
            throw ObdException(
                when (t) {
                    is SecurityException -> ObdError.PermissionDenied(t.message ?: "bluetooth")
                    is java.io.IOException -> ObdError.Transport("Could not open adapter connection: ${t.message}", t.message)
                    else -> ObdError.Transport(t.message ?: "Unknown connection failure")
                },
                t,
            )
        }
    }

    override suspend fun disconnect() {
        isOpen = false
        // Close first: a blocked read cannot be cancelled, it only returns once its stream is closed.
        try {
            closeStreams()
        } catch (t: Throwable) {
            DiagnosticLog.w("Adapter", "Error while closing transport: ${t.message}")
        }
        readerJob?.cancel()
        withTimeoutOrNull(1_000) { readerJob?.join() }
        readerJob = null
        input = null
        output = null
        scope?.cancel()
        scope = null
        while (responseChannel.tryReceive().isSuccess) { /* drain */ }
        updateState(com.autopilot.obd.core.common.ConnectionState.DISCONNECTED)
        DiagnosticLog.i("Adapter", "Disconnected from $displayName")
    }

    private suspend fun readLoop(stream: InputStream) {
        val chunk = ByteArray(1024)
        try {
            while (isOpen) {
                val read = try {
                    stream.read(chunk)
                } catch (_: java.net.SocketTimeoutException) {
                    continue // a quiet link is not a broken one; sendCommand has its own timeout
                }
                if (read <= 0) {
                    if (read < 0) break
                    continue
                }
                val text = String(chunk, 0, read, Charsets.US_ASCII)
                synchronized(buffer) {
                    buffer.append(text)
                    var index = buffer.indexOf(">")
                    while (index >= 0) {
                        val response = buffer.substring(0, index)
                        buffer.delete(0, index + 1)
                        responseChannel.trySend(response)
                        index = buffer.indexOf(">")
                    }
                    // Guard against adapters that never emit a prompt: cap the buffer.
                    if (buffer.length > 8192) {
                        responseChannel.trySend(buffer.toString())
                        buffer.clear()
                    }
                }
            }
        } catch (t: Throwable) {
            if (isOpen) {
                DiagnosticLog.w("Adapter", "Read loop ended: ${t.message}")
            }
        } finally {
            if (isOpen) {
                isOpen = false
                updateState(com.autopilot.obd.core.common.ConnectionState.DISCONNECTED)
                responseChannel.trySend("\u0000DISCONNECTED")
            }
        }
    }

    override suspend fun sendCommand(command: String): String {
        if (!isOpen) throw ObdException(ObdError.NotConnected("$displayName is not connected"))
        val stream = output ?: throw ObdException(ObdError.NotConnected("No output stream"))
        while (responseChannel.tryReceive().isSuccess) { /* clear stale replies */ }
        withContext(Dispatchers.IO) {
            synchronized(writeLock) {
                stream.write((command + commandTerminator).toByteArray(Charsets.US_ASCII))
                stream.flush()
            }
        }
        return try {
            withTimeout(8_000) {
                val response = responseChannel.receive()
                if (response.startsWith("\u0000DISCONNECTED")) {
                    throw ObdException(ObdError.NotConnected("Adapter disconnected while waiting for a reply"))
                }
                response
            }
        } catch (t: TimeoutCancellationException) {
            throw ObdException(ObdError.Timeout(command, "No prompt character received within 8 s"))
        } catch (t: java.io.IOException) {
            isOpen = false
            updateState(com.autopilot.obd.core.common.ConnectionState.DISCONNECTED)
            throw ObdException(ObdError.Transport("Connection lost: ${t.message}"), t)
        }
    }

    /** Small settle delay used after opening a socket so the adapter is ready. */
    protected suspend fun settle(ms: Long = 300) = delay(ms)
}
