package com.autopilot.obd.ui.screens.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.analysis.PidRange
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.diagnostics.monitor.MonitorGroup
import com.autopilot.obd.diagnostics.monitor.MonitorTest
import com.autopilot.obd.diagnostics.readiness.InspectionReadiness
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.RangeBar
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.components.soft
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.theme.AutoPilotColors
import java.util.Locale

val diagnosticSections = listOf("Codes", "Readiness", "Monitor tests", "Misfire", "Freeze frame", "Vehicle info")

private val pad = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp)

@Composable
private fun Page(content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun connected(vm: AutoPilotViewModel): Boolean {
    val c by vm.connectionState.collectAsState()
    return c == ConnectionState.CONNECTED
}

@Composable
private fun RunCard(title: String, body: String, button: String, running: Boolean, enabled: Boolean, onRun: () -> Unit) {
    InstrumentCard {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppButton(if (running) "Reading…" else button, onRun, enabled = enabled && !running, icon = if (running) null else AppIcons.Refresh, compact = true)
            if (running) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            if (!enabled) {
                Spacer(Modifier.width(12.dp))
                Text("Connect first", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
            }
        }
    }
}

private fun stateColor(state: MonitorState) = when (state) {
    MonitorState.COMPLETE -> AutoPilotColors.Green
    MonitorState.INCOMPLETE -> AutoPilotColors.Amber
    MonitorState.UNSUPPORTED -> AutoPilotColors.TextTertiary
}

// ------------------------------------------------------------------ readiness

@Composable
fun ReadinessPage(vm: AutoPilotViewModel) {
    val session by vm.sessionState.collectAsState()
    val diag by vm.diagnostics.collectAsState()
    val cycle by vm.driveCycleReadiness.collectAsState()
    val deep by vm.deepScan.collectAsState()
    val readings by vm.readings.collectAsState()
    val isConnected = connected(vm)
    LaunchedEffect(isConnected) { if (isConnected && cycle == null) vm.readDriveCycle() }
    val verdict = InspectionReadiness.evaluate(
        scan = session.lastScan,
        readiness = session.readiness,
        modelYear = session.vehicle?.modelYear,
        warmupsSinceClear = readings[0x30]?.value,
        kmSinceClear = readings[0x31]?.value,
    )
    Page {
        item {
            val color = when (verdict.ready) {
                true -> AutoPilotColors.Green
                false -> AutoPilotColors.Red
                null -> AutoPilotColors.TextTertiary
            }
            InstrumentCard(accent = color.takeIf { verdict.ready != null }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(if (verdict.ready == true) AppIcons.Check else AppIcons.Shield, tint = color, size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Emissions self-check", style = MaterialTheme.typography.labelLarge, color = AutoPilotColors.TextTertiary)
                        Text(verdict.headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = if (verdict.ready == null) MaterialTheme.colorScheme.onSurface else color)
                    }
                }
                if (verdict.checks.isNotEmpty()) Spacer(Modifier.height(12.dp))
                verdict.checks.forEach { check ->
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                        val c = when (check.passed) {
                            true -> AutoPilotColors.Green
                            false -> AutoPilotColors.Red
                            null -> AutoPilotColors.TextTertiary
                        }
                        Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(c))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(check.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(com.autopilot.obd.ui.format.UnitText.localize(check.detail, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (session.lastScan == null) {
                    Spacer(Modifier.height(10.dp))
                    AppButton(if (diag.scanning) "Scanning…" else "Run scan", { vm.runDiagnostics() }, enabled = isConnected && !diag.scanning, compact = true, icon = AppIcons.Search)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    InspectionReadiness.SCOPE,
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        item { SectionHeading("Since codes were last cleared") }
        item { MonitorList(session.readiness, "Run a scan to read monitor status (PID 01).") }

        item {
            SectionHeading("This drive cycle") {
                if (deep.readingCycle) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text("Refresh", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = isConnected) { vm.readDriveCycle() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        item {
            val c = cycle
            if (c == null) {
                RunCard(
                    "Monitors this drive (PID 41)",
                    "Shows which monitors have completed since the engine was started, so you can see a drive cycle progressing.",
                    "Read",
                    deep.readingCycle,
                    isConnected,
                ) { vm.readDriveCycle() }
            } else {
                MonitorList(c, "")
            }
        }

        item { SectionHeading("Clear history") }
        item {
            InstrumentCard {
                fun r(pid: Int) = readings[pid]?.value
                val dist = com.autopilot.obd.ui.components.MetricDisplay(com.autopilot.obd.ui.format.LocalImperial.current)
                val km = com.autopilot.obd.analysis.MetricUnit.DISTANCE
                MetricRow("Warm-ups since clear", r(0x30)?.let { "%.0f".format(it) } ?: "—")
                MetricRow("Distance since clear", r(0x31)?.let { "%.0f".format(dist.convert(km, it)) } ?: "—", dist.unitLabel(km))
                MetricRow("Engine time since clear", r(0x4E)?.let { "%.0f".format(it) } ?: "—", "min")
                MetricRow("Distance with MIL on", r(0x21)?.let { "%.0f".format(dist.convert(km, it)) } ?: "—", dist.unitLabel(km), valueColor = if ((r(0x21) ?: 0.0) > 0) AutoPilotColors.Red else MaterialTheme.colorScheme.onSurface)
                MetricRow("Engine time with MIL on", r(0x4D)?.let { "%.0f".format(it) } ?: "—", "min", valueColor = if ((r(0x4D) ?: 0.0) > 0) AutoPilotColors.Red else MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Text("Values show — when the vehicle does not report that PID.", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
        }
    }
}

@Composable
private fun MonitorList(readiness: Readiness, emptyText: String) {
    InstrumentCard {
        if (!readiness.available) {
            Text(emptyText.ifBlank { "Not reported by this vehicle." }, style = MaterialTheme.typography.bodyMedium, color = AutoPilotColors.TextTertiary)
            return@InstrumentCard
        }
        val shown = readiness.monitors.filter { it.available }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Count("Complete", readiness.completeCount, AutoPilotColors.Green)
            Count("Incomplete", readiness.incompleteCount, if (readiness.incompleteCount > 0) AutoPilotColors.Amber else AutoPilotColors.TextTertiary)
            Count("Not supported", readiness.monitors.size - shown.size, AutoPilotColors.TextTertiary)
        }
        Spacer(Modifier.height(10.dp))
        shown.forEach { monitor ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(monitor.key.label, style = MaterialTheme.typography.bodyMedium)
                    Text(monitor.key.description, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                }
                Spacer(Modifier.width(10.dp))
                StatusBadge(monitor.state.label, stateColor(monitor.state))
            }
        }
        Text(
            if (readiness.sparkIgnition) "Spark-ignition monitor set" else "Compression-ignition (diesel) monitor set",
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Count(label: String, n: Int, color: Color) {
    Column {
        Text("$n", style = MaterialTheme.typography.headlineSmall, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

// ------------------------------------------------------------------ mode 06

@Composable
fun MonitorTestsPage(vm: AutoPilotViewModel) {
    val report by vm.monitorTests.collectAsState()
    val deep by vm.deepScan.collectAsState()
    val isConnected = connected(vm)
    Page {
        item {
            RunCard(
                "On-board monitor tests (Service 06)",
                "The ECU's own test results for catalyst, oxygen sensors, EVAP, EGR and misfire, with the pass limits it used. " +
                    "A result close to its limit shows a part wearing out before it sets a code.",
                if (report == null) "Run tests" else "Run again",
                deep.readingTests,
                isConnected,
            ) { vm.readMonitorTests() }
        }
        if (isConnected) item { com.autopilot.obd.ui.screens.connection.AdapterFeatureNote(vm, com.autopilot.obd.obd.services.AdapterCapability.Feature.MONITOR_TESTS) }
        val r = report ?: return@Page
        if (!r.supported) {
            item { StatePanel("Not available", r.note ?: "No results.", accent = AutoPilotColors.TextTertiary, icon = AppIcons.Info) }
            return@Page
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Count("Tests", r.testCount, MaterialTheme.colorScheme.onSurface)
                Count("Passed", r.passedCount, AutoPilotColors.Green)
                Count("Failed", r.failedCount, if (r.failedCount > 0) AutoPilotColors.Red else AutoPilotColors.TextTertiary)
                Count("Not run", r.notRunCount, AutoPilotColors.TextTertiary)
            }
        }
        items(r.groups.filter { it.mid !in 0xA1..0xAD }, key = { it.mid }) { group -> TestGroupCard(group) }
        item {
            Text(
                "Read in ${r.durationMs} ms. Values are scaled with SAE J1979 unit IDs; manufacturer tests without a standard scaling show raw counts. Pass or fail is the ECU's own comparison against its limits.",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun TestGroupCard(group: MonitorGroup) {
    InstrumentCard(accent = if (group.failed > 0) AutoPilotColors.Red else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(group.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Monitor ID %02X · %d test%s".format(group.mid, group.tests.size, if (group.tests.size == 1) "" else "s"), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
            val none = group.notRun == group.tests.size
            StatusBadge(
                if (group.failed > 0) "${group.failed} failed" else if (none) "Not run yet" else if (group.notRun > 0) "${group.tests.size - group.notRun} passed" else "Passed",
                if (group.failed > 0) AutoPilotColors.Red else if (none) AutoPilotColors.TextTertiary else AutoPilotColors.Green,
            )
        }
        group.tests.forEach { TestRow(it) }
    }
}

@Composable
private fun TestRow(t: MonitorTest) {
    fun v(x: Double?, raw: Int) = if (t.scalingKnown && x != null) {
        val d = when {
            x == 0.0 -> 0
            kotlin.math.abs(x) >= 100 -> 0
            kotlin.math.abs(x) >= 10 -> 1
            else -> 3
        }
        "%.${d}f".format(Locale.US, x)
    } else {
        "$raw"
    }
    Column(Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t.testName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                if (t.notRun) "Not run yet" else v(t.value, t.rawValue) + (if (t.unit.isNotBlank()) " ${t.unit}" else ""),
                style = MaterialTheme.typography.labelLarge,
                color = if (t.notRun) AutoPilotColors.TextTertiary else if (t.passed) MaterialTheme.colorScheme.onSurface else AutoPilotColors.Red,
            )
        }
        if (t.notRun) {
            Text("The car has not run this test since codes were cleared. It needs more driving.", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            return@Column
        }
        Spacer(Modifier.height(6.dp))
        val lo = t.rawMin.toDouble()
        val hi = t.rawMax.toDouble()
        val span = (hi - lo).coerceAtLeast(1.0)
        val range = PidRange(lo - span * 0.25, hi + span * 0.25, lo, hi, lo, hi, condition = "")
        val nearLimit = t.nearLimit
        RangeBar(range, t.rawValue.toDouble().coerceIn(range.displayMin, range.displayMax), height = 5.dp, markerColor = when { !t.passed -> AutoPilotColors.Red; nearLimit -> AutoPilotColors.Amber; else -> AutoPilotColors.Green })
        if (nearLimit) Text("Close to its limit: passing now, worth watching", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Amber)
        Text(
            "Limits ${v(t.min, t.rawMin)} – ${v(t.max, t.rawMax)}${if (t.unit.isNotBlank()) " " + t.unit else ""} · TID %02X".format(t.tid),
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
        )
    }
}

// ------------------------------------------------------------------ misfire

@Composable
fun MisfirePage(vm: AutoPilotViewModel) {
    val report by vm.monitorTests.collectAsState()
    val deep by vm.deepScan.collectAsState()
    val isConnected = connected(vm)
    Page {
        item {
            RunCard(
                "Per-cylinder misfire counts",
                "Read from the misfire monitor (Service 06, monitor IDs A1–AD). Shows misfires in the current or last drive cycle and the average over the last ten.",
                if (report == null) "Read misfire data" else "Read again",
                deep.readingTests,
                isConnected,
            ) { vm.readMonitorTests() }
        }
        val r = report ?: return@Page
        if (r.misfire.isEmpty()) {
            item {
                StatePanel(
                    "No per-cylinder data",
                    "This vehicle does not publish misfire counts through Service 06. Many cars only report them after a misfire code sets.",
                    accent = AutoPilotColors.TextTertiary,
                    icon = AppIcons.Info,
                )
            }
            return@Page
        }
        val maxCount = (r.misfire.maxOf { maxOf(it.currentCycle ?: 0, it.averageLast10 ?: 0) }).coerceAtLeast(10)
        item {
            InstrumentCard {
                r.misfireTotalCurrent?.let {
                    MetricRow("All cylinders, this cycle", "$it", valueColor = if (it > 0) AutoPilotColors.Amber else AutoPilotColors.Green)
                    Spacer(Modifier.height(6.dp))
                }
                r.misfire.forEach { c ->
                    val cur = c.currentCycle ?: 0
                    val color = when {
                        cur > 50 -> AutoPilotColors.Red
                        cur > 0 -> AutoPilotColors.Amber
                        else -> AutoPilotColors.Green
                    }
                    Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Cyl ${c.cylinder}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(52.dp))
                        Box(
                            Modifier
                                .weight(1f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth((cur.toFloat() / maxCount).coerceIn(0.02f, 1f))
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(color),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.width(76.dp), horizontalAlignment = Alignment.End) {
                            Text("${c.currentCycle ?: "—"}", style = MaterialTheme.typography.labelLarge, color = color)
                            Text("avg ${c.averageLast10 ?: "—"}", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                        }
                    }
                }
            }
        }
        item {
            Text(
                "A healthy engine shows 0 or single digits. Misfires concentrated on one cylinder point to that cylinder's plug, coil or injector; spread across all cylinders points to fuel, vacuum or ignition supply.",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ freeze frame

@Composable
fun FreezeFramePage(vm: AutoPilotViewModel) {
    val session by vm.sessionState.collectAsState()
    val diag by vm.diagnostics.collectAsState()
    val settings by vm.settings.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val isConnected = connected(vm)
    val frame = session.lastFreezeFrame
    Page {
        item {
            RunCard(
                "Freeze frame (Service 02)",
                "The snapshot of engine conditions the ECU stored at the moment a fault code was set. It is read as part of a full scan.",
                if (session.lastScan == null) "Run scan" else "Scan again",
                diag.scanning,
                isConnected,
            ) { vm.runDiagnostics() }
        }
        if (session.lastScan != null && frame == null) {
            item {
                if (session.freezeFrameError != null) {
                    StatePanel("Could not read the freeze frame", session.freezeFrameError!!, accent = AutoPilotColors.Amber, icon = AppIcons.Alert)
                } else {
                    StatePanel("No freeze frame stored", "Normal when there are no confirmed codes, or after codes are cleared.", accent = AutoPilotColors.Green, icon = AppIcons.Check)
                }
            }
        }
        if (frame != null) {
            item {
                InstrumentCard(accent = AutoPilotColors.Amber) {
                    Text("Captured when this code set", style = MaterialTheme.typography.labelLarge, color = AutoPilotColors.TextTertiary)
                    Text(frame.dtc ?: "Code not reported", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text("Frame ${frame.frameNumber} · ${frame.values.size} values", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
            }
            item {
                InstrumentCard {
                    frame.values.forEach { v ->
                        val definition = PidRegistry.find(v.pid)
                        val shown = if (definition != null && v.value != null) UnitDisplay.convert(definition, v.value, imperial) else null
                        MetricRow(
                            definition?.name ?: v.name,
                            shown?.let { "%.${v.decimals}f".format(it.value) } ?: "—",
                            shown?.unit ?: v.unit,
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ vehicle info

@Composable
fun VehicleInfoPage(vm: AutoPilotViewModel) {
    val info by vm.vehicleInfo.collectAsState()
    val deep by vm.deepScan.collectAsState()
    val session by vm.sessionState.collectAsState()
    val readings by vm.readings.collectAsState()
    val isConnected = connected(vm)
    LaunchedEffect(isConnected) { if (isConnected && info == null) vm.readVehicleInfo() }
    Page {
        item {
            RunCard(
                "Vehicle information (Service 09)",
                "VIN, calibration IDs and verification numbers of the engine software, module names, the ECUs answering on the bus, and how often each monitor gets to run.",
                if (info == null) "Read" else "Read again",
                deep.readingInfo,
                isConnected,
            ) { vm.readVehicleInfo() }
        }
        item { SectionHeading("Identity") }
        item {
            InstrumentCard {
                MetricRow("VIN", info?.vin ?: session.vin ?: "Not reported")
                MetricRow("ECU name", info?.ecuName ?: "Not reported")
                readings[0x1C]?.value?.let { MetricRow("OBD standard", obdStandard(it.toInt())) }
                readings[0x51]?.value?.let { MetricRow("Fuel type (ECU)", fuelType(it.toInt())) }
                MetricRow("Protocol", session.protocol?.name ?: "—")
                MetricRow("Adapter", session.adapterInfo?.displayName ?: "—")
                MetricRow("Supported PIDs", "${session.supportedPids.size}")
            }
        }
        val r = info ?: return@Page
        if (r.calibrationIds.isNotEmpty() || r.cvns.isNotEmpty()) {
            item { SectionHeading("Engine software") }
            item {
                InstrumentCard {
                    r.calibrationIds.forEachIndexed { i, id -> MetricRow("Calibration ID ${i + 1}", id) }
                    r.cvns.forEachIndexed { i, cvn -> MetricRow("Verification no. ${i + 1}", cvn) }
                    Spacer(Modifier.height(4.dp))
                    Text("The CVN changes if the engine software is modified (for example, a remap).", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
            }
        }
        item { SectionHeading("Modules on the bus") }
        item {
            InstrumentCard {
                if (r.ecus.isEmpty()) {
                    Text("Only one module answered, or the survey is not available on this protocol.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                }
                r.ecus.forEach { e ->
                    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(AppIcons.Cpu, size = 34.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            val known = !e.address.contains("?")
                            Text(if (known) e.role else "Responding module", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text((if (known) "Address ${e.address} · " else "Adapter did not report its address · ") + "${e.supportedPids} PIDs in range 01-20", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Generic OBD-II reaches only emissions-related modules. ABS, airbag and body modules use manufacturer protocols an ELM327 cannot address generically.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }
        if (r.monitorRatios.isNotEmpty()) {
            item { SectionHeading("Monitor performance") }
            item {
                InstrumentCard {
                    r.ignitionCycles?.let { MetricRow("Ignition cycles", "$it") }
                    r.obdConditionCount?.let { MetricRow("Drive cycles meeting OBD conditions", "$it") }
                    r.monitorRatios.forEach { m ->
                        val ratio = m.ratio
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Row {
                                Text(m.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text("${m.completions} / ${m.conditions}", style = MaterialTheme.typography.labelLarge)
                            }
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(((ratio ?: 0.0).coerceIn(0.0, 1.0)).toFloat().coerceAtLeast(0.01f))
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if ((ratio ?: 0.0) >= 0.336) AutoPilotColors.Green else AutoPilotColors.Amber),
                                )
                            }
                        }
                    }
                    Text(
                        "Completions per qualifying drive. Regulations expect roughly 0.1–0.336 or better; a monitor that rarely completes takes longer to become ready.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

private fun obdStandard(code: Int) = when (code) {
    1 -> "OBD-II (CARB)"
    2 -> "OBD (EPA)"
    3 -> "OBD and OBD-II"
    4 -> "OBD-I"
    6 -> "EOBD (Europe)"
    7 -> "EOBD and OBD-II"
    9 -> "EOBD, OBD and OBD-II"
    10 -> "JOBD (Japan)"
    13 -> "JOBD, EOBD and OBD-II"
    17 -> "EMD"
    21 -> "OBD for heavy duty (WWH)"
    33 -> "HD EOBD"
    else -> "Code $code"
}

private fun fuelType(code: Int) = when (code) {
    1 -> "Petrol"
    2 -> "Methanol"
    3 -> "Ethanol"
    4 -> "Diesel"
    5 -> "LPG"
    6 -> "CNG"
    8 -> "Electric"
    9 -> "Bi-fuel petrol"
    13 -> "Bi-fuel CNG"
    17 -> "Hybrid petrol"
    19 -> "Hybrid diesel"
    else -> "Code $code"
}
