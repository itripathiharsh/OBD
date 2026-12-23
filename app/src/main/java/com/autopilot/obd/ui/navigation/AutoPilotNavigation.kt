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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.Role

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import com.autopilot.obd.ui.components.AppIcons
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
import com.autopilot.obd.ui.screens.analysis.AnalysisScreen
import com.autopilot.obd.ui.screens.analysis.RecordingDetailScreen
import com.autopilot.obd.ui.screens.analysis.RecordingsScreen
import com.autopilot.obd.ui.screens.insight.PidInfoHost
import com.autopilot.obd.ui.screens.more.MoreScreen
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry

object Routes {
    const val HOME = "home"
    const val CONNECT = "connect"
    const val CONNECT_PATTERN = "connect?mode={mode}"
    const val LIVE = "live"
    const val ENGINE = "engine"
    const val VEHICLE = "vehicle"
    const val FUEL = "fuel"
    const val ELECTRICAL = "electrical"
    const val EMISSIONS = "emissions"
    const val DIAGNOSTICS = "diagnostics"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val ANALYSIS = "analysis"
    const val ANALYSIS_AREA = "analysis/area/{area}"
    fun analysisArea(area: com.autopilot.obd.analysis.SystemArea) = "analysis/area/${area.name}"
    const val MORE = "more"
    const val RECORDINGS = "recordings"
    const val RECORDING_DETAIL = "recording/{id}"
    const val DTC_DETAIL = "dtc/{code}"
    const val SCAN_DETAIL = "scan/{scanId}"
    const val MY_CAR = "mycar"
    const val TRIPS = "trips"
    const val COACH = "coach"
    const val TRIP_DETAIL = "trip/{id}"
    const val TRIP_TRENDS = "trip-trends"
    const val SKILLS = "skills"
    const val INSPECTION = "inspection"
    const val INSPECTION_DETAIL = "inspection/{id}"
    const val INSPECTION_STEP = "inspection/{id}/{step}"
    const val INSPECTION_COMPARE = "inspectioncompare/{ids}"
    const val NEW_CHECK = "newcheck"
    const val NEW_CHECK_DETAIL = "newcheck/{id}"
    const val NEW_CHECK_SETUP = "newchecksetup/{id}"
    const val NEW_CHECK_ZONE = "newcheck/{id}/{zone}"
    const val HUD = "hud"
    const val GUIDE = "guide"
    const val MAKER_CODES = "makercodes"
    const val ADAPTER_CHECK = "adaptercheck"
    const val FUEL_LOG = "fuellog"
    const val SERVICE = "service"

    fun connect(mode: com.autopilot.obd.core.common.ConnectionMode) = "connect?mode=${mode.name}"
    fun dtc(code: String) = "dtc/$code"
    fun scan(id: Long) = "scan/$id"
    fun recording(id: Long) = "recording/$id"
    fun trip(id: Long) = "trip/$id"
    fun inspection(id: Long) = "inspection/$id"
    fun inspectionStep(id: Long, step: com.autopilot.obd.inspection.InspectionStep) = "inspection/$id/${step.name}"
    fun newCheck(id: Long) = "newcheck/$id"
    /** 0 starts a new check. */
    fun newCheckSetup(id: Long) = "newchecksetup/$id"
    fun newCheckZone(id: Long, zone: com.autopilot.obd.newvehicle.Zone) = "newcheck/$id/${zone.name}"
    fun inspectionCompare(ids: List<Long>) = "inspectioncompare/${ids.joinToString("-")}"
}

private data class TabItem(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    TabItem(Routes.HOME, "Home", AppIcons.Home),
    TabItem(Routes.LIVE, "Live", AppIcons.Pulse),
    TabItem(Routes.ANALYSIS, "Analysis", AppIcons.Chart),
    TabItem(Routes.DIAGNOSTICS, "Diagnostics", AppIcons.Shield),
    TabItem(Routes.MORE, "More", AppIcons.Grid),
)

