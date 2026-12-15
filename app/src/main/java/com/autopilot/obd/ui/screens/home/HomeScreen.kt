package com.autopilot.obd.ui.screens.home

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.Units
import com.autopilot.obd.core.common.formatFixed
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ArcGauge
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.SensorCard
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.navigation.Routes
import com.autopilot.obd.analysis.SystemArea
import com.autopilot.obd.ui.components.LiveTile
import com.autopilot.obd.ui.components.TwoColumnGrid
import com.autopilot.obd.ui.components.definitionOf
import com.autopilot.obd.ui.components.rememberPidInfo
import com.autopilot.obd.ui.screens.analysis.RecordingCard
import com.autopilot.obd.ui.screens.analysis.RecordButton
import com.autopilot.obd.ui.screens.analysis.SystemCard
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.ui.screens.diagnostics.codeCountText
import com.autopilot.obd.ui.theme.AutoPilotColors

/**
 * Home dashboard. Disconnected, it is a guided entry point; connected, it shows the vehicle, the
 * headline instruments, a health summary from the last real scan, and shortcuts to every dashboard.
 */
@Composable
fun HomeScreen(vm: AutoPilotViewModel, onNavigate: (String) -> Unit) {
    val session by vm.sessionState.collectAsState()
    val readings by vm.readings.collectAsState()
    val dashboard by vm.dashboardPids.collectAsState()
    val crash by vm.crashReport.collectAsState()
    val homeContext = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.checkCrashReport(homeContext) }
    var editingDashboard by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (editingDashboard) com.autopilot.obd.ui.screens.home.DashboardEditor(vm, dashboard) { editingDashboard = false }
    val connection by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val reconnecting = connection == ConnectionState.RECONNECTING
    val connected = connection == ConnectionState.CONNECTED || reconnecting
    val analysis by vm.analysis.collectAsState()
    val ctx = analysis.context
    val healthReport by vm.health.collectAsState()
    val coachState by vm.coachState.collectAsState()
    val tripActive by vm.tripActive.collectAsState()
    val saved by vm.savedAdapter.collectAsState()
    val connectUi by vm.connection.collectAsState()
    val open = rememberPidInfo()

    val rpm = readings[0x0C]
    val speed = readings[0x0D]
    val coolant = readings[0x05]
    val voltage = readings[0x42]
    val fuel = readings[0x2F]
    val load = readings[0x04]
    val throttle = readings[0x11]
    val intake = readings[0x0F]

    val speedShown = speed?.value?.let { v -> PidRegistry.find(0x0D)?.let { UnitDisplay.convert(it, v, imperial) } }
    val coolantShown = coolant?.value?.let { v -> PidRegistry.find(0x05)?.let { UnitDisplay.convert(it, v, imperial) } }
    val intakeShown = intake?.value?.let { v -> PidRegistry.find(0x0F)?.let { UnitDisplay.convert(it, v, imperial) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        crash?.let {
            item {
                com.autopilot.obd.ui.components.StatePanel(
                    "The app closed unexpectedly last time",
                    "A report was saved on this phone. Sharing it helps fix the problem; it has the error, the phone model and the last app log lines (adapter traffic left out). You can read it before sending.",
                    accent = AutoPilotColors.Amber,
                    icon = com.autopilot.obd.ui.components.AppIcons.Alert,
                ) {
                    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.autopilot.obd.ui.components.AppButton("Share report", { vm.shareCrashReport(homeContext) }, compact = true)
                        com.autopilot.obd.ui.components.AppButton("Dismiss", { vm.dismissCrashReport(homeContext) }, kind = com.autopilot.obd.ui.components.ButtonKind.Ghost, compact = true)
                    }
                }
            }
        }
        item {
            ScreenHeader(
                title = "Dashboard",
                subtitle = "Generic OBD-II diagnostics",
                trailing = {
                    when {
                        reconnecting -> Row(verticalAlignment = Alignment.CenterVertically) { RecordButton(vm, compact = true); Spacer(Modifier.width(8.dp)); StatusBadge("Reconnecting", AutoPilotColors.Amber, pulsing = true) }
                        session.isDemo && connected -> Row(verticalAlignment = Alignment.CenterVertically) { RecordButton(vm, compact = true); Spacer(Modifier.width(8.dp)); StatusBadge("Demo", AutoPilotColors.Amber, pulsing = true) }
                        connected -> Row(verticalAlignment = Alignment.CenterVertically) { RecordButton(vm, compact = true); Spacer(Modifier.width(8.dp)); StatusBadge("Live", AutoPilotColors.Green) }
                        else -> StatusBadge("Offline", AutoPilotColors.TextTertiary)
                    }
                },
            )
        }

        if (!connected) {
            item {
                ConnectHero(
                    savedName = saved?.name,
                    connectingTo = connectUi.connectingTo?.takeIf { connectUi.connecting },
                    note = connectUi.savedNote,
                    onConnectSaved = { vm.connectSaved() },
                    onConnect = { onNavigate(Routes.CONNECT) },
                    onDemo = { onNavigate(Routes.connect(ConnectionMode.DEMO)) },
                )
            }
            item { SectionHeading("Explore") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Tile("Live data", "All supported parameters", AppIcons.Pulse, AutoPilotColors.Brand, Modifier.weight(1f)) { onNavigate(Routes.LIVE) }
                    Tile("Diagnostics", "Codes and readiness", AppIcons.Shield, AutoPilotColors.Red, Modifier.weight(1f)) { onNavigate(Routes.DIAGNOSTICS) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Tile("Analysis", "Advanced stats and findings", AppIcons.Chart, AutoPilotColors.Purple, Modifier.weight(1f)) { onNavigate(Routes.ANALYSIS) }
                    Tile("Recordings", "Saved sessions and history", AppIcons.Record, AutoPilotColors.Green, Modifier.weight(1f)) { onNavigate(Routes.RECORDINGS) }
                }
            }
            item { SectionHeading("Before you connect") }
            item {
                InstrumentCard {
                    Step(1, "Plug the adapter into the OBD-II port, usually under the dashboard.")
                    Step(2, "Turn the ignition on. The engine can be running or off.")
                    Step(3, "Pair a Bluetooth adapter in Android settings, or join the adapter's Wi-Fi.")
                    Step(4, "Open Connect and choose the adapter.", last = true)
                }
            }
            item { PrivacyNote(settings.onlineSpecLookup) }
            return@LazyColumn
        }

        item {
            VehicleCard(
                vehicleName = session.vehicle?.name,
                detail = listOfNotNull(session.adapterInfo?.displayName, session.protocol?.name).joinToString(" · "),
                vin = session.vin,
                onManage = { onNavigate(Routes.MY_CAR) },
            )
        }
        if (session.needsIdentification) {
            item {
                com.autopilot.obd.ui.screens.garage.IdentifyBanner(
                    note = session.identificationNote,
                    onOpen = { onNavigate(Routes.MY_CAR) },
                    onDismiss = vm::dismissIdentification,
                )
            }
        }

        item {
            InstrumentCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Box(Modifier.clip(CircleShape).combinedClickable(onClick = { open(0x0C) }, onLongClick = { open(0x0C) })) {
                        ArcGauge(
                            value = rpm?.value,
                            min = 0.0,
                            max = if (ctx.diesel) 5000.0 else 7000.0,
                            unit = "rpm",
                            label = "Engine speed",
                            decimals = 0,
                            warnFrom = if (ctx.diesel) 3500.0 else 4500.0,
                            dangerFrom = if (ctx.diesel) 4500.0 else 6300.0,
                            stale = rpm?.status == DataStatus.STALE,
                            size = 150.dp,
                        )
                    }
                    Box(Modifier.clip(CircleShape).combinedClickable(onClick = { open(0x0D) }, onLongClick = { open(0x0D) })) {
                        ArcGauge(
                            value = speedShown?.value,
                            min = 0.0,
                            max = if (imperial) 125.0 else 200.0,
                            unit = speedShown?.unit ?: Units.KPH,
                            label = "Speed",
                            decimals = 0,
                            stale = speed?.status == DataStatus.STALE,
                            size = 150.dp,
                        )
                    }
                }
            }
        }

        item {
            val keys = dashboard.mapNotNull { definitionOf(it) }
            TwoColumnGrid(keys) { definition, modifier ->
                LiveTile(definition, readings[definition.pid], ctx, imperial, modifier)
            }
        }
        item {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Long-press any gauge or tile to see why it reads that value and its normal range.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                Text(
                    "Customise",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { editingDashboard = true }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        item { com.autopilot.obd.ui.screens.garage.HealthScoreCard(healthReport) }
        item { com.autopilot.obd.ui.screens.garage.CoachCard(coachState, tripActive, onClick = { onNavigate(com.autopilot.obd.ui.navigation.Routes.COACH) }) }

        item {
            SectionHeading("Vehicle health") {
                Text(
                    "Analysis",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onNavigate(Routes.ANALYSIS) }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        item {
            val shown = com.autopilot.obd.analysis.CodeAreas.apply(analysis.systems, session.lastScan).filter { it.area in homeAreas }
            TwoColumnGrid(shown) { status, modifier -> SystemCard(status, modifier) { onNavigate(Routes.analysisArea(status.area)) } }
        }

        item {
            HealthCard(
                scan = session.lastScan,
                readiness = session.readiness,
                onOpen = { onNavigate(Routes.DIAGNOSTICS) },
            )
        }
        item { RecordingCard(vm, onOpenRecordings = { onNavigate(Routes.RECORDINGS) }) }
        item { PrivacyNote(settings.onlineSpecLookup) }
    }
}

private val homeAreas = setOf(SystemArea.ENGINE, SystemArea.COOLING, SystemArea.ELECTRICAL, SystemArea.FUEL)

@Composable
private fun ConnectHero(
    savedName: String?,
    connectingTo: String?,
    note: String?,
    onConnectSaved: () -> Unit,
    onConnect: () -> Unit,
    onDemo: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(AutoPilotColors.Brand, AutoPilotColors.BrandDark)))
            .padding(22.dp),
    ) {
        Column {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Plug, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(16.dp))
            if (savedName == null) {
                Text("Connect your vehicle", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Read live sensor data and fault codes through any ELM327 adapter over Bluetooth, BLE or Wi-Fi. " +
                        "No adapter handy? Explore everything with a clearly labelled simulated vehicle.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton("Connect adapter", onConnect, kind = ButtonKind.OnBrand, icon = AppIcons.Bolt)
                    AppButton("Try demo", onDemo, kind = ButtonKind.OnBrandSoft)
                }
            } else {
                // One tap to the adapter used last: the everyday case once the app is set up.
                Text(if (connectingTo != null) "Connecting…" else "Connect to your car", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        connectingTo != null -> "Talking to $connectingTo. This can take up to half a minute while the car's computer answers."
                        note != null -> note
                        else -> "Plug in the adapter and switch the ignition on. Last used: $savedName."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                )
                Spacer(Modifier.height(20.dp))
                AppButton(
                    if (connectingTo != null) "Connecting…" else "Connect to $savedName",
                    onConnectSaved,
                    kind = ButtonKind.OnBrand,
                    icon = AppIcons.Bolt,
                    enabled = connectingTo == null,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton("Other adapter", onConnect, kind = ButtonKind.OnBrandSoft, compact = true)
                    AppButton("Try demo", onDemo, kind = ButtonKind.OnBrandSoft, compact = true)
                }
            }
        }
    }
}

