package com.autopilot.obd.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.autopilot.obd.di.AppContainer

class AutoPilotViewModelFactory(
    private val container: AppContainer,
    private val context: Context? = null,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return AutoPilotViewModel(
            container = container,
            appContext = (context ?: container.applicationContext).applicationContext,
        ) as T
    }
}
