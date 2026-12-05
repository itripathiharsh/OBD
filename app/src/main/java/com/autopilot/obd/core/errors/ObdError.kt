package com.autopilot.obd.core.errors

/**
 * Every failure that can surface from the adapter / ECU path is modelled explicitly so the UI can
 * distinguish "adapter not connected" from "this vehicle simply does not support PID 0x5C".
 *
 * [userMessage] is what we show in the UI. [detail] carries technical context for the debug log and
 * is never displayed verbatim to the driver.
 */
sealed class ObdError(
    val code: String,
    val userMessage: String,
    val detail: String? = null,
    val recoverable: Boolean = true,
) {
    class NotConnected(detail: String? = null) :
        ObdError("E_NOT_CONNECTED", "No adapter connection. Pair or connect an OBD-II adapter first.", detail, true)

    class Timeout(val command: String, detail: String? = null) :
        ObdError("E_TIMEOUT", "The adapter did not answer in time.", detail ?: command, true)

    /** Adapter answered, but the ECU did not answer that request ("NO DATA"). */
    class NoData(val command: String) :
        ObdError("E_NO_DATA", "The vehicle did not return data for this parameter.", command, true)

    /** Adapter/ECU said "UNABLE TO CONNECT". Usually wrong protocol or ignition off. */
    class UnableToConnect(val command: String) :
        ObdError("E_UNABLE_TO_CONNECT", "Vehicle did not respond. Check ignition and adapter seating.", command, true)

    /** "BUS INIT: ... ERROR", "BUS ERROR" or "<DATA ERROR". */
    class BusError(val raw: String) :
        ObdError("E_BUS_ERROR", "Communication with the vehicle bus failed.", raw, true)

    /** Literal "?" response, ELM327 could not understand the command. */
    class UnsupportedCommand(val command: String) :
        ObdError("E_UNSUPPORTED", "The adapter rejected this command (clone firmware limitation).", command, true)

    /** "STOPPED" or "<RX ERROR" – the adapter cancelled a request. */
    class Stopped(val raw: String) :
        ObdError("E_STOPPED", "The adapter stopped the request.", raw, true)

    class Transport(val message: String, detail: String? = null) :
        ObdError("E_TRANSPORT", message, detail, true)

    class PermissionDenied(val permission: String) :
        ObdError("E_PERMISSION", "A required permission was not granted.", permission, false)

    class UnsupportedHardware(val message: String, detail: String? = null) :
        ObdError("E_UNSUPPORTED_HARDWARE", message, detail, false)

    class Protocol(val message: String, detail: String? = null) :
        ObdError("E_PROTOCOL", message, detail, true)

    class Validation(val message: String, detail: String? = null) :
        ObdError("E_VALIDATION", message, detail, false)

    class Unknown(val message: String, detail: String? = null) :
        ObdError("E_UNKNOWN", message, detail, true)

    /** True when the vehicle simply does not implement this request; the caller should mark it unsupported. */
    val isMissingCapability: Boolean
        get() = this is NoData || this is UnsupportedCommand
}

fun Throwable.toObdError(): ObdError = when (this) {
    is ObdException -> error
    is java.net.SocketTimeoutException -> ObdError.Timeout("socket", message)
    is java.io.IOException -> ObdError.Transport(message ?: "I/O error", message)
    is SecurityException -> ObdError.PermissionDenied(message ?: "unknown")
    else -> ObdError.Unknown(message ?: this::class.java.simpleName, stackTraceToString())
}

class ObdException(val error: ObdError, cause: Throwable? = null) : Exception(error.userMessage, cause)
