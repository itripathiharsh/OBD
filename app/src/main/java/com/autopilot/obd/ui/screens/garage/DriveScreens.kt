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
                        p.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary) }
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

/** Home card: live coaching tip, eco score and the latest events. */
@Composable
fun CoachCard(state: CoachState, tripActive: Boolean, modifier: Modifier = Modifier) {
    InstrumentCard(modifier, accent = if (state.live != null) AutoPilotColors.Amber else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(AppIcons.Leaf, tint = AutoPilotColors.Green, size = 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Driving coach", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(if (tripActive) "Trip in progress" else "Starts with the engine", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${state.ecoScore}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = scoreColor(state.ecoScore))
                Text("eco", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
        }
        state.live?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = AutoPilotColors.Amber)
        }
        val recent = state.events.take(3)
        if (recent.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            recent.forEach { e ->
                Text(
                    (if (e.type.positive) "✓ " else "• ") + e.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (e.type.positive) AutoPilotColors.Green else AutoPilotColors.TextSecondary,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
        if (state.idleWaste > 0.01 || state.coastingSeconds > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                listOfNotNull(
                    state.idleWaste.takeIf { it > 0.01 }?.let { "Idle waste %.0f mL".format(it * 1000) },
                    state.coastingSeconds.takeIf { it > 0 }?.let { "Fuel-cut coasting ${it}s" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary,
            )
        }
    }
}

private val dateFormat = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())

@Composable
fun TripsScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit) {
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
        items(trips, key = { it.id }) { t -> TripRow(t) { onOpen(t.id) } }
    }
}

@Composable
private fun TripRow(t: TripEntity, onClick: () -> Unit) {
    InstrumentCard(onClick = onClick, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(t.ecoScore, diameter = 46)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(dateFormat.format(Date(t.startedAtMs)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        "%.1f km".format(t.distanceKm),
                        "${((t.endedAtMs - t.startedAtMs) / 60_000).coerceAtLeast(1)} min",
                        t.economy?.let { "%.1f km/%s".format(it, t.fuelUnit) },
                        t.cost?.let { "₹%.0f".format(it) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
                )
                Text(t.vehicleName, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
            if (t.source == "DEMO") StatusBadge("Demo", AutoPilotColors.Purple, filled = false)
        }
    }
}

/** Post-trip report card. */
@Composable
fun TripDetailScreen(vm: AutoPilotViewModel, id: Long, onBack: () -> Unit) {
    var trip by remember { mutableStateOf<TripEntity?>(null) }
    LaunchedEffect(id) { trip = vm.trip(id) }
    val t = trip
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Trip report", subtitle = t?.let { dateFormat.format(Date(it.startedAtMs)) }, onBack = onBack) }
        if (t == null) return@LazyColumn
        item {
            InstrumentCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreRing(t.ecoScore, diameter = 76)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Eco score", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                        Text(t.highlight, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            InstrumentCard {
                Row {
                    StatBlock("Distance", "%.1f km".format(t.distanceKm), Modifier.weight(1f))
                    StatBlock("Time", "${((t.endedAtMs - t.startedAtMs) / 60_000).coerceAtLeast(1)} min", Modifier.weight(1f))
                    StatBlock("Top speed", t.maxSpeedKph?.let { "${it.roundToInt()} km/h" } ?: "–", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row {
                    StatBlock("Fuel", t.fuelUsed?.let { "%.2f %s".format(it, t.fuelUnit) } ?: "–", Modifier.weight(1f))
                    StatBlock("Cost", t.cost?.let { "₹%.0f".format(it) } ?: "Set price", Modifier.weight(1f))
                    StatBlock("Economy", t.economy?.let { "%.1f".format(it) } ?: "–", Modifier.weight(1f))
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
                    Text("This car does not report MAF, MAP or fuel rate, so fuel could not be measured.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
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
                    Text("Long idling burned about %.0f mL".format(it * 1000), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
                }
            }
        }
        item {
            InstrumentCard(accent = AutoPilotColors.Brand) {
                Text("Tip for next time", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.Brand)
                Spacer(Modifier.height(4.dp))
                Text(t.tip, style = MaterialTheme.typography.bodyLarge)
            }
        }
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
