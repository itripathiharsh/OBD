package com.autopilot.obd

import android.app.Application
import com.autopilot.obd.core.logging.DiagnosticLog
import com.autopilot.obd.di.ServiceLocator

class AutoPilotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.markProcessStart()
        ServiceLocator.initialise(this)
    }
}