@Composable
fun AutoPilotRoot(vm: AutoPilotViewModel) {
    var guide by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { guide = vm.needsGuide() }
    if (guide == null) {
        androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
        return
    }
    if (guide == true) {
        com.autopilot.obd.ui.screens.onboarding.OnboardingScreen(onDone = { vm.finishGuide(); guide = false })
        return
    }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val connectionState by vm.connectionState.collectAsState()
    val session by vm.sessionState.collectAsState()
    val showTabs = currentDestination?.route in tabs.map { it.route } + moreChildren
    val selectedTab = currentDestination?.route?.let { if (it in moreChildren) Routes.MORE else it }
    val pendingRoute by com.autopilot.obd.ownership.Notifier.pendingRoute.collectAsState()
    androidx.compose.runtime.LaunchedEffect(pendingRoute) {
        val route = pendingRoute ?: return@LaunchedEffect
        com.autopilot.obd.ownership.Notifier.pendingRoute.value = null
        runCatching { navController.navigate(route) { launchSingleTop = true } }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (showTabs) {
                AutoPilotBottomBar(
                    currentRoute = selectedTab,
                    connected = connectionState == ConnectionState.CONNECTED,
                    demo = session.isDemo,
                    onNavigate = { route ->
                        // Home is the root: pop back to it rather than restoring a saved stack, which
                        // could otherwise bring back the tab we were leaving.
                        if (route == Routes.HOME && navController.popBackStack(Routes.HOME, inclusive = false)) return@AutoPilotBottomBar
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
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(bottom = if (showTabs) padding.calculateBottomPadding() else 0.dp),
        ) {
            if (session.isDemo && connectionState == ConnectionState.CONNECTED) DemoBar(onExit = { vm.disconnect() })
            Box(Modifier.weight(1f).fillMaxWidth()) {
            PidInfoHost(vm) {
            NavHost(
                navController = navController,
                startDestination = Routes.HOME,
                modifier = Modifier.fillMaxSize(),
                enterTransition = { if (isTabSwitch()) fadeIn(tween(220)) else fadeIn(tween(240)) + slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 6 } },
                exitTransition = { if (isTabSwitch()) fadeOut(tween(160)) else fadeOut(tween(200)) + slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 10 } },
                popEnterTransition = { if (isTabSwitch()) fadeIn(tween(220)) else fadeIn(tween(240)) + slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 10 } },
                popExitTransition = { if (isTabSwitch()) fadeOut(tween(160)) else fadeOut(tween(200)) + slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 6 } },
            ) {
                composable(Routes.HOME) {
                    HomeScreen(
                        vm = vm,
                        onNavigate = { navController.navigate(it) },
                    )
                }
                composable(
                    Routes.CONNECT_PATTERN,
                    arguments = listOf(androidx.navigation.navArgument("mode") { type = androidx.navigation.NavType.StringType; defaultValue = "" }),
                ) { entry ->
                    ConnectionScreen(vm = vm, initialMode = entry.arguments?.getString("mode"), onBack = { navController.popBackStack() }, onConnected = {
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
                composable(Routes.ANALYSIS) {
                    AnalysisScreen(vm = vm, onOpenConnect = { navController.navigate(Routes.CONNECT) }, onOpenRecordings = { navController.navigate(Routes.RECORDINGS) })
                }
                composable(Routes.ANALYSIS_AREA) { entry ->
                    val area = entry.arguments?.getString("area")?.let { name -> com.autopilot.obd.analysis.SystemArea.entries.firstOrNull { it.name == name } } ?: com.autopilot.obd.analysis.SystemArea.ENGINE
                    com.autopilot.obd.ui.screens.analysis.AnalysisAreaScreen(
                        vm = vm,
                        area = area,
                        onBack = { navController.popBackStack() },
                        onOpenAll = {
                            navController.navigate(Routes.ANALYSIS) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onOpenConnect = { navController.navigate(Routes.CONNECT) },
                    )
                }
                composable(Routes.MORE) {
                    MoreScreen(vm = vm, onNavigate = { navController.navigate(it) })
                }
                composable(Routes.RECORDINGS) {
                    RecordingsScreen(vm = vm, onBack = { navController.popBackStack() }, onOpen = { navController.navigate(Routes.recording(it)) })
                }
                composable(Routes.RECORDING_DETAIL) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    RecordingDetailScreen(vm = vm, id = id, onBack = { navController.popBackStack() })
                }
                composable(Routes.FUEL_LOG) {
                    com.autopilot.obd.ui.screens.garage.FuelLogScreen(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.SERVICE) {
                    com.autopilot.obd.ui.screens.garage.ServiceScreen(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.MY_CAR) {
                    com.autopilot.obd.ui.screens.garage.MyCarScreen(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.COACH) {
                    com.autopilot.obd.ui.screens.garage.CoachScreen(
                        vm = vm, onBack = { navController.popBackStack() },
                        onMyCar = { navController.navigate(Routes.MY_CAR) }, onSkills = { navController.navigate(Routes.SKILLS) },
                    )
                }
                composable(Routes.TRIPS) {
                    com.autopilot.obd.ui.screens.garage.TripsScreen(vm = vm, onBack = { navController.popBackStack() }, onOpen = { navController.navigate(Routes.trip(it)) }, onTrends = { navController.navigate(Routes.TRIP_TRENDS) }, onSkills = { navController.navigate(Routes.SKILLS) })
                }
                composable(Routes.SKILLS) {
                    com.autopilot.obd.ui.screens.garage.DriverSkillsScreen(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.TRIP_DETAIL) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    com.autopilot.obd.ui.screens.garage.TripDetailScreen(
                        vm = vm, id = id, onBack = { navController.popBackStack() },
                        onOpenRecording = { navController.navigate(Routes.recording(it)) },
                        onOpenTrends = { navController.navigate(Routes.TRIP_TRENDS) },
                    )
                }
                composable(Routes.TRIP_TRENDS) {
                    com.autopilot.obd.ui.screens.garage.HealthTrendsScreen(vm = vm, onBack = { navController.popBackStack() }, onOpenTrip = { navController.navigate(Routes.trip(it)) })
                }
                composable(Routes.NEW_CHECK) {
                    com.autopilot.obd.ui.screens.newvehicle.NewChecksScreen(
                        vm = vm,
                        onBack = { navController.popBackStack() },
                        onNew = { navController.navigate(Routes.newCheckSetup(0)) },
                        onOpen = { navController.navigate(Routes.newCheck(it)) },
                    )
                }
                composable(Routes.NEW_CHECK_SETUP) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    com.autopilot.obd.ui.screens.newvehicle.NewSetupScreen(
                        vm = vm,
                        id = id,
                        onBack = { navController.popBackStack() },
                        // A new check opens at once, and Back from it returns to the list.
                        onSaved = { saved -> navController.popBackStack(); if (id == 0L) navController.navigate(Routes.newCheck(saved)) },
                    )
                }
                composable(Routes.NEW_CHECK_DETAIL) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    com.autopilot.obd.ui.screens.newvehicle.NewCheckScreen(
                        vm = vm,
                        id = id,
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(Routes.newCheckSetup(id)) },
                        onZone = { navController.navigate(Routes.newCheckZone(id, it)) },
                    )
                }
                composable(Routes.NEW_CHECK_ZONE) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    com.autopilot.obd.ui.screens.newvehicle.NewZoneScreen(
                        vm = vm,
                        id = id,
                        zone = com.autopilot.obd.newvehicle.Zone.entries.firstOrNull { it.name == entry.arguments?.getString("zone") } ?: com.autopilot.obd.newvehicle.Zone.IDENTITY,
                        onBack = { navController.popBackStack() },
                        // Zones replace each other, so Back always returns to the overview.
                        onZone = { navController.navigate(Routes.newCheckZone(id, it)) { popUpTo(Routes.NEW_CHECK_ZONE) { inclusive = true } } },
                        onEdit = { navController.navigate(Routes.newCheckSetup(id)) },
                        onConnect = { navController.navigate(Routes.CONNECT) },
                    )
                }
                composable(Routes.INSPECTION) {
                    com.autopilot.obd.ui.screens.inspection.InspectionsScreen(
                        vm = vm,
                        onBack = { navController.popBackStack() },
                        onOpen = { navController.navigate(Routes.inspection(it)) },
                        onCompare = { navController.navigate(Routes.inspectionCompare(it)) },
                    )
                }
                composable(Routes.INSPECTION_DETAIL) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    com.autopilot.obd.ui.screens.inspection.InspectionScreen(
                        vm = vm,
                        id = id,
                        onBack = { navController.popBackStack() },
                        onStep = { navController.navigate(Routes.inspectionStep(id, it)) },
                    )
                }
                composable(Routes.INSPECTION_STEP) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    val step = com.autopilot.obd.inspection.InspectionStep.entries.firstOrNull { it.name == entry.arguments?.getString("step") }
                        ?: com.autopilot.obd.inspection.InspectionStep.PAPERS
                    com.autopilot.obd.ui.screens.inspection.InspectionStepScreen(
                        vm = vm,
                        id = id,
                        step = step,
                        onBack = { navController.popBackStack() },
                        // Steps replace each other, so Back always returns to the overview.
                        onStep = { navController.navigate(Routes.inspectionStep(id, it)) { popUpTo(Routes.INSPECTION_STEP) { inclusive = true } } },
                        onConnect = { navController.navigate(Routes.CONNECT) },
                    )
                }
                composable(Routes.INSPECTION_COMPARE) { entry ->
                    val ids = entry.arguments?.getString("ids").orEmpty().split("-").mapNotNull { it.toLongOrNull() }
                    com.autopilot.obd.ui.screens.inspection.InspectionCompareScreen(
                        vm = vm, ids = ids, onBack = { navController.popBackStack() }, onOpen = { navController.navigate(Routes.inspection(it)) },
                    )
                }
                composable(Routes.MAKER_CODES) {
                    com.autopilot.obd.ui.screens.tools.MakerCodesScreen(vm = vm, onBack = { navController.popBackStack() }, onConnect = { navController.navigate(Routes.CONNECT) })
                }
                composable(Routes.GUIDE) {
                    com.autopilot.obd.ui.screens.onboarding.OnboardingScreen(onDone = { navController.popBackStack() })
                }
                composable(Routes.HUD) {
                    com.autopilot.obd.ui.screens.tools.HudScreen(vm = vm, onBack = { navController.popBackStack() })
                }
                composable(Routes.ADAPTER_CHECK) {
                    com.autopilot.obd.ui.screens.tools.AdapterCheckScreen(vm = vm, onBack = { navController.popBackStack() }, onConnect = { navController.navigate(Routes.CONNECT) })
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(vm = vm, onOpenConnect = { navController.navigate(Routes.CONNECT) })
                }
                composable(Routes.DTC_DETAIL) { entry ->
                    val code = entry.arguments?.getString("code") ?: ""
                    DtcDetailScreen(code = code, onBack = { navController.popBackStack() }, freezeFrame = session.lastFreezeFrame, diesel = vm.knownDiesel())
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
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                val selected = currentRoute == tab.route
                val tint = if (selected) MaterialTheme.colorScheme.primary else AutoPilotColors.TextTertiary
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .selectable(selected = selected, role = Role.Tab) { onNavigate(tab.route) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .padding(horizontal = 18.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                        if (tab.route == Routes.HOME && connected) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (demo) AutoPilotColors.Amber else AutoPilotColors.Green),
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = com.autopilot.obd.ui.i18n.tr(tab.label),
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Routes reached from More that keep the tab bar visible, with More highlighted. */
/** Shown above every screen while the simulated car runs, so its values are never taken for the user's own car. */
@Composable
private fun DemoBar(onExit: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(AutoPilotColors.AmberSoft).padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(com.autopilot.obd.ui.i18n.tr("Demo car"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = AutoPilotColors.Amber)
            Text(com.autopilot.obd.ui.i18n.tr("Practice values, not from your car"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
        TextButton(onClick = onExit) { Text(com.autopilot.obd.ui.i18n.tr("Exit demo"), color = AutoPilotColors.Brand, fontWeight = FontWeight.SemiBold) }
    }
}

private val moreChildren = listOf(Routes.HISTORY, Routes.SETTINGS, Routes.RECORDINGS, Routes.MY_CAR, Routes.TRIPS, Routes.SKILLS, Routes.INSPECTION, Routes.NEW_CHECK, Routes.ADAPTER_CHECK, Routes.FUEL_LOG, Routes.SERVICE)

private val tabRoutes = setOf(Routes.HOME, Routes.LIVE, Routes.ANALYSIS, Routes.DIAGNOSTICS, Routes.MORE)

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean =
    initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes
