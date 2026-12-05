package com.autopilot.obd.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.Divider
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.vehicle.profiles.AppSettings
import com.autopilot.obd.vehicle.profiles.ThemeMode

@Composable
fun SettingsScreen(vm: AutoPilotViewModel, onOpenConnect: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val session by vm.sessionState.collectAsState()
    val schedulerStats by vm.schedulerStats.collectAsState()
    val vehicles by vm.vehicles.collectAsState()
    val connection by vm.connection.collectAsState()
    val reportMessage by vm.reportMessage.collectAsState()
    val reportFile by vm.reportFile.collectAsState()
    val context = LocalContext.current
    var logExpanded by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
            Text(
                "AutoPilot Intelligence 1.0.0 · generic OBD-II",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            InstrumentCard {
                SectionHeading("Appearance")
                Spacer(Modifier.height(8.dp))
                Text("Theme", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            label = when (mode) {
                                ThemeMode.DARK -> "Dark"
                                ThemeMode.LIGHT -> "Light"
                                ThemeMode.SYSTEM -> "System"
                            },
                            selected = settings.themeMode == mode,
                            onClick = { vm.setTheme(mode) },
                        )
                    }
                }
                Divider()
                Text("Units", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip("Metric", settings.unitSystem == "METRIC", { vm.setUnits("METRIC") })
                    FilterChip("Imperial", settings.unitSystem == "IMPERIAL", { vm.setUnits("IMPERIAL") })
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Applies to live dashboards: temperature (°F), pressure (psi), speed (mph) and " +
                        "distance (mi). Stored telemetry, CSV exports and PDF reports keep metric SI values " +
                        "so history stays comparable.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Connection")
                Spacer(Modifier.height(8.dp))
                MetricRow("Adapter", session.adapterInfo?.displayName ?: "Not connected")
                MetricRow("Transport", session.adapterInfo?.transport ?: "—")
                MetricRow("Protocol", session.protocol?.name ?: "—")
                MetricRow("Supported PIDs", session.supportedPids.size.toString())
                MetricRow("Scheduler cycles", schedulerStats.cycleCount.toString())
                MetricRow("Median poll latency", "${schedulerStats.lastPollLatencyMs} ms")
                MetricRow("Target cycle", "${schedulerStats.targetCycleMs} ms")
                Spacer(Modifier.height(8.dp))
                Row {
                    OutlinedButton(onClick = onOpenConnect) { Text("Manage connection") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { vm.rediscoverPids() }) { Text("Re-discover PIDs") }
                }
                connection.lastError?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Amber)
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Vehicles")
                Spacer(Modifier.height(8.dp))
                if (vehicles.isEmpty()) {
                    Text("No vehicle profiles yet.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                }
                vehicles.forEach { vehicle ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(vehicle.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(
                                    vehicle.vin ?: "No VIN",
                                    vehicle.protocol,
                                    if (vehicle.isDemo) "DEMO" else null,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = AutoPilotColors.TextTertiary,
                            )
                        }
                        if (session.vehicle?.id != vehicle.id) {
                            TextButton(onClick = {
                                vm.switchVehicle(vehicle)
                            }) { Text("Use") }
                        } else {
                            Text("Active", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "A profile is created automatically the first time you connect. Profile fields describe your " +
                        "own vehicle; they are never uploaded.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Data & privacy")
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    label = "Keep screen on while connected",
                    description = "Prevents the display from sleeping during a live session.",
                    checked = settings.keepScreenOn,
                    onChange = { vm.setKeepScreenOn(it) },
                )
                ToggleRow(
                    label = "Verbose adapter log",
                    description = "Records raw adapter traffic in a process-local debug buffer. Disabled by default.",
                    checked = settings.verboseLogging,
                    onChange = { vm.setVerboseLogging(it) },
                )
                ToggleRow(
                    label = "Haptic feedback",
                    description = "Vibrates on code clear confirmations and connection events.",
                    checked = settings.hapticsEnabled,
                    onChange = { vm.setHaptics(it) },
                )
                Divider()
                Text("Telemetry retention: ${settings.telemetryRetentionDays} days", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    listOf(7, 30, 90, 365).forEach { days ->
                        FilterChip("$days d", settings.telemetryRetentionDays == days, { vm.setRetention(days) })
                    }
                }
                Divider()
                Text(
                    "All data lives in the app's private storage. There is no account, no cloud sync and no " +
                        "automatic upload of VIN, telemetry or diagnostic history. A file leaves the device only " +
                        "when you tap Share on an export and pick a destination yourself.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Reports")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.exportCsvSnapshot() }) { Text("CSV snapshot") }
                    OutlinedButton(onClick = { vm.exportLiveCsv(1) }) { Text("Last hour CSV") }
                }
                reportMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Teal)
                    reportFile?.let { file ->
                        Spacer(Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(onClick = { vm.shareReport(file, context) }) { Text("Share file") }
                            Text(
                                "${file.sizeBytes / 1024} KB",
                                style = MaterialTheme.typography.labelSmall,
                                color = AutoPilotColors.TextTertiary,
                            )
                        }
                    }
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Diagnostics & support", trailing = {
                    TextButton(onClick = {
                        logText = vm.diagnosticLog()
                        logExpanded = !logExpanded
                    }) { Text(if (logExpanded) "Hide log" else "Show log") }
                })
                Spacer(Modifier.height(8.dp))
                Text(
                    "AutoPilot supports generic OBD-II only. Manufacturer-specific modules (ABS, SRS, transmission " +
                        "bodies) are not accessible with a generic ELM327 in this release.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Adapter compatibility: Bluetooth Classic SPP adapters are the most reliable. BLE adapters need " +
                        "a discoverable serial characteristic. Wi-Fi adapters need the correct TCP host/port. USB " +
                        "serial requires a vendor driver that is not bundled.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
                if (logExpanded) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        logText.ifBlank { "No log entries." },
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                        maxLines = 40,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("About")
                Spacer(Modifier.height(6.dp))
                Text(
                    "AutoPilot Intelligence 1.0.0 (Phase 1). Offline-first. Built with Kotlin, Jetpack Compose, Room " +
                        "and coroutines. No analytics, no ads, no telemetry leaves the device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(description, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
