package com.autopilot.obd.obd.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.autopilot.obd.MainActivity
import com.autopilot.obd.R
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps a real-car connection alive while the app is in the background, with one ongoing notification.
 *
 * - [ACTION_KEEP]: the user connected from the app. Runs until the connection ends.
 * - [ACTION_AUTO_START]: the phone joined the car's Bluetooth. Connects to the saved adapter, retrying while
 *   the adapter and the car wake up, then runs until the connection ends.
 * - [ACTION_CAR_GONE]: the phone left the car's Bluetooth. Disconnects a connection this service started
 *   (which saves the trip) and stops.
 */
class DriveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var connectJob: Job? = null
    private var watchJob: Job? = null
    private var startedByCar = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // With location allowed, the service also carries the GPS route of the trip. Android refuses the location
        // type when the app is in the background without "Allow all the time"; then it runs without it, and is
        // promoted again (ACTION_REFRESH) when the app is opened.
        val withLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && locationPermitted()) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else base
        val first = lastNotification ?: notification("Connecting to your car…", null)
        val started = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, first, withLocation) }
            .recoverCatching { if (withLocation != base) ServiceCompat.startForeground(this, NOTIFICATION_ID, first, base) else throw it }
        if (started.isFailure) {
            DiagnosticLog.w(TAG, "Could not run in the foreground: ${started.exceptionOrNull()?.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        val container = ServiceLocator.container(this)
        val session = container.sessionController
        when (intent?.action) {
            ACTION_REFRESH -> return START_NOT_STICKY
            ACTION_DISCONNECT -> scope.launch {
                session.disconnect()
                stopSelf()
            }
            ACTION_CAR_GONE -> scope.launch {
                connectJob?.cancel()
                if (startedByCar && !session.session.value.isDemo) {
                    DiagnosticLog.i(TAG, "Car Bluetooth gone: disconnecting and saving the trip")
                    session.disconnect()
                }
                stopSelf()
            }
            ACTION_AUTO_START -> {
                if (connectJob?.isActive == true) return START_NOT_STICKY
                if (isConnectedOrBusy(session.session.value.connectionState)) {
                    watch()
                    return START_NOT_STICKY
                }
                startedByCar = true
                connectJob = scope.launch { autoConnect() }
            }
            else -> watch()
        }
        return START_NOT_STICKY
    }

    private suspend fun autoConnect() {
        val container = ServiceLocator.container(this)
        val saved = container.autoConnector.saved()
        if (saved == null) {
            stopSelf()
            return
        }
        // The adapter is powered by the car and the engine computer may still be booting.
        delay(FIRST_TRY_DELAY_MS)
        for (attempt in 1..ATTEMPTS) {
            val state = container.sessionController.session.value.connectionState
            if (state == ConnectionState.CONNECTED) break
            if (isConnectedOrBusy(state)) { delay(RETRY_DELAY_MS); continue }
            update("Connecting to ${saved.name}… (try $attempt of $ATTEMPTS)", null)
            val result = container.autoConnector.connectSaved()
            if (result.isSuccess) break
            DiagnosticLog.w(TAG, "Automatic connect $attempt failed: ${result.exceptionOrNull()?.message}")
            if (attempt < ATTEMPTS) delay(RETRY_DELAY_MS)
        }
        if (container.sessionController.session.value.connectionState != ConnectionState.CONNECTED) {
            update("Could not reach ${saved.name}", "Open the app to connect by hand.")
            delay(4_000)
            stopSelf()
            return
        }
        watch()
    }

    /** Mirrors the connection in the notification and stops when it ends. */
    private fun watch() {
        if (watchJob?.isActive == true) return
        val session = ServiceLocator.container(this).sessionController
        watchJob = scope.launch {
            var wasConnected = false
            combine(session.session, session.tripActive) { s, trip -> Triple(s.connectionState, s.vehicle?.name, trip) }
                .distinctUntilChanged()
                .collect { (state, vehicle, trip) ->
                    when (state) {
                        ConnectionState.CONNECTED -> {
                            wasConnected = true
                            update(
                                if (trip) "Logging a trip" else "Connected to your car",
                                listOfNotNull(vehicle, if (trip) "Saved when the engine stops" else "A trip starts when the engine runs").joinToString(" · "),
                            )
                        }
                        ConnectionState.RECONNECTING -> update("Connection lost. Reconnecting…", vehicle)
                        ConnectionState.DISCONNECTED, ConnectionState.ERROR -> if (wasConnected || connectJob?.isActive != true) stopSelf()
                        else -> Unit
                    }
                }
        }
    }

    /** Last notification shown, so a refresh of the service type keeps the current text. */
    private var lastNotification: Notification? = null

    private fun update(title: String, text: String?) {
        runCatching {
            val n = notification(title, text)
            lastNotification = n
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
        }
    }

    private fun locationPermitted(): Boolean =
        ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun notification(title: String, text: String?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnect = PendingIntent.getService(
            this, 2, Intent(this, DriveService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, "Disconnect", disconnect)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Drive"
        const val ACTION_KEEP = "com.autopilot.obd.drive.KEEP"
        const val ACTION_AUTO_START = "com.autopilot.obd.drive.AUTO_START"
        const val ACTION_CAR_GONE = "com.autopilot.obd.drive.CAR_GONE"
        const val ACTION_DISCONNECT = "com.autopilot.obd.drive.DISCONNECT"
        /** Re-applies the service type, so location is added once the app is in the foreground. */
        const val ACTION_REFRESH = "com.autopilot.obd.drive.REFRESH"
        private const val CHANNEL_ID = "drive"
        private const val NOTIFICATION_ID = 4108
        private const val ATTEMPTS = 6
        private const val FIRST_TRY_DELAY_MS = 5_000L
        private const val RETRY_DELAY_MS = 20_000L

        /** True while the service runs in this process. Trip recordings then need no second notification. */
        @Volatile var running: Boolean = false
            private set

        fun start(context: Context, action: String): Boolean =
            runCatching { ContextCompat.startForegroundService(context, Intent(context, DriveService::class.java).setAction(action)) }
                .onFailure { DiagnosticLog.w(TAG, "Not started: ${it.message}") }
                .isSuccess

        private fun isConnectedOrBusy(state: ConnectionState): Boolean = state !in setOf(ConnectionState.DISCONNECTED, ConnectionState.ERROR)

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Connected to car", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Shown while the app is connected to your car"
                        setShowBadge(false)
                    },
                )
            }
        }
    }
}
