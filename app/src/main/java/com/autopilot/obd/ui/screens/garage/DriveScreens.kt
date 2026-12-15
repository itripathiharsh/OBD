package com.autopilot.obd.ui.screens.garage

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.analysis.HealthReport
import com.autopilot.obd.coaching.CoachEventType
import com.autopilot.obd.coaching.CoachState
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

fun scoreColor(score: Int?): Color = when {
    score == null -> AutoPilotColors.TextTertiary
    score >= 85 -> AutoPilotColors.Green
    score >= 65 -> AutoPilotColors.Amber
    else -> AutoPilotColors.Red
}

@Composable
fun ScoreRing(score: Int?, modifier: Modifier = Modifier, diameter: Int = 64) {
    val color = scoreColor(score)
    val track = MaterialTheme.colorScheme.outline
    Box(modifier.size(diameter.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.11f
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (score != null) drawArc(color, 135f, 270f * score / 100f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text(score?.toString() ?: "–", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
    }
}

/** Home card: the 0–100 health score with its four pillars. */
@Composable
fun HealthScoreCard(report: HealthReport, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    InstrumentCard(modifier, onClick = { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(report.score)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Car health", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(report.grade, style = MaterialTheme.typography.bodyMedium, color = scoreColor(report.score))
                Text(
                    if (report.judged < 4) "Based on ${report.judged} of 4 areas so far" else "Engine, mixture, battery and faults",
                    style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary,
                )
            }
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            report.pillars.forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text("${p.pillar.label} · ${(p.pillar.weight * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        p.notes.forEach { Text(com.autopilot.obd.ui.format.UnitText.localize(it, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary) }
                    }
                    Text(p.score?.toString() ?: "–", style = MaterialTheme.typography.titleSmall, color = scoreColor(p.score), fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Spacer(Modifier.height(4.dp))
            Text("Tap for details", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        }
    }
}

/** Home card: eco score, live tip and latest coaching. Tap for the full coach screen. */
@Composable
fun CoachCard(state: CoachState, tripActive: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    val grade = com.autopilot.obd.coaching.ScoreBreakdown.gradeOf(state.ecoScore)
    InstrumentCard(modifier, accent = if (state.live != null) AutoPilotColors.Amber else null, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(state.ecoScore, diameter = 58)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Driving coach", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(8.dp))
                    if (tripActive) StatusBadge("Live", AutoPilotColors.Green, pulsing = true)
                }
                Text("Eco score · $grade", style = MaterialTheme.typography.bodySmall, color = scoreColor(state.ecoScore))
                Text(
                    if (tripActive) state.events.count { it.type.penalty > 0 }.let { n -> "$n ${if (n == 1) "tip" else "tips"} this trip" } else "Scores your driving while the engine runs",
                    style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary,
                )
            }
            androidx.compose.material3.Icon(AppIcons.Chevron, contentDescription = "Open coach", tint = AutoPilotColors.TextTertiary, modifier = Modifier.size(18.dp))
        }
        state.live?.let {
            Spacer(Modifier.height(12.dp))
            Text(com.autopilot.obd.ui.format.UnitText.localize(it, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.titleSmall, color = AutoPilotColors.Amber)
        }
        state.events.firstOrNull()?.let { e ->
            Spacer(Modifier.height(10.dp))
            Text(
                (if (e.type.positive) "✓ " else "Latest: ") + com.autopilot.obd.ui.format.UnitText.localize(e.message, com.autopilot.obd.ui.format.LocalImperial.current),
                style = MaterialTheme.typography.bodySmall,
                color = if (e.type.positive) AutoPilotColors.Green else AutoPilotColors.TextSecondary,
                maxLines = 2,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text("Tap to see how the score is worked out and what each tip means", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Brand)
    }
}

/** Trip figures in the units the user picked. */
private class TripUnits(private val t: TripEntity, imperial: Boolean) {
    private val m = com.autopilot.obd.ui.components.MetricDisplay(imperial)
    private val gas = t.fuelUnit == "kg"
    private val economyUnit = if (gas) com.autopilot.obd.analysis.MetricUnit.ECONOMY_KG else com.autopilot.obd.analysis.MetricUnit.ECONOMY
    private val fuelUnit = if (gas) com.autopilot.obd.analysis.MetricUnit.KG else com.autopilot.obd.analysis.MetricUnit.VOLUME
    private fun show(u: com.autopilot.obd.analysis.MetricUnit, v: Double?, d: Int) = v?.let { "%.${d}f %s".format(m.convert(u, it), m.unitLabel(u)) }
    val distance get() = show(com.autopilot.obd.analysis.MetricUnit.DISTANCE, t.distanceKm, 1)!!
    val topSpeed get() = show(com.autopilot.obd.analysis.MetricUnit.SPEED, t.maxSpeedKph, 0)
    val economy get() = show(economyUnit, t.economy, 1)
    val fuel get() = show(fuelUnit, t.fuelUsed, 2)
}

private val dateFormat = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())

@Composable
fun TripsScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit, onTrends: () -> Unit = {}, onSkills: () -> Unit = {}) {
    val trips by vm.trips.collectAsState()
    val settings by vm.settings.collectAsState()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader("Trips", subtitle = "Logged automatically when the engine runs", onBack = onBack) }
        if (!settings.autoTrips) {
            item { StatePanel("Automatic trips are off", "Turn them on in Settings to log every drive with a report card.", accent = AutoPilotColors.Amber) }
        }
        if (trips.isEmpty()) {
            item {
                StatePanel(
                    "No trips yet",
                    "Connect and drive: a trip starts when the engine starts and ends 30 s after it stops. Short engine runs under 300 m and 2 minutes are not kept.",
                    icon = AppIcons.Car,
                )
            }
        }
        if (trips.isNotEmpty()) item { TripsOverviewCard(trips, onOpen, onTrends) }
        if (trips.isNotEmpty()) item { AppButton("Your driving skills, week by week", onSkills, icon = AppIcons.Chart, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) }
        items(trips, key = { it.id }) { t -> TripRow(t) { onOpen(t.id) } }
    }
}

