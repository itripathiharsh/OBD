package com.autopilot.obd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.autopilot.obd.di.ServiceLocator
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.AutoPilotViewModelFactory
import com.autopilot.obd.ui.navigation.AutoPilotRoot
import com.autopilot.obd.ui.theme.AutoPilotTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AutoPilotViewModel = viewModel(
                factory = AutoPilotViewModelFactory(ServiceLocator.container(this.applicationContext)),
            )
            val themeMode by vm.themeMode.collectAsState()
            AutoPilotTheme(themeMode = themeMode) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AutoPilotRoot(vm)
                }
            }
        }
    }
}
