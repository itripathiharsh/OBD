package com.autopilot.obd

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.viewmodel.compose.viewModel
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.di.ServiceLocator
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.AutoPilotViewModelFactory
import com.autopilot.obd.ui.navigation.AutoPilotRoot
import com.autopilot.obd.ui.theme.AutoPilotTheme
import com.autopilot.obd.vehicle.profiles.ThemeMode

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        // A drive started by the car while the app was closed gets its GPS route from here on.
        if (com.autopilot.obd.obd.services.DriveService.running) {
            com.autopilot.obd.obd.services.DriveService.start(this, com.autopilot.obd.obd.services.DriveService.ACTION_REFRESH)
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openRequestedScreen(intent)
    }

    /** A reminder or fault notification names the screen to open. */
    private fun openRequestedScreen(intent: android.content.Intent?) {
        intent?.getStringExtra(com.autopilot.obd.ownership.Notifier.EXTRA_ROUTE)?.let {
            com.autopilot.obd.ownership.Notifier.pendingRoute.value = it
            intent.removeExtra(com.autopilot.obd.ownership.Notifier.EXTRA_ROUTE)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not when a notification asks for a screen or a drive is already running: then the user wants that screen at once.
        val playOpening = savedInstanceState == null &&
            intent?.hasExtra(com.autopilot.obd.ownership.Notifier.EXTRA_ROUTE) != true &&
            !com.autopilot.obd.obd.services.DriveService.running &&
            com.autopilot.obd.ui.opening.openingAllowed(this)
        if (savedInstanceState == null) openRequestedScreen(intent)
        enableEdgeToEdge()
        setContent {
            val vm: AutoPilotViewModel = viewModel(
                factory = AutoPilotViewModelFactory(ServiceLocator.container(this.applicationContext)),
            )
            val themeMode by vm.themeMode.collectAsState()
            val settings by vm.settings.collectAsState()
            val connection by vm.connectionState.collectAsState()
            val session by vm.sessionState.collectAsState()
            var opening by rememberSaveable { mutableStateOf(playOpening) }
            // The opening animation has a dark or coloured sky in every theme.
            val dark = opening || com.autopilot.obd.ui.theme.paletteFor(themeMode).dark

            // System bar icons must contrast with the app's background in either theme.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                )
                onDispose { }
            }

            // Keep the display awake only while a vehicle is actually connected.
            val keepAwake = settings.keepScreenOn && connection == ConnectionState.CONNECTED
            LaunchedEffect(keepAwake) {
                if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            // Short confirmation buzz when the adapter session comes up (respects the haptics setting).
            val haptics = LocalHapticFeedback.current
            LaunchedEffect(connection) {
                if (connection == ConnectionState.CONNECTED && settings.hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }

            AutoPilotTheme(themeMode = themeMode) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AutoPilotRoot(vm)
                    if (opening) com.autopilot.obd.ui.opening.OpeningAnimation(onDone = { opening = false })
                    if (BuildConfig.SELF_UPDATE && !opening) {
                        com.autopilot.obd.update.UpdatePrompt(
                            busy = !session.isDemo && connection != ConnectionState.DISCONNECTED && connection != ConnectionState.ERROR,
                        )
                    }
                }
            }
        }
    }
}
