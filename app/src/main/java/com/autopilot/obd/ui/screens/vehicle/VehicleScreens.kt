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
import com.autopilot.obd.ui.components.ScreenHeader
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
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader(title = title, subtitle = subtitle, onBack = onBack) }
        content()
    }
}

private fun reading(map: Map<Int, SensorReading>, pid: Int) = map[pid]

/** Value and unit in the units the user picked. */
@Composable
private fun shownIn(map: Map<Int, SensorReading>, pid: Int): Pair<String, String> {
    val imperial = com.autopilot.obd.ui.format.LocalImperial.current
    val d = PidRegistry.find(pid) ?: return "—" to ""
    val v = map[pid]?.value ?: return "—" to com.autopilot.obd.ui.format.UnitDisplay.unitLabel(d, imperial)
    val m = com.autopilot.obd.ui.format.UnitDisplay.convert(d, v, imperial)
    return "%.${d.decimals}f".format(m.value) to m.unit
}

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
                InstrumentCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        ArcGauge(
                            value = reading(readings, 0x0C)?.value,
                            min = 0.0,
                            max = 7000.0,
                            unit = "rpm",
                            label = "Engine speed",
                            decimals = 0,
                            dangerFrom = 6200.0,
                            warnFrom = 5000.0,
                            size = 150.dp,
                        )
                        ArcGauge(
                            value = reading(readings, 0x04)?.value,
                            min = 0.0,
                            max = 100.0,
                            unit = "%",
                            label = "Calculated load",
                            decimals = 0,
                            warnFrom = 85.0,
                            size = 150.dp,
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
                    val o2Pids = (0x14..0x1B).toList()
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
                                value = shownIn(readings, 0x0D).first,
                                unit = shownIn(readings, 0x0D).second,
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

        val analysis by vm.analysis.collectAsState()
        val specs by vm.specs.collectAsState()
        val imperial = com.autopilot.obd.ui.format.LocalImperial.current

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
                    Text(
                        "The same figures as the Analysis tab. Tap a box to see whether the car measured it or the app " +
                            "calculated it. Neither is a tank-to-tank measurement.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
            item {
                val m = com.autopilot.obd.analysis.MetricKnowledge
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(m.fuelRate(analysis, specs) to m.instantEconomy(analysis, specs), m.avgEconomy(analysis, specs) to m.fuelUsed(analysis)).forEach { (a, b) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            com.autopilot.obd.ui.components.InsightTile(a, imperial, Modifier.weight(1f))
                            com.autopilot.obd.ui.components.InsightTile(b, imperial, Modifier.weight(1f))
                        }
                    }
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
        val voltage = reading(readings, 0x42)?.takeIf { it.status.isUsable }?.value
        val analysis by vm.analysis.collectAsState()
        val level = com.autopilot.obd.analysis.PidKnowledge.evaluate(0x42, voltage, analysis.context)
        val batteryCodes = session.lastScan?.stored?.filter {
            it.code.startsWith("P056") || it.code.startsWith("P060") || it.code.startsWith("B")
        }.orEmpty()

        DashboardScaffold(
            title = "Electrical",
            subtitle = "Control module supply voltage",
            onBack = onBack,
        ) {
            item {
                InstrumentCard(accent = if (level.isAlert || level.isWatch) AutoPilotColors.Amber else null) {
                    SectionHeading("Module voltage", trailing = {
                        StatusBadge(
                            text = level.label.uppercase(),
                            color = com.autopilot.obd.ui.components.levelColor(level),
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
                    Sparkline(points = voltageHistory, accent = AutoPilotColors.Brand, minOverride = null)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "This is the voltage measured by the engine control module, not a battery test. With the engine " +
                            "running, 13.0-14.8 V is usual; newer cars with a smart alternator also drop to about 12.3 V " +
                            "for a while on purpose. It does not tell you the battery's health or cold-cranking ability.",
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
                            "Starting the engine and smart alternators both cause swings like this. If the lights also flicker " +
                                "at idle, have the alternator, belt and ground connections checked.",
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
                            when {
                                session.lastScan == null -> "No scan yet. Run a scan to check."
                                session.lastScan?.confirmedClean == true || session.lastScan?.storedRead == com.autopilot.obd.diagnostics.dtc.CodeRead.OK -> "No electrical fault codes in the last scan."
                                else -> "The last scan could not read the codes. Scan again."
                            },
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
                        val scan = session.lastScan
                        val lampColor = when (scan?.milOn) { true -> AutoPilotColors.Red; false -> AutoPilotColors.Green; null -> AutoPilotColors.TextTertiary }
                        Text(
                            when {
                                scan == null -> "Not read yet"
                                scan.milOn == null -> "Could not be read"
                                scan.milOn -> "MIL is ON"
                                else -> "MIL is OFF"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = lampColor,
                        )
                        StatusBadge(
                            text = when (scan?.milOn) { true -> "ACTION NEEDED"; false -> "NO LAMP"; null -> if (scan == null) "NO SCAN" else "SCAN AGAIN" },
                            color = lampColor,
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
                            if (session.lastScan == null) "Not read yet. The diagnostic scan reads it."
                            else "Readiness data was not returned. This can happen on older vehicles or after a recent " +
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
                    val pids = (0x14..0x1B).map { p -> PidRegistry.oxygenPosition(p).let { (bank, sensor) -> p to "Bank $bank sensor $sensor" } }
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
                    shownIn(readings, 0x7C).let { (v, u) -> MetricRow("DPF temperature", v, u) }
                    shownIn(readings, 0x31).let { (v, u) -> MetricRow("Distance since codes cleared", v, u) }
                }
            }
        }
    }
}

private fun formatTime(epochMs: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(epochMs))
