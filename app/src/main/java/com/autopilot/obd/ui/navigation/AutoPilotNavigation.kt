package com.autopilot.obd.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.runtime.collectAsState
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.StatusDot
import com.autopilot.obd.ui.screens.connection.ConnectionScreen
import com.autopilot.obd.ui.screens.diagnostics.DiagnosticsScreen
import com.autopilot.obd.ui.screens.diagnostics.HistoryScreen
import com.autopilot.obd.ui.screens.home.HomeScreen
import com.autopilot.obd.ui.screens.live_data.LiveDataScreen
import com.autopilot.obd.ui.screens.settings.SettingsScreen
import com.autopilot.obd.ui.screens.vehicle.VehicleScreens
import com.autopilot.obd.ui.screens.diagnostics.DtcDetailScreen
import com.autopilot.obd.ui.screens.diagnostics.ScanDetailScreen
import com.autopilot.obd.ui.theme.AutoPilotColors

object Routes {
    const val HOME = "home"
    const val CONNECT = "connect"
    const val LIVE = "live"
    const val ENGINE = "engine"
    const val VEHICLE = "vehicle"
    const val FUEL = "fuel"
    const val ELECTRICAL = "electrical"
    const val EMISSIONS = "emissions"
    const val DIAGNOSTICS = "diagnostics"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val DTC_DETAIL = "dtc/{code}"
    const val SCAN_DETAIL = "scan/{scanId}"

    fun dtc(code: String) = "dtc/$code"
    fun scan(id: Long) = "scan/$id"
}

private data class TabItem(val route: String, val label: String)

private val tabs = listOf(
    TabItem(Routes.HOME, "Home"),
    TabItem(Routes.LIVE, "Live"),
    TabItem(Routes.DIAGNOSTICS, "Codes"),
    TabItem(Routes.HISTORY, "History"),
    TabItem(Routes.SETTINGS, "Settings"),
)

@Composable
fun AutoPilotRoot(vm: AutoPilotViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val connectionState by vm.connectionState.collectAsState()
    val session by vm.sessionState.collectAsState()
    val showTabs = currentDestination?.route in tabs.map { it.route }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (showTabs) {
                AutoPilotBottomBar(
                    currentRoute = currentDestination?.route,
                    connected = connectionState == ConnectionState.CONNECTED,
                    demo = session.isDemo,
                    onNavigate = { route ->
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(bottom = if (showTabs) padding.calculateBottomPadding() else 0.dp),
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.HOME,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable(Routes.HOME) {
                    HomeScreen(
                        vm = vm,
                        onNavigate = { navController.navigate(it) },
                    )
                }
                composable(Routes.CONNECT) {
                    ConnectionScreen(vm = vm, onBack = { navController.popBackStack() }, onConnected = {
                        navController.popBackStack()
                    })
                }
                composable(Routes.LIVE) {
                    LiveDataScreen(vm = vm, onOpenConnect = { navController.navigate(Routes.CONNECT) })
                }
                composable(Routes.ENGINE) {
                    VehicleScreens.Engine(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.VEHICLE) {
                    VehicleScreens.Vehicle(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.FUEL) {
                    VehicleScreens.Fuel(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.ELECTRICAL) {
                    VehicleScreens.Electrical(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.EMISSIONS) {
                    VehicleScreens.Emissions(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.DIAGNOSTICS) {
                    DiagnosticsScreen(
                        vm = vm,
                        onOpenConnect = { navController.navigate(Routes.CONNECT) },
                        onOpenDtc = { code -> navController.navigate(Routes.dtc(code)) },
                        onOpenScan = { id -> navController.navigate(Routes.scan(id)) },
                    )
                }
                composable(Routes.HISTORY) {
                    HistoryScreen(
                        vm = vm,
                        onOpenScan = { id -> navController.navigate(Routes.scan(id)) },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(vm = vm, onOpenConnect = { navController.navigate(Routes.CONNECT) })
                }
                composable(Routes.DTC_DETAIL) { entry ->
                    val code = entry.arguments?.getString("code") ?: ""
                    DtcDetailScreen(code = code, onBack = { navController.popBackStack() })
                }
                composable(Routes.SCAN_DETAIL) { entry ->
                    val scanId = entry.arguments?.getString("scanId")?.toLongOrNull() ?: 0L
                    ScanDetailScreen(
                        vm = vm,
                        scanId = scanId,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}

@Composable
private fun AutoPilotBottomBar(
    currentRoute: String?,
    connected: Boolean,
    demo: Boolean,
    onNavigate: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding(),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                val selected = currentRoute == tab.route
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(selected = selected) { onNavigate(tab.route) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (tab.route == Routes.HOME && connected) {
                        StatusDot(
                            connected = true,
                            size = 7.dp,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    } else {
                        Box(Modifier.height(10.dp))
                    }
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
