package com.autopilot.obd

import android.app.Application
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.di.ServiceLocator

class AutoPilotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.markProcessStart()
        com.autopilot.obd.core.logging.CrashReports.install(this)
        // A restore chosen before the restart is swapped in before anything opens the database.
        if (com.autopilot.obd.ownership.Backup.hasStaged(this)) com.autopilot.obd.ownership.Backup.applyStaged(this)
        ServiceLocator.initialise(this)
    }
}
