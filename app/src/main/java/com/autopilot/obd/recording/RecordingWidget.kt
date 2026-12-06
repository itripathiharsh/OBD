package com.autopilot.obd.recording

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.autopilot.obd.MainActivity
import com.autopilot.obd.R
import com.autopilot.obd.di.ServiceLocator
import kotlinx.coroutines.launch

/**
 * Home-screen widget: shows connection and recording state, with one Start/Stop button.
 * Built on RemoteViews so it needs no extra library.
 */
class RecordingWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_TOGGLE) return
        val container = ServiceLocator.container(context)
        val pending = goAsync()
        container.applicationScope.launch {
            try {
                if (container.recordingManager.state.value.active) {
                    container.recordingManager.stop()
                } else if (container.sessionController.connectionState.value.isConnected) {
                    container.sessionController.startRecording()
                } else {
                    context.startActivity(
                        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                refresh(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.autopilot.obd.widget.TOGGLE"

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, RecordingWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val container = ServiceLocator.container(context)
            val rec = container.recordingManager.state.value
            val session = container.sessionController.session.value
            val connected = container.sessionController.connectionState.value.isConnected

            val views = RemoteViews(context.packageName, R.layout.widget_recording)
            val vehicle = session.vehicle?.name ?: "No vehicle"
            views.setTextViewText(R.id.widget_vehicle, vehicle)
            when {
                rec.active -> {
                    views.setTextViewText(R.id.widget_status, "Recording")
                    views.setViewVisibility(R.id.widget_timer, View.VISIBLE)
                    val base = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - rec.startedAtMs)
                    views.setChronometer(R.id.widget_timer, base, null, true)
                    views.setTextViewText(R.id.widget_button, "Stop")
                    views.setInt(R.id.widget_button, "setBackgroundResource", R.drawable.widget_button_stop)
                    views.setImageViewResource(R.id.widget_dot, R.drawable.widget_dot_red)
                }
                connected -> {
                    views.setTextViewText(R.id.widget_status, if (session.isDemo) "Connected · demo" else "Connected")
                    views.setViewVisibility(R.id.widget_timer, View.GONE)
                    views.setTextViewText(R.id.widget_button, "Record")
                    views.setInt(R.id.widget_button, "setBackgroundResource", R.drawable.widget_button_start)
                    views.setImageViewResource(R.id.widget_dot, R.drawable.widget_dot_green)
                }
                else -> {
                    views.setTextViewText(R.id.widget_status, "Not connected")
                    views.setViewVisibility(R.id.widget_timer, View.GONE)
                    views.setTextViewText(R.id.widget_button, "Open")
                    views.setInt(R.id.widget_button, "setBackgroundResource", R.drawable.widget_button_start)
                    views.setImageViewResource(R.id.widget_dot, R.drawable.widget_dot_grey)
                }
            }
            val toggle = PendingIntent.getBroadcast(
                context, 0, Intent(context, RecordingWidget::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_button, toggle)
            val open = PendingIntent.getActivity(
                context, 1, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            manager.updateAppWidget(ids, views)
        }
    }
}
