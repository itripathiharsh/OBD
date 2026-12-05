package com.autopilot.obd.ui.screens.vehicle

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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.core.common.Units
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.ArcGauge
import com.autopilot.obd.ui.components.BigValue
import com.autopilot.obd.ui.components.Divider
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.SensorCard
import com.autopilot.obd.ui.components.Sparkline
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay

/** Shared scaffold for the five specialist dashboards. */
@Composable
private fun DashboardScaffold(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) { Text("← Back") }
                Spacer(Modifier.weight(1f))
            }
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

private fun reading(map: Map<Int, SensorReading>, pid: Int) = map[pid]

object VehicleScreens {

    // -------------------------------------------------------------- Engine

    @Composable
    fun Engine(vm: AutoPilotViewModel, onBack: () -> Unit) {
        val readings by vm.readings.collectAsState()
        val session by vm.sessionState.collectAsState()
        val buffer = vm.telemetryBuffer
        val supported = PidRegistry.all()
        val rpmHistory = remember(readings) { buffer.series(0x0C) }

        DashboardScaffold(
            title = "Engine",
            subtitle = "Live powertrain parameters · ${session.supportedPids.size} supported PIDs",
            onBack = onBack,
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ArcGauge(
                        value = reading(readings, 0x0C)?.value,
                        min = 0.0,
                        max = 7000.0,
                        unit = "rpm",
                        label = "Engine speed",
                        decimals = 0,
                        dangerFrom = 6200.0,
                        warnFrom = 5000.0,
                        demo = session.isDemo,
                        size = 180.dp,
                        modifier = Modifier.weight(1f),
                    )
                    Column(Modifier.weight(1f)) {
                        ArcGauge(
                            value = reading(readings, 0x04)?.value,
                            min = 0.0,
                            max = 100.0,
                            unit = "%",
                            label = "Calculated load",
                            decimals = 0,
                            warnFrom = 85.0,
                            demo = session.isDemo,
                            size = 180.dp,
                        )
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("RPM history", trailing = {
                        Text(
                            "${rpmHistory.size} samples",
                            style = MaterialTheme.typography.labelSmall,
                            color = AutoPilotColors.TextTertiary,
                        )
                    })
                    Spacer(Modifier.height(8.dp))
                    Sparkline(points = rpmHistory, accent = MaterialTheme.colorScheme.primary)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("Coolant", "PID 05", reading(readings, 0x05), Modifier.weight(1f), -40.0, 130.0, warnAbove = 105.0)
                    SensorCard("Intake air", "PID 0F", reading(readings, 0x0F), Modifier.weight(1f), -40.0, 90.0)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("Throttle", "PID 11", reading(readings, 0x11), Modifier.weight(1f), 0.0, 100.0)
                    SensorCard("Timing advance", "PID 0E", reading(readings, 0x0E), Modifier.weight(1f), -20.0, 60.0)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("MAF", "PID 10", reading(readings, 0x10), Modifier.weight(1f), 0.0, 120.0)
                    SensorCard("MAP", "PID 0B", reading(readings, 0x0B), Modifier.weight(1f), 0.0, 255.0)
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Fuel trim")
                    Spacer(Modifier.height(4.dp))
                    TrimRow("Short term Bank 1", reading(readings, 0x06))
                    TrimRow("Long term Bank 1", reading(readings, 0x07))
                    if (reading(readings, 0x08) != null) TrimRow("Short term Bank 2", reading(readings, 0x08))
                    if (reading(readings, 0x09) != null) TrimRow("Long term Bank 2", reading(readings, 0x09))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Fuel trims beyond ±10% (short term) or ±15% (long term) sustained deserve investigation. " +
                            "Positive values add fuel; negative values remove it.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Oxygen sensors")
                    Spacer(Modifier.height(4.dp))
                    val o2Pids = listOf(0x14, 0x15, 0x18, 0x19, 0x1A, 0x1B)
                    val any = o2Pids.any { reading(readings, it)?.value != null }
                    if (!any) {
                        Text(
                            "No conventional oxygen sensor voltage reported. Vehicles with wide-band sensors expose " +
                                "equivalence ratio (PID 44) instead.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AutoPilotColors.TextTertiary,
                        )
                    }
                    o2Pids.forEach { pid ->
                        val r = reading(readings, pid) ?: return@forEach
                        if (r.value != null) {
                            val definition = PidRegistry.find(pid)
                            MetricRow(definition?.shortName ?: "O2", "%.3f".format(r.value), "V")
                        }
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Sensor availability")
                    Spacer(Modifier.height(6.dp))
                    val rows = supported.filter { it.category.label == "Engine" || it.category.label == "Air & intake" }
                    val availableCount = rows.count { reading(readings, it.pid)?.status == DataStatus.AVAILABLE }
                    MetricRow("Engine/air PIDs discovered", rows.size.toString())
                    MetricRow("Currently reporting", availableCount.toString())
                    MetricRow("Unsupported", (rows.size - availableCount).coerceAtLeast(0).toString())
                }
            }
        }
    }

    @Composable
    private fun TrimRow(label: String, reading: SensorReading?) {
        val value = reading?.value
        val color = when {
            value == null -> AutoPilotColors.TextTertiary
            kotlin.math.abs(value) > 15 -> AutoPilotColors.Red
            kotlin.math.abs(value) > 10 -> AutoPilotColors.Amber
            else -> MaterialTheme.colorScheme.onSurface
        }
        MetricRow(label, reading?.displayValue ?: "—", "%", valueColor = color)
    }

    // -------------------------------------------------------------- Vehicle

    @Composable
    fun Vehicle(vm: AutoPilotViewModel, onBack: () -> Unit) {
        val readings by vm.readings.collectAsState()
        val session by vm.sessionState.collectAsState()
        val speedHistory = remember(readings) { vm.telemetryBuffer.series(0x0D) }

        DashboardScaffold(
            title = "Vehicle",
            subtitle = "Road speed, distance and identification",
            onBack = onBack,
        ) {
            item {
                InstrumentCard {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            BigValue(
                                value = reading(readings, 0x0D)?.value?.let { "%.0f".format(it) } ?: "—",
                                unit = "km/h",
                                caption = "Vehicle speed",
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                reading(readings, 0x0D)?.status?.label ?: "No data",
                                style = MaterialTheme.typography.labelSmall,
                                color = AutoPilotColors.TextTertiary,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Sparkline(points = speedHistory, accent = AutoPilotColors.Green)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("Engine run time", "PID 1F", reading(readings, 0x1F), Modifier.weight(1f), 0.0, 7200.0)
                    SensorCard("Distance with MIL", "PID 21", reading(readings, 0x21), Modifier.weight(1f), 0.0, 1000.0)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("Ambient air", "PID 46", reading(readings, 0x46), Modifier.weight(1f), -40.0, 60.0)
                    SensorCard("Fuel level", "PID 2F", reading(readings, 0x2F), Modifier.weight(1f), 0.0, 100.0, warnBelow = 10.0)
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Identification")
                    Spacer(Modifier.height(4.dp))
                    MetricRow("Profile", session.vehicle?.name ?: "—")
                    MetricRow("VIN", session.vin ?: session.vehicle?.vin ?: "Not reported")
                    MetricRow("Protocol", session.protocol?.name ?: "—")
                    MetricRow("Adapter", session.adapterInfo?.displayName ?: "—")
                    MetricRow("Fuel type", session.vehicle?.fuelType ?: "—")
                    MetricRow("First connection", session.vehicle?.firstConnectionMs?.let { formatTime(it) } ?: "—")
                    MetricRow("Last connection", session.vehicle?.lastConnectionMs?.let { formatTime(it) } ?: "—")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Distance and run-time values come from the ECU and reset under different conditions: " +
                            "PID 21 counts distance with the MIL on, PID 1F is time since the engine started.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------- Fuel

    @Composable
    fun Fuel(vm: AutoPilotViewModel, onBack: () -> Unit) {
        val readings by vm.readings.collectAsState()
        val session by vm.sessionState.collectAsState()

        val fuelRate = reading(readings, 0x5E)?.value
        val speed = reading(readings, 0x0D)?.value
        val estimatedL100 = if (fuelRate != null && speed != null && speed > 5.0) fuelRate / speed * 100.0 else null

        DashboardScaffold(
            title = "Fuel",
            subtitle = "Consumption and mixture control",
            onBack = onBack,
        ) {
            item {
                InstrumentCard(accent = if (session.isDemo) AutoPilotColors.Amber else null) {
                    SectionHeading("Consumption", trailing = {
                        if (session.isDemo) StatusBadge("DEMO", AutoPilotColors.Amber, filled = true)
                    })
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(
                                estimatedL100?.let { "%.1f".format(it) } ?: "—",
                                style = DataDisplay,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text("L/100 km · ESTIMATED", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Blue)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                fuelRate?.let { "%.2f".format(it) } ?: "—",
                                style = DataDisplay,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text("L/h · PID 5E", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Consumption is calculated from the ECU's fuel-rate PID and vehicle speed. It is an estimate: " +
                            "it depends on the PID being supported and on speed being non-zero. It is not a measured " +
                            "tank-to-wheel figure.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("Fuel level", "PID 2F", reading(readings, 0x2F), Modifier.weight(1f), 0.0, 100.0, warnBelow = 12.0)
                    SensorCard("Fuel pressure", "PID 0A", reading(readings, 0x0A), Modifier.weight(1f), 0.0, 765.0)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("Rail pressure", "PID 23", reading(readings, 0x23), Modifier.weight(1f), 0.0, 200_000.0)
                    SensorCard("Ethanol", "PID 52", reading(readings, 0x52), Modifier.weight(1f), 0.0, 100.0)
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Mixture control")
                    Spacer(Modifier.height(4.dp))
                    TrimRow("Short term Bank 1", reading(readings, 0x06))
                    TrimRow("Long term Bank 1", reading(readings, 0x07))
                    val trim2 = reading(readings, 0x08)
                    if (trim2 != null) TrimRow("Short term Bank 2", trim2)
                    MetricRow("Commanded equivalence", reading(readings, 0x44)?.displayValue ?: "—", "λ")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Equivalence ratio 1.000 is stoichiometric. Higher values indicate a lean command.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------- Electrical

    @Composable
    fun Electrical(vm: AutoPilotViewModel, onBack: () -> Unit) {
        val readings by vm.readings.collectAsState()
        val session by vm.sessionState.collectAsState()
        val voltageHistory = remember(readings) { vm.telemetryBuffer.series(0x42) }
        val voltage = reading(readings, 0x42)?.value
        val batteryCodes = session.lastScan?.stored?.filter {
            it.code.startsWith("P056") || it.code.startsWith("P060") || it.code.startsWith("B")
        }.orEmpty()

        DashboardScaffold(
            title = "Electrical",
            subtitle = "Control module supply voltage",
            onBack = onBack,
        ) {
            item {
                InstrumentCard(accent = if (voltage != null && voltage < 12.2) AutoPilotColors.Amber else null) {
                    SectionHeading("Module voltage", trailing = {
                        StatusBadge(
                            text = when {
                                voltage == null -> "NO DATA"
                                voltage < 12.2 -> "LOW"
                                voltage > 15.0 -> "HIGH"
                                else -> "NORMAL"
                            },
                            color = when {
                                voltage == null -> AutoPilotColors.TextTertiary
                                voltage < 12.2 || voltage > 15.0 -> AutoPilotColors.Amber
                                else -> AutoPilotColors.Green
                            },
                            filled = true,
                        )
                    })
                    Spacer(Modifier.height(8.dp))
                    Text(
                        voltage?.let { "%.2f V".format(it) } ?: "—",
                        style = DataDisplay,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(6.dp))
                    Sparkline(points = voltageHistory, accent = AutoPilotColors.Teal, minOverride = null)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "This is the voltage measured by the engine control module, not a battery test. A healthy " +
                            "reading with the engine running is roughly 13.0-14.8 V. It does not tell you the battery's " +
                            "state of health or cold-cranking ability.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Voltage observations")
                    Spacer(Modifier.height(4.dp))
                    val min = voltageHistory.minOfOrNull { it.second }
                    val max = voltageHistory.maxOfOrNull { it.second }
                    val swing = if (min != null && max != null) max - min else null
                    MetricRow("Minimum in session", min?.let { "%.2f".format(it) } ?: "—", "V")
                    MetricRow("Maximum in session", max?.let { "%.2f".format(it) } ?: "—", "V")
                    MetricRow("Swing", swing?.let { "%.2f".format(it) } ?: "—", "V")
                    MetricRow("Samples", voltageHistory.size.toString())
                    if (swing != null && swing > 0.6) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Large voltage swings at idle can indicate a failing alternator, a slipping belt or a " +
                                "poor ground connection.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AutoPilotColors.Amber,
                        )
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Related fault codes")
                    Spacer(Modifier.height(4.dp))
                    if (batteryCodes.isEmpty()) {
                        Text(
                            "No electrical fault codes in the last scan.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AutoPilotColors.TextTertiary,
                        )
                    } else {
                        batteryCodes.forEach { code ->
                            MetricRow(code.code, code.standardDescription ?: "See diagnostic centre")
                        }
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------- Emissions

    @Composable
    fun Emissions(vm: AutoPilotViewModel, onBack: () -> Unit) {
        val readings by vm.readings.collectAsState()
        val session by vm.sessionState.collectAsState()
        val readiness = session.readiness

        DashboardScaffold(
            title = "Emissions",
            subtitle = "Readiness monitors, catalyst and oxygen sensors",
            onBack = onBack,
        ) {
            item {
                InstrumentCard(accent = if (session.lastScan?.milOn == true) AutoPilotColors.Red else null) {
                    SectionHeading("Malfunction indicator lamp")
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (session.lastScan?.milOn == true) "MIL is ON" else "MIL is OFF",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (session.lastScan?.milOn == true) AutoPilotColors.Red else AutoPilotColors.Green,
                        )
                        StatusBadge(
                            text = if (session.lastScan?.milOn == true) "ACTION NEEDED" else "NO LAMP",
                            color = if (session.lastScan?.milOn == true) AutoPilotColors.Red else AutoPilotColors.Green,
                            filled = true,
                        )
                    }
                    if (session.lastScan == null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Run a diagnostic scan to read the MIL state and readiness monitors.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AutoPilotColors.TextTertiary,
                        )
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading(
                        "Readiness monitors",
                        trailing = {
                            if (readiness.available) {
                                Text(
                                    "${readiness.completeCount}/${readiness.supported.size} complete",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AutoPilotColors.TextTertiary,
                                )
                            }
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    if (!readiness.available) {
                        Text(
                            "Readiness data was not returned. This can happen on older vehicles or after a recent " +
                                "battery disconnect.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AutoPilotColors.TextTertiary,
                        )
                    } else {
                        Text(
                            if (readiness.sparkIgnition) "Spark ignition (petrol) monitors" else "Compression ignition (diesel) monitors",
                            style = MaterialTheme.typography.labelSmall,
                            color = AutoPilotColors.TextTertiary,
                        )
                        Spacer(Modifier.height(8.dp))
                        readiness.monitors.forEach { monitor ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(monitor.key.label, style = MaterialTheme.typography.bodyMedium)
                                    if (monitor.state != MonitorState.UNSUPPORTED) {
                                        Text(
                                            monitor.key.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AutoPilotColors.TextTertiary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                StatusBadge(
                                    text = monitor.state.label,
                                    color = when (monitor.state) {
                                        MonitorState.COMPLETE -> AutoPilotColors.Green
                                        MonitorState.INCOMPLETE -> AutoPilotColors.Amber
                                        MonitorState.UNSUPPORTED -> AutoPilotColors.TextTertiary
                                    },
                                )
                            }
                        }
                        if (readiness.incompleteCount > 0) {
                            Divider()
                            Text(
                                "Incomplete monitors are expected after clearing codes or disconnecting the battery. " +
                                    "They complete only after the manufacturer's specific drive cycle is performed — " +
                                    "idling in the driveway is usually not enough.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AutoPilotColors.Amber,
                            )
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SensorCard("Catalyst B1S1", "PID 3C", reading(readings, 0x3C), Modifier.weight(1f), 0.0, 900.0, warnAbove = 850.0)
                    SensorCard("EVAP pressure", "PID 32", reading(readings, 0x32), Modifier.weight(1f), -8000.0, 2000.0)
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Oxygen sensor activity")
                    Spacer(Modifier.height(4.dp))
                    val pids = listOf(0x14 to "Bank 1 sensor 1", 0x15 to "Bank 1 sensor 2", 0x18 to "Bank 2 sensor 1")
                    var any = false
                    pids.forEach { (pid, label) ->
                        val r = reading(readings, pid)
                        if (r?.value != null) {
                            any = true
                            MetricRow(label, "%.3f".format(r.value), "V")
                        }
                    }
                    if (!any) {
                        Text(
                            "Conventional O2 voltage is not exposed by this vehicle. Wide-band sensors report " +
                                "equivalence ratio instead, which is available on the Fuel screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AutoPilotColors.TextTertiary,
                        )
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Emissions-related parameters")
                    Spacer(Modifier.height(4.dp))
                    MetricRow("Commanded EGR", reading(readings, 0x2C)?.displayValue ?: "—", "%")
                    MetricRow("Commanded EVAP purge", reading(readings, 0x2E)?.displayValue ?: "—", "%")
                    MetricRow("DPF temperature", reading(readings, 0x7C)?.displayValue ?: "—", "°C")
                    MetricRow("Distance since codes cleared", reading(readings, 0x31)?.displayValue ?: "—", "km")
                }
            }
        }
    }
}

private fun formatTime(epochMs: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(epochMs))
