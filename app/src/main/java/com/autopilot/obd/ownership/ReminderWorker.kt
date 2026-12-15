package com.autopilot.obd.ownership

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.autopilot.obd.di.ServiceLocator
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Checks service and document reminders once a day, also when the app is closed. Android decides the exact
 * time (it batches background work to save battery), so a reminder can arrive some hours later than midnight.
 */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = ServiceLocator.container(applicationContext)
        val vehicles = runCatching { container.vehicleRepository.observeVehicles().first() }.getOrDefault(emptyList())
        runCatching { container.ownership.checkReminders(vehicles.filter { !it.isDemo }) }
        return Result.success()
    }

    companion object {
        private const val NAME = "service-reminders"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS).build()
            runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request) }
        }
    }
}
