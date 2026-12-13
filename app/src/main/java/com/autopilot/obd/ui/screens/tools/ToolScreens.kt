package com.autopilot.obd.ui.screens.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.diagnostics.readiness.InspectionCheck
import com.autopilot.obd.diagnostics.readiness.UsedCarInspection
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SegmentedControl
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import kotlin.math.roundToInt

@Composable
private fun NotConnected(onConnect: () -> Unit) {
    StatePanel(
        "Connect first", "This tool reads the car live.", accent = AutoPilotColors.Amber, icon = AppIcons.Plug,
        action = { AppButton("Connect", onClick = onConnect, compact = true) },
    )
}

// ------------------------------------------------------------------ used-car inspection

@Composable
fun UsedCarInspectionScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onConnect: () -> Unit) {
    val connection by vm.connectionState.collectAsState()
    val diagnostics by vm.diagnostics.collectAsState()
    val analysis by vm.analysis.collectAsState()
    val readings by vm.readings.collectAsState()
    val session by vm.sessionState.collectAsState()
    var step by remember { mutableIntStateOf(0) }

    fun r(pid: Int) = readings[pid]?.takeIf { it.status.isUsable }?.value
    val scan = session.lastScan
    val steps = listOf(
        UsedCarInspection.history(scan, session.readiness, r(0x31), r(0x30), r(0x21)),
        UsedCarInspection.start(analysis.derived),
        UsedCarInspection.warmIdle(analysis.derived, r(0x05)),
    )

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Used-car check", subtitle = "Three steps, about 5 minutes", onBack = onBack) }
        if (connection != ConnectionState.CONNECTED) { item { NotConnected(onConnect) }; return@LazyColumn }
        item { SegmentedControl(steps.mapIndexed { i, s -> "${i + 1}. ${s.title}" }, step, { step = it }) }
        val current = steps[step]
        item {
            InstrumentCard(accent = AutoPilotColors.Brand) {
                Text("Step ${step + 1} of 3", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.Brand)
                Text(current.instruction, style = MaterialTheme.typography.bodyLarge)
                if (step == 0) {
                    Spacer(Modifier.height(10.dp))
                    AppButton(if (diagnostics.scanning) "Scanning…" else if (scan == null) "Scan codes" else "Scan again", onClick = vm::runDiagnostics, enabled = !diagnostics.scanning, compact = true)
                }
            }
        }
        item { InstrumentCard { current.checks.forEach { CheckRow(it) } } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step > 0) AppButton("Back", onClick = { step-- }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                if (step < 2) AppButton("Next step", onClick = { step++ }, modifier = Modifier.weight(1f))
            }
        }
        if (step == 2) {
            item {
                InstrumentCard {
                    Text("Verdict", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                    Text(UsedCarInspection.summary(steps), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CheckRow(c: InspectionCheck) {
    val (badge, color) = when (c.passed) {
        true -> "OK" to AutoPilotColors.Green
        false -> "Red flag" to AutoPilotColors.Red
        null -> "Waiting" to AutoPilotColors.TextTertiary
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(c.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(com.autopilot.obd.ui.format.UnitText.localize(c.detail, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        StatusBadge(badge, color, filled = c.passed == false)
    }
}

// ------------------------------------------------------------------ HUD

/**
 * Windscreen head-up display: black background (reflects as transparent), very large high-contrast
 * text, mirrored by default so it reads correctly in the glass. Keeps the screen on while open.
 */
@Composable
fun HudScreen(vm: AutoPilotViewModel, onBack: () -> Unit) {
    val readings by vm.readings.collectAsState()
    val specs by vm.specs.collectAsState()
    val coach by vm.coachState.collectAsState()
    var mirrored by remember { mutableStateOf(true) }
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    fun r(pid: Int) = readings[pid]?.takeIf { it.status.isUsable }?.value
    val s = specs ?: VehicleSpecs()
    val rpm = r(0x0C)
    val redline = s.effectiveRedline.toDouble()
    val fraction = ((rpm ?: 0.0) / redline).coerceIn(0.0, 1.0)
    val shiftColor = when {
        fraction >= 0.8 -> Color(0xFFFF3B30)
        fraction >= 0.6 -> Color(0xFFFFB300)
        else -> Color(0xFF34C759)
    }
    val coolant = r(0x05)
    val units = com.autopilot.obd.ui.components.MetricDisplay(com.autopilot.obd.ui.format.LocalImperial.current)
    val speedUnit = com.autopilot.obd.analysis.MetricUnit.SPEED
    val tempUnit = com.autopilot.obd.analysis.MetricUnit.TEMP

    Box(
        Modifier.fillMaxSize().background(Color.Black).clickable { mirrored = !mirrored },
    ) {
        Column(
            Modifier.fillMaxSize().graphicsLayer { if (mirrored) scaleX = -1f }.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(r(0x0D)?.let { units.convert(speedUnit, it).roundToInt().toString() } ?: "--", color = Color.White, fontSize = 150.sp, fontWeight = FontWeight.Bold, lineHeight = 150.sp)
            Text(units.unitLabel(speedUnit), color = Color(0xFFB0B0B0), fontSize = 26.sp)
            Spacer(Modifier.height(24.dp))
            // Shift bar against this engine's redline.
            Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF222222))) {
                Box(Modifier.fillMaxWidth(fraction.toFloat()).fillMaxHeight().background(shiftColor))
            }
            Text("${rpm?.roundToInt() ?: "--"} rpm", color = shiftColor, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                HudStat("COOLANT", coolant?.let { "${units.convert(tempUnit, it).roundToInt()}${units.unitLabel(tempUnit)}" } ?: "--", if ((coolant ?: 0.0) > 105) Color(0xFFFF3B30) else if ((coolant ?: 90.0) < 70) Color(0xFF64B5F6) else Color.White)
                HudStat("ECO", coach.ecoScore.toString(), if (coach.ecoScore >= 85) Color(0xFF34C759) else Color(0xFFFFB300))
            }
            coach.live?.let { Spacer(Modifier.height(16.dp)); Text(com.autopilot.obd.ui.format.UnitText.localize(it, units.imperial), color = Color(0xFFFFB300), fontSize = 26.sp, fontWeight = FontWeight.SemiBold) }
        }
        Text(
            "Tap to ${if (mirrored) "un-mirror" else "mirror"} · Back to exit",
            color = Color(0xFF555555), fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).clickable(onClick = onBack),
        )
    }
}

@Composable
private fun HudStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, fontSize = 48.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Color(0xFF9E9E9E), fontSize = 16.sp)
    }
}

// ------------------------------------------------------------------ adapter check

@Composable
fun AdapterCheckScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onConnect: () -> Unit) {
    val connection by vm.connectionState.collectAsState()
    val result by vm.benchmark.collectAsState()
    val running by vm.benchmarkRunning.collectAsState()
    val session by vm.sessionState.collectAsState()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Adapter check", subtitle = "Speed test and clone detection", onBack = onBack) }
        if (connection != ConnectionState.CONNECTED) { item { NotConnected(onConnect) }; return@LazyColumn }
        if (session.isDemo) item { StatePanel("Demo adapter", "The simulator answers instantly; run this on a real adapter for meaningful numbers.", accent = AutoPilotColors.Purple) }
        item {
            AppButton(if (running) "Testing…" else if (result == null) "Run check" else "Run again", onClick = vm::runBenchmark, enabled = !running, modifier = Modifier.fillMaxWidth(), icon = AppIcons.Gauge)
        }
        result?.let { b ->
            item {
                InstrumentCard(accent = if (b.clone == true) AutoPilotColors.Amber else AutoPilotColors.Green) {
                    Text(b.identity ?: "Unknown adapter", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(b.verdict, style = MaterialTheme.typography.bodyMedium)
                }
            }
            item {
                InstrumentCard {
                    Row {
                        StatBlock("Average", b.averageMs?.let { "$it ms" } ?: "–", Modifier.weight(1f))
                        StatBlock("Fastest", b.minMs?.let { "$it ms" } ?: "–", Modifier.weight(1f))
                        StatBlock("Slowest", b.maxMs?.let { "$it ms" } ?: "–", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${b.speedRating}" + (b.requestsPerSecond?.let { " · about %.0f readings per second".format(it) } ?: "") + if (b.failures > 0) " · ${b.failures} failed" else "",
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(10.dp))
                    b.probes.forEach { p ->
                        Text("${p.command} (v${p.introducedIn}+): ${if (p.accepted) "accepted" else "rejected"}", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
                    }
                    b.voltage?.let { Text("Adapter voltage %.1f V".format(it), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary) }
                    b.protocol?.let { Text("Protocol: $it", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary) }
                }
            }
        }
    }
}