@Composable
private fun TripRow(t: TripEntity, onClick: () -> Unit) {
    val u = TripUnits(t, com.autopilot.obd.ui.format.LocalImperial.current)
    val kind = com.autopilot.obd.analysis.TripInsights.kind(t)
    InstrumentCard(onClick = onClick, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(t.ecoScore, diameter = 46)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(dateFormat.format(Date(t.startedAtMs)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        u.distance,
                        "${((t.endedAtMs - t.startedAtMs) / 60_000).coerceAtLeast(1)} min",
                        u.economy,
                        t.cost?.let { "₹%.0f".format(it) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
                )
                Text(t.vehicleName, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusBadge(kind.label, kindColor(kind))
                    if (t.recordingId != null) StatusBadge("Sensor data", AutoPilotColors.TextSecondary, filled = false)
                }
            }
            if (t.source == "DEMO") StatusBadge("Demo", AutoPilotColors.Purple, filled = false)
        }
    }
}

/** Post-trip report card. */
@Composable
fun TripDetailScreen(vm: AutoPilotViewModel, id: Long, onBack: () -> Unit, onOpenRecording: (Long) -> Unit = {}, onOpenTrends: () -> Unit = {}) {
    var trip by remember { mutableStateOf<TripEntity?>(null) }
    var all by remember { mutableStateOf<List<TripEntity>>(emptyList()) }
    LaunchedEffect(id) { trip = vm.trip(id); trip?.let { all = vm.tripsOf(it.vehicleId) } }
    val t = trip
    val imperial = com.autopilot.obd.ui.format.LocalImperial.current
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Trip report", subtitle = t?.let { dateFormat.format(Date(it.startedAtMs)) }, onBack = onBack) }
        if (t == null) return@LazyColumn
        val u = TripUnits(t, imperial)
        item {
            InstrumentCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreRing(t.ecoScore, diameter = 76)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Eco score", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                        Text(com.autopilot.obd.ui.format.UnitText.localize(t.highlight, imperial), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            InstrumentCard {
                Row {
                    StatBlock("Distance", u.distance, Modifier.weight(1f))
                    StatBlock("Time", "${((t.endedAtMs - t.startedAtMs) / 60_000).coerceAtLeast(1)} min", Modifier.weight(1f))
                    StatBlock("Top speed", u.topSpeed ?: "–", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row {
                    StatBlock("Fuel", u.fuel ?: "–", Modifier.weight(1f))
                    StatBlock("Cost", t.cost?.let { "₹%.0f".format(it) } ?: if (t.fuelUsed == null) "–" else "Set price", Modifier.weight(1f))
                    StatBlock("Economy", u.economy ?: "–", Modifier.weight(1f))
                }
                t.efficiencyPct?.let { pct ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "${pct.roundToInt()}% of the rated economy",
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        color = if (pct >= 95) AutoPilotColors.Green else if (pct >= 75) AutoPilotColors.Amber else AutoPilotColors.Red,
                    )
                }
                if (t.fuelUsed == null) {
                    Spacer(Modifier.height(8.dp))
                    Text(if (t.economy != null) "Fuel data covered only part of this trip, so litres and cost are left out. The economy is for the part that was covered." else "Fuel could not be worked out on this trip: the car did not report its fuel rate or airflow, or the fuel type or engine size is missing in My Car.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                }
            }
        }
        item { SectionHeading("Driving") }
        item {
            InstrumentCard {
                val counts = t.events.split(';').mapNotNull { p -> p.split('=').takeIf { it.size == 2 }?.let { (k, v) -> runCatching { CoachEventType.valueOf(k) }.getOrNull()?.let { it to (v.toIntOrNull() ?: 0) } } }
                Row {
                    StatBlock("Harsh starts", t.harshAccelerations.toString(), Modifier.weight(1f))
                    StatBlock("Harsh stops", t.harshBrakes.toString(), Modifier.weight(1f))
                    StatBlock("Idle", "${t.idleSeconds / 60} min", Modifier.weight(1f))
                }
                if (counts.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    counts.forEach { (type, n) ->
                        Text("${type.title}: $n", style = MaterialTheme.typography.bodySmall, color = if (type.positive) AutoPilotColors.Green else AutoPilotColors.TextSecondary)
                    }
                }
                t.idleWaste?.let {
                    Spacer(Modifier.height(6.dp))
                    Text("Long idling burned about %.0f %s (estimate)".format(it * 1000, if (t.fuelUnit == "kg") "g" else "mL"), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
                }
            }
        }
        item {
            InstrumentCard(accent = AutoPilotColors.Brand) {
                Text("Tip for next time", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.Brand)
                Spacer(Modifier.height(4.dp))
                Text(com.autopilot.obd.ui.format.UnitText.localize(t.tip, imperial), style = MaterialTheme.typography.bodyLarge)
            }
        }
        item { Column { TripSkillsSection(vm, t) } }
        item { TripRouteCard(vm, t) }
        item { TripShareCard(vm, t) }
        item { TripComparisonSection(t, all) }
        item { TripRecordingCard(vm, t, onOpenRecording) }
        item { AppButton("Car health over trips", onOpenTrends, icon = AppIcons.Pulse, kind = ButtonKind.Ghost) }
        t.healthScore?.let { h -> item { Text("Car health at the end of the trip: $h/100", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary) } }
        item { AppButton("Delete trip", onClick = { vm.deleteTrip(t.id, onBack) }, kind = ButtonKind.Ghost, icon = AppIcons.Trash) }
    }
}

/** Home banner when the car is not identified yet. */
@Composable
fun IdentifyBanner(note: String?, onOpen: () -> Unit, onDismiss: () -> Unit) {
    InstrumentCard(accent = AutoPilotColors.Amber, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(AppIcons.Car, tint = AutoPilotColors.Amber, size = 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Tell us which car this is", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    note ?: "Engine size, redline and rated economy make fuel, coaching and health accurate.",
                    style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("Identify", onClick = onOpen, compact = true)
            AppButton("Later", onClick = onDismiss, kind = ButtonKind.Ghost, compact = true)
        }
    }
}
