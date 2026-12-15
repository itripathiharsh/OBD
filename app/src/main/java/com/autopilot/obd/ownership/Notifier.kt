package com.autopilot.obd.ownership

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.autopilot.obd.MainActivity
import com.autopilot.obd.R
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Alerts the user cares about while the app is closed: service and document reminders, and new fault codes.
 * Each opens the screen it is about.
 */
object Notifier {
    const val CHANNEL_REMINDERS = "reminders"
    const val CHANNEL_FAULTS = "faults"
    const val EXTRA_ROUTE = "open_route"

    /** A screen a notification asked to open; the navigation host consumes it. */
    val pendingRoute = MutableStateFlow<String?>(null)

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_REMINDERS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_REMINDERS, "Service and document reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Oil change, PUC, insurance and other items coming due"
                },
            )
        }
        if (nm.getNotificationChannel(CHANNEL_FAULTS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_FAULTS, "New fault codes", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A new fault code or the check-engine light, seen while connected"
                },
            )
        }
    }

    fun post(context: Context, channel: String, id: Int, title: String, text: String, route: String) {
        if (!canPost(context)) return
        channels(context)
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_ROUTE, route),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (channel == CHANNEL_FAULTS) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java)?.notify(id, notification) }
    }
}
