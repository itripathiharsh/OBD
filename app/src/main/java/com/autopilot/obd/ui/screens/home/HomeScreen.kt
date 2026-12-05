package com.autopilot.obd.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.Units
import com.autopilot.obd.core.common.formatFixed
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.ArcGauge
import com.autopilot.obd.ui.components.DataSourceBadge
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.SensorCard
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.components.StatusDot
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.navigation.Routes
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay

/**
 * Home dashboard: connection state, vehicle identity, the four headline instruments and a health
 * summary. When nothing is connected it becomes a clear entry point instead of an empty grid.
 */
@Composable
fun HomeScreen(vm: AutoPilotViewModel, onNavigate: (String) -> Unit) {
    val session by vm.sessionState.collectAsState()
    val readings by vm.readings.collectAsState()
    val connection by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)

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
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Header(
                vehicleName = session.vehicle?.name,
                isDemo = session.isDemo,
                connected = connection == ConnectionState.CONNECTED,
                adapter = session.adapterInfo?.displayName,
                protocol = session.protocol?.name,
                onConnect = { onNavigate(Routes.CONNECT) },
            )
        }

        if (connection != ConnectionState.CONNECTED) {
            item {
                InstrumentCard(accent = MaterialTheme.colorScheme.primary) {
                    Text("No vehicle connected", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Connect a Bluetooth, BLE or Wi-Fi ELM327 adapter, or explore the full " +
                            "application with a simulated vehicle. Demo mode is clearly labelled and never mixes " +
                            "with live data.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row {
                        PrimaryButton("Connect adapter") { onNavigate(Routes.CONNECT) }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { onNavigate(Routes.CONNECT) }) {
                            Text("Try demo mode")
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    FeatureTile("Live data", "Supported PIDs, charts", Modifier.weight(1f)) { onNavigate(Routes.LIVE) }
                    FeatureTile("Diagnostics", "DTCs, readiness", Modifier.weight(1f)) { onNavigate(Routes.DIAGNOSTICS) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    FeatureTile("History", "Saved scans", Modifier.weight(1f)) { onNavigate(Routes.HISTORY) }
                    FeatureTile("Settings", "Units, theme, logs", Modifier.weight(1f)) { onNavigate(Routes.SETTINGS) }
                }
            }
            item { WorkspaceNotice() }
            return@LazyColumn
        }

        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeading("Instruments")
                DataSourceBadge(if (session.isDemo) DataSource.DEMO else DataSource.LIVE)
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ArcGauge(
                    value = rpm?.value,
                    min = 0.0,
                    max = 7000.0,
                    unit = "rpm",
                    label = "Engine speed",
                    decimals = 0,
                    dangerFrom = 6200.0,
                    warnFrom = 5000.0,
                    demo = session.isDemo,
                    stale = rpm?.status == DataStatus.STALE,
                    size = 168.dp,
                    modifier = Modifier.weight(1f),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArcGauge(
                        value = speedShown?.value,
                        min = 0.0,
                        max = if (imperial) 125.0 else 200.0,
                        unit = speedShown?.unit ?: Units.KPH,
                        label = "Speed",
                        decimals = 0,
                        demo = session.isDemo,
                        stale = speed?.status == DataStatus.STALE,
                        size = 168.dp,
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                SensorCard(
                    title = "Coolant",
                    shortName = "PID 05",
                    reading = coolantShown?.let { shown ->
                        coolant!!.copy(value = shown.value, unit = shown.unit)
                    } ?: coolant,
                    min = -40.0,
                    max = if (imperial) 266.0 else 130.0,
                    warnAbove = if (imperial) 221.0 else 105.0,
                    modifier = Modifier.weight(1f),
                )
                SensorCard(
                    title = "Module voltage",
                    shortName = "PID 42",
                    reading = voltage,
                    min = 8.0,
                    max = 16.0,
                    warnBelow = 12.2,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                SensorCard(
                    title = "Engine load",
                    shortName = "PID 04",
                    reading = load,
                    min = 0.0,
                    max = 100.0,
                    modifier = Modifier.weight(1f),
                )
                SensorCard(
                    title = "Fuel level",
                    shortName = "PID 2F",
                    reading = fuel,
                    min = 0.0,
                    max = 100.0,
                    warnBelow = 12.0,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            HealthSummary(
                milOn = session.lastScan?.milOn ?: false,
                stored = session.lastScan?.stored?.size ?: 0,
                pending = session.lastScan?.pending?.size ?: 0,
                permanent = session.lastScan?.permanent?.size ?: 0,
                readiness = session.readiness,
                onOpenDiagnostics = { onNavigate(Routes.DIAGNOSTICS) },
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                DashboardShortcut("Engine", "Gauges & trims", Modifier.weight(1f)) { onNavigate(Routes.ENGINE) }
                DashboardShortcut("Fuel", "Consumption", Modifier.weight(1f)) { onNavigate(Routes.FUEL) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                DashboardShortcut("Electrical", "Voltage history", Modifier.weight(1f)) { onNavigate(Routes.ELECTRICAL) }
                DashboardShortcut("Emissions", "Monitors & O2", Modifier.weight(1f)) { onNavigate(Routes.EMISSIONS) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                DashboardShortcut("Vehicle", "Speed & distance", Modifier.weight(1f)) { onNavigate(Routes.VEHICLE) }
                DashboardShortcut("Live data", "${session.supportedPids.size} PIDs", Modifier.weight(1f)) { onNavigate(Routes.LIVE) }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Throttle & intake")
                Spacer(Modifier.height(4.dp))
                MetricRow("Throttle position", throttle?.displayValue ?: "—", "%")
                MetricRow("Intake air temperature", intakeShown?.let { formatFixed(it.value, 1) } ?: "—", intakeShown?.unit ?: "")
                MetricRow("Supported parameters", session.supportedPids.size.toString(), "PIDs")
                MetricRow("Protocol", session.protocol?.name ?: "—")
            }
        }

        item { WorkspaceNotice() }
    }
}

@Composable
private fun Header(
    vehicleName: String?,
    isDemo: Boolean,
    connected: Boolean,
    adapter: String?,
    protocol: String?,
    onConnect: () -> Unit,
) {
    Column(Modifier.padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "AUTOPILOT",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 3.sp,
                )
                Text(
                    "Intelligence",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                if (isDemo) {
                    StatusBadge("DEMO", AutoPilotColors.Amber, filled = true, pulsing = true)
                } else if (connected) {
                    StatusBadge("LIVE", AutoPilotColors.Green, filled = true)
                } else {
                    StatusBadge("OFFLINE", AutoPilotColors.TextTertiary)
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.clickable(onClick = onConnect)) {
                    Text("Manage", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(connected = connected, size = 7.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = vehicleName ?: "No vehicle profile",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (adapter != null) {
            Text(
                text = listOfNotNull(adapter, protocol).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HealthSummary(
    milOn: Boolean,
    stored: Int,
    pending: Int,
    permanent: Int,
    readiness: com.autopilot.obd.diagnostics.dtc.Readiness,
    onOpenDiagnostics: () -> Unit,
) {
    val accent = when {
        milOn -> AutoPilotColors.Red
        pending + permanent > 0 -> AutoPilotColors.Amber
        else -> AutoPilotColors.Green
    }
    InstrumentCard(
        modifier = Modifier.fillMaxWidth(),
        accent = accent,
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenDiagnostics),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Engine health", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(3.dp))
                Text(
                    when {
                        milOn -> "Malfunction indicator lamp is ON"
                        stored + pending + permanent > 0 -> "Codes stored without MIL"
                        readiness.available -> "No stored faults reported"
                        else -> "Run a diagnostic scan"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = accent,
                )
            }
            StatusBadge(
                text = if (milOn) "MIL ON" else "MIL OFF",
                color = if (milOn) AutoPilotColors.Red else AutoPilotColors.Green,
                filled = true,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HealthCounter("Stored", stored, if (stored > 0) AutoPilotColors.Amber else AutoPilotColors.Green)
            HealthCounter("Pending", pending, if (pending > 0) AutoPilotColors.Amber else AutoPilotColors.Green)
            HealthCounter("Permanent", permanent, if (permanent > 0) AutoPilotColors.Red else AutoPilotColors.Green)
            HealthCounter(
                "Monitors",
                readiness.supported.count { it.state == MonitorState.COMPLETE },
                AutoPilotColors.Teal,
            )
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
            Text("Open diagnostic centre")
        }
    }
}

@Composable
private fun HealthCounter(label: String, value: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = DataDisplay.copy(fontSize = 24.sp), color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

@Composable
private fun DashboardShortcut(label: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    InstrumentCard(modifier.clickable(onClick = onClick), accent = null) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

@Composable
private fun FeatureTile(title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    InstrumentCard(modifier.clickable(onClick = onClick)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = Modifier.height(40.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun WorkspaceNotice() {
    Text(
        "Vehicle data stays on this device. VIN, telemetry and diagnostic history are never uploaded.",
        style = MaterialTheme.typography.labelSmall,
        color = AutoPilotColors.TextTertiary,
        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
    )
}
