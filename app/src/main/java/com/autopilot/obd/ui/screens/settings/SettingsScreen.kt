package com.autopilot.obd.ui.screens.settings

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.Divider
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.SegmentedControl
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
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
    var editing by remember { mutableStateOf<VehicleEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader(title = "Settings", subtitle = "Appearance, units, data and vehicles") }

        item {
            InstrumentCard {
                SectionHeading("Appearance")
                Spacer(Modifier.height(12.dp))
                val modes = listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.BLACK, ThemeMode.SYSTEM)
                SegmentedControl(
                    options = listOf("Light", "Dark", "Black", "System"),
                    selectedIndex = modes.indexOf(settings.themeMode).coerceAtLeast(0),
                    onSelect = { vm.setTheme(modes[it]) },
                )
                Spacer(Modifier.height(16.dp))
                Text("Units", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                SegmentedControl(
                    options = listOf("Metric", "Imperial"),
                    selectedIndex = if (settings.unitSystem == "IMPERIAL") 1 else 0,
                    onSelect = { vm.setUnits(if (it == 1) "IMPERIAL" else "METRIC") },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Applies to every screen: temperature (°F), pressure (psi), speed (mph), distance (mi) and economy (US mpg). " +
                        "Stored telemetry, CSV exports and PDF reports always use metric SI so history stays comparable.",
                    style = MaterialTheme.typography.bodySmall,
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
                MetricRow("Polling cycles", schedulerStats.cycleCount.toString())
                MetricRow("Last poll latency", "${schedulerStats.lastPollLatencyMs} ms")
                MetricRow("Target cycle", "${schedulerStats.targetCycleMs} ms")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Manage connection", onOpenConnect, kind = ButtonKind.Secondary, compact = true)
                    AppButton("Re-discover PIDs", { vm.rediscoverPids() }, kind = ButtonKind.Secondary, compact = true)
                }
                connection.lastError?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Amber)
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Vehicles")
                Spacer(Modifier.height(8.dp))
                if (vehicles.isEmpty()) {
                    Text(
                        "No vehicle profiles yet. One is created automatically the first time you connect.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
                vehicles.forEachIndexed { index, vehicle ->
                    if (index > 0) Divider()
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(vehicle.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(
                                    listOfNotNull(vehicle.manufacturer, vehicle.model, vehicle.modelYear?.toString()).joinToString(" ").ifBlank { null },
                                    vehicle.vin ?: "No VIN",
                                    if (vehicle.isDemo) "Demo" else null,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = AutoPilotColors.TextTertiary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (!vehicle.isDemo) {
                            AppButton("Edit", { editing = vehicle }, kind = ButtonKind.Ghost, compact = true)
                        }
                        if (session.vehicle?.id != vehicle.id) {
                            AppButton("Use", { vm.switchVehicle(vehicle) }, kind = ButtonKind.Secondary, compact = true)
                        } else {
                            StatusBadge("Active", AutoPilotColors.Brand)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Profile fields stay on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Data and privacy")
                Spacer(Modifier.height(4.dp))
                ToggleRow(
                    label = "Keep screen on while connected",
                    description = "Stops the display sleeping during a live session.",
                    checked = settings.keepScreenOn,
                    onChange = { vm.setKeepScreenOn(it) },
                )
                ToggleRow(
                    label = "Haptic feedback",
                    description = "A short vibration when you run a scan or confirm clearing codes.",
                    checked = settings.hapticsEnabled,
                    onChange = { vm.setHaptics(it) },
                )
                ToggleRow(
                    label = "Online spec lookup",
                    description = "Off by default. When on, the VIN (nothing else) is sent once per car to the free US NHTSA database to fill in engine specs. Most Indian VINs are not listed there; the built-in catalog covers those.",
                    checked = settings.onlineSpecLookup,
                    onChange = { vm.setOnlineSpecLookup(it) },
                )
                ToggleRow(
                    label = "Automatic trips",
                    description = "Logs every drive (engine start to stop) with a report card. Stored on this phone only.",
                    checked = settings.autoTrips,
                    onChange = { vm.setAutoTrips(it) },
                )
                if (settings.autoTrips) {
                    ToggleRow(
                        label = "Save sensor data of every trip",
                        description = "Records every sensor during each trip, so you can open the charts later. Uses a few MB per hour of driving.",
                        checked = settings.recordTrips,
                        onChange = { vm.setRecordTrips(it) },
                    )
                    if (settings.recordTrips) {
                        var sizeMb by remember { mutableStateOf<Double?>(null) }
                        LaunchedEffect(settings.tripRecordingsKept) { sizeMb = vm.databaseSizeMb() }
                        Text("Keep sensor data of the last", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(10, 30, 100).forEach { n ->
                                com.autopilot.obd.ui.components.FilterChip("$n trips", settings.tripRecordingsKept == n, { vm.setTripRecordingsKept(n) })
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Older trips keep their figures and health values; only the second-by-second data goes. Trips you mark \"Keep\" stay." +
                                (sizeMb?.let { " App data now: %.0f MB.".format(it) } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
                ToggleRow(
                    label = "Voice coaching",
                    description = "Speaks short driving tips using the phone's text-to-speech, at most every 20 seconds.",
                    checked = settings.voiceCoaching,
                    onChange = { vm.setVoiceCoaching(it) },
                )
                ToggleRow(
                    label = "Verbose adapter log",
                    description = "Records raw adapter traffic in a temporary in-memory buffer. Off by default.",
                    checked = settings.verboseLogging,
                    onChange = { vm.setVerboseLogging(it) },
                )
                Divider()
                Text("Telemetry retention", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Raw samples older than ${settings.telemetryRetentionDays} days are deleted automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                    listOf(7, 30, 90, 365).forEach { days ->
                        FilterChip("$days d", settings.telemetryRetentionDays == days, { vm.setRetention(days) })
                    }
                }
                Divider()
                Text(
                    "All data lives in the app's private storage. There is no account and no cloud sync. Readings, trips and " +
                        "fault history are never uploaded. The app goes online for two things only: checking GitHub for " +
                        "app updates, and the VIN lookup above if you turn it on. A file leaves the phone only when you " +
                        "tap Share and choose where it goes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Exports")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("CSV snapshot", { vm.exportCsvSnapshot() }, kind = ButtonKind.Secondary, icon = AppIcons.Doc, compact = true)
                    AppButton("Last hour CSV", { vm.exportLiveCsv(1) }, kind = ButtonKind.Secondary, icon = AppIcons.Doc, compact = true)
                }
                reportMessage?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Brand)
                    reportFile?.let { file ->
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppButton("Share file", { vm.shareReport(file, context) }, icon = AppIcons.Share, compact = true)
                            Text("${file.sizeBytes / 1024} KB", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                        }
                    }
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Support", trailing = {
                    AppButton(
                        if (logExpanded) "Hide log" else "Show log",
                        {
                            logText = vm.diagnosticLog()
                            logExpanded = !logExpanded
                        },
                        kind = ButtonKind.Ghost,
                        compact = true,
                    )
                })
                Spacer(Modifier.height(8.dp))
                Text(
                    "AutoPilot reads generic OBD-II only. Manufacturer-specific modules such as ABS, airbag and " +
                        "transmission controllers are not reachable with a generic ELM327 in this release.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Bluetooth Classic adapters are the most reliable. BLE adapters need a discoverable serial " +
                        "characteristic. Wi-Fi adapters need the right host and port. USB serial needs a vendor " +
                        "driver that is not bundled.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
                if (logExpanded) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        logText.ifBlank { "No log entries." },
                        style = MaterialTheme.typography.bodySmall,
                        color = AutoPilotColors.TextSecondary,
                        maxLines = 40,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        item {
            val updateScope = rememberCoroutineScope()
            val updateContext = LocalContext.current
            InstrumentCard {
                SectionHeading("App updates", trailing = {
                    AppButton("Check for updates", { updateScope.launch { com.autopilot.obd.update.AppUpdater.check(updateContext.applicationContext, manual = true) } }, kind = ButtonKind.Ghost, compact = true)
                })
                Spacer(Modifier.height(6.dp))
                Text(
                    "Installed: ${com.autopilot.obd.update.AppUpdater.currentVersion}. New versions are published on GitHub (${com.autopilot.obd.update.AppUpdater.REPO}); the app checks when you open it and every hour while it is open, but not while a car is connected. It offers to download and install them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        item {
            Text(
                "AutoPilot Intelligence ${com.autopilot.obd.update.AppUpdater.currentVersion} · Offline-first · No analytics, no ads, no tracking.",
                style = MaterialTheme.typography.bodySmall,
                color = AutoPilotColors.TextTertiary,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }

    editing?.let { vehicle ->
        EditVehicleDialog(
            vehicle = vehicle,
            onDismiss = { editing = null },
            onSave = { name, make, model, year, fuel ->
                vm.updateVehicleProfile(vehicle.id, name, make, model, year, fuel, vehicle.engine)
                editing = null
            },
        )
    }
}

@Composable
private fun EditVehicleDialog(
    vehicle: VehicleEntity,
    onDismiss: () -> Unit,
    onSave: (String, String?, String?, Int?, String?) -> Unit,
) {
    var name by remember { mutableStateOf(vehicle.name) }
    var make by remember { mutableStateOf(vehicle.manufacturer.orEmpty()) }
    var model by remember { mutableStateOf(vehicle.model.orEmpty()) }
    var year by remember { mutableStateOf(vehicle.modelYear?.toString().orEmpty()) }
    var fuel by remember { mutableStateOf(vehicle.fuelType.orEmpty()) }
    val shape = RoundedCornerShape(12.dp)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Edit vehicle", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Profile name") }, singleLine = true, shape = shape, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(make, { make = it }, label = { Text("Make") }, singleLine = true, shape = shape, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true, shape = shape, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        year,
                        { v -> year = v.filter { it.isDigit() }.take(4) },
                        label = { Text("Year") },
                        singleLine = true,
                        shape = shape,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(fuel, { fuel = it }, label = { Text("Fuel") }, singleLine = true, shape = shape, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        name.trim(),
                        make.trim().ifBlank { null },
                        model.trim().ifBlank { null },
                        year.toIntOrNull()?.takeIf { it in 1950..2100 },
                        fuel.trim().ifBlank { null },
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
private fun ToggleRow(label: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