@Composable
private fun VehicleCard(vehicleName: String?, detail: String, vin: String?, onManage: () -> Unit) {
    InstrumentCard(onClick = onManage) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(AppIcons.Car, tint = AutoPilotColors.Brand, size = 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    vehicleName ?: "Vehicle",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail.isNotBlank()) {
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!vin.isNullOrBlank()) {
                    Text("VIN $vin", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 1)
                }
            }
            Icon(AppIcons.Chevron, contentDescription = "Open my car", tint = AutoPilotColors.TextTertiary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun HealthCard(
    scan: DtcScan?,
    readiness: Readiness,
    onOpen: () -> Unit,
) {
    val scanned = scan != null
    val milOn = scan?.milOn == true
    val stored = scan?.stored?.size ?: 0
    val pending = scan?.pending?.size ?: 0
    val permanent = scan?.permanent?.size ?: 0
    val clean = scan?.confirmedClean == true
    val accent = when {
        !scanned -> MaterialTheme.colorScheme.primary
        milOn || permanent > 0 -> AutoPilotColors.Red
        stored + pending > 0 -> AutoPilotColors.Amber
        !clean -> AutoPilotColors.TextTertiary
        else -> AutoPilotColors.Green
    }
    val headline = when {
        !scanned -> "No scan yet"
        milOn -> "Check engine light is on"
        stored + pending + permanent > 0 -> "Fault codes reported"
        !clean -> "Codes not fully read"
        else -> "No fault codes reported"
    }
    val detail = when {
        !scanned -> "Run a scan to read stored, pending and permanent codes from the ECU."
        stored + pending + permanent == 0 && !clean && !milOn -> "The last scan was incomplete, so this is not a clean result. Scan again."
        else -> "From the last scan. Open Diagnostics for details."
    }
    InstrumentCard(accent = if (scanned) accent else null, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(if (clean) AppIcons.Check else AppIcons.Shield, tint = accent)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(headline, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(AppIcons.Chevron, contentDescription = null, tint = AutoPilotColors.TextTertiary, modifier = Modifier.size(20.dp))
        }
        if (scanned) {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatBlock("Stored", codeCountText(stored, scan?.storedRead), color = if (stored > 0) AutoPilotColors.Amber else AutoPilotColors.TextPrimary)
                StatBlock("Pending", codeCountText(pending, scan?.pendingRead), color = if (pending > 0) AutoPilotColors.Amber else AutoPilotColors.TextPrimary)
                StatBlock("Permanent", codeCountText(permanent, scan?.permanentRead), color = if (permanent > 0) AutoPilotColors.Red else AutoPilotColors.TextPrimary)
                val done = readiness.supported.count { it.state == MonitorState.COMPLETE }
                StatBlock("Monitors", if (readiness.available) "$done/${readiness.supported.size}" else "—")
            }
        }
    }
}

@Composable
private fun Tile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    InstrumentCard(modifier, onClick = onClick, contentPadding = 14.dp) {
        IconTile(icon, tint = tint, size = 38.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

@Composable
private fun Step(number: Int, text: String, last: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(bottom = if (last) 0.dp else 14.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PrivacyNote(onlineLookup: Boolean) {
    Text(
        if (onlineLookup) "Readings, trips and fault history stay on this phone. Online spec lookup is on: it sends your VIN once to the US NHTSA database."
        else "Your VIN, readings, trips and fault history stay on this phone. The app goes online only to check GitHub for updates.",
        style = MaterialTheme.typography.bodySmall,
        color = AutoPilotColors.TextTertiary,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}
