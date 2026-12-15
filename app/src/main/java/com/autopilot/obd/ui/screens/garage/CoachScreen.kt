package com.autopilot.obd.ui.screens.garage

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.coaching.CoachEvent
import com.autopilot.obd.coaching.CoachEventType
import com.autopilot.obd.coaching.CoachRule
import com.autopilot.obd.coaching.CoachScoring
import com.autopilot.obd.coaching.CoachState
import com.autopilot.obd.coaching.ScoreBreakdown
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.components.soft
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

private fun eventColor(t: CoachEventType): Color = when {
    t.positive -> AutoPilotColors.Green
    t.penalty == 0 -> AutoPilotColors.Blue
    t.penalty >= 4 -> AutoPilotColors.Red
    else -> AutoPilotColors.Amber
}

private fun eventIcon(t: CoachEventType): ImageVector = when (t) {
    CoachEventType.COLD_REVS, CoachEventType.TURBO_COLD -> AppIcons.Thermo
    CoachEventType.LUGGING, CoachEventType.OVER_REV -> AppIcons.Gauge
    CoachEventType.TURBO_COOLDOWN -> AppIcons.Clock
    CoachEventType.THROTTLE_SPIKE -> AppIcons.Bolt
    CoachEventType.HARSH_BRAKE -> AppIcons.Alert
    CoachEventType.IDLE_WASTE -> AppIcons.Fuel
    CoachEventType.COASTING -> AppIcons.Leaf
    CoachEventType.EARLY_SHIFT, CoachEventType.LATE_SHIFT, CoachEventType.SHIFT_UP -> AppIcons.Sliders
    CoachEventType.RISKY_DOWNSHIFT -> AppIcons.Gauge
    CoachEventType.CLUTCH_RIDING, CoachEventType.NEUTRAL_COASTING -> AppIcons.Engine
    CoachEventType.SHARP_TURN -> AppIcons.Car
}

/** Full driving-coach screen: score, how it is worked out, every rule, and the coaching log. */
@Composable
fun CoachScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onMyCar: () -> Unit = {}, onSkills: () -> Unit = {}) {
    val state by vm.coachState.collectAsState()
    val specs by vm.specs.collectAsState()
    val tripActive by vm.tripActive.collectAsState()
    val settings by vm.settings.collectAsState()
    val s = specs ?: VehicleSpecs()
    val breakdown = CoachScoring.breakdown(state.counts, state.idleWaste, state.coastingSeconds, s.fuelUnit)
    val rules = CoachScoring.rules(s)

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader("Driving coach", subtitle = if (tripActive) "Coaching this trip live" else "Starts when the engine runs", onBack = onBack) }
        item { com.autopilot.obd.ui.screens.connection.AdapterFeatureNote(vm, com.autopilot.obd.obd.services.AdapterCapability.Feature.DRIVING_EVENTS) }
        item { CoachHero(state, breakdown, tripActive) }
        item { ScoreScale(breakdown.total) }
        item { AboutCoach(s) }
        item { SectionHeading("Gears") }
        item { GearLiveCard(vm, state, s, onMyCar) }
        item { YourGearsCard(vm, s) }
        item { SectionHeading("This trip") }
        item { TripNumbers(state, s.fuelUnit) }
        item { SkillsNowCard(state) }
        item { AppButton("Your driving skills, week by week", onSkills, icon = AppIcons.Chart, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) }
        item { SectionHeading("How your score is worked out") }
        item { BreakdownCard(breakdown) }
        item {
            SectionHeading("What the coach watches") {
                Text("${rules.count { it.active }} rules", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
            }
        }
        item {
            Text(
                "Thresholds are set from your car's specs" + (specs?.title?.let { " ($it)" } ?: "") + ": redline ${s.effectiveRedline} rpm, comfortable pulling from ${s.luggingRpm} rpm. Tap a rule for details.",
                style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary,
            )
        }
        rules.forEach { rule -> item(key = rule.type.name) { RuleCard(rule, state.counts[rule.type] ?: 0) } }
        item { SectionHeading("Coaching log") }
        item { EventLog(state.events) }
        item {
            InstrumentCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Spoken tips", style = MaterialTheme.typography.titleSmall)
                        Text("Say each tip aloud so you can keep your eyes on the road.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                    }
                    Switch(settings.voiceCoaching, { vm.setVoiceCoaching(it) })
                }
                VoiceKinds(vm)
            }
        }
        item { SectionHeading("Phone sensors") }
        item { PhoneSensorsCard(vm, state) }
    }
}

// ------------------------------------------------------------------ hero

@Composable
private fun CoachHero(state: CoachState, breakdown: ScoreBreakdown, tripActive: Boolean) {
    val color = scoreColor(breakdown.total)
    val shape = RoundedCornerShape(26.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(color.copy(alpha = if (AutoPilotColors.isDark) 0.22f else 0.14f), MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surface)))
            .border(1.dp, color.copy(alpha = 0.28f), shape)
            .padding(22.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlowRing(breakdown.total, 132)
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Text("ECO SCORE", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.4.sp, color = AutoPilotColors.TextTertiary)
                    Text(breakdown.grade, style = MaterialTheme.typography.headlineSmall, color = color)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            state.events.isEmpty() && !tripActive -> "Drive with the adapter connected and the coach scores you in real time."
                            state.events.isEmpty() -> "Smooth so far: no coaching needed."
                            else -> state.events.count { !it.type.positive && it.type.penalty > 0 }.let { n -> "$n ${if (n == 1) "tip" else "tips"} this trip. Fewer tips, higher score." }
                        },
                        style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    StatusBadge(if (tripActive) "Live" else "Idle", if (tripActive) AutoPilotColors.Green else AutoPilotColors.TextTertiary, pulsing = tripActive)
                }
            }
            AnimatedVisibility(state.live != null) {
                Row(
                    Modifier
                        .padding(top = 16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(AutoPilotColors.Amber.soft(0.14f))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AppIcons.Alert, null, tint = AutoPilotColors.Amber, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(com.autopilot.obd.ui.format.UnitText.localize(state.live ?: "", com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.titleSmall, color = AutoPilotColors.Amber)
                }
            }
        }
    }
}

@Composable
private fun GlowRing(score: Int, diameter: Int) {
    val color = scoreColor(score)
    val track = MaterialTheme.colorScheme.outline
    val sweep by animateFloatAsState(score / 100f, tween(900), label = "score")
    Box(Modifier.size(diameter.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().rotate(135f)) {
            val stroke = size.minDimension * 0.085f
            val inset = stroke / 2 + 4f
            val arc = Size(size.width - inset * 2, size.height - inset * 2)
            drawArc(track, 0f, 270f, false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
            // Soft glow under the value arc, then the arc itself in a gradient of the score colour.
            drawArc(color.copy(alpha = 0.18f), 0f, 270f * sweep, false, Offset(inset, inset), arc, style = Stroke(stroke * 2.2f, cap = StrokeCap.Round))
            drawArc(
                Brush.sweepGradient(listOf(color.copy(alpha = 0.55f), color, color), center = center),
                0f, 270f * sweep, false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$score", style = DataDisplay.copy(fontSize = 44.sp, fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface)
            Text("of 100", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        }
    }
}

/** 0-100 scale with the four grade bands and a marker at the current score. */
@Composable
private fun ScoreScale(score: Int) {
    val bands = listOf(
        Triple(0, 60, AutoPilotColors.Red) to "Needs work\n0-59",
        Triple(60, 75, AutoPilotColors.Amber) to "Fair\n60-74",
        Triple(75, 90, AutoPilotColors.Green.copy(alpha = 0.65f)) to "Good\n75-89",
        Triple(90, 101, AutoPilotColors.Green) to "Excellent\n90-100",
    )
    InstrumentCard {
        Text("Score range", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(12.dp))
        val marker by animateFloatAsState(score / 100f, tween(900), label = "marker")
        val surface = MaterialTheme.colorScheme.surface
        val ink = MaterialTheme.colorScheme.onSurface
        Canvas(Modifier.fillMaxWidth().height(18.dp)) {
            val h = 8.dp.toPx()
            val y = (size.height - h) / 2
            val gap = 3.dp.toPx()
            bands.forEach { (b, _) ->
                val x0 = size.width * b.first / 100f
                val x1 = size.width * minOf(b.second, 100) / 100f
                drawRoundRect(b.third, Offset(x0 + gap / 2, y), Size(x1 - x0 - gap, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            }
            val mx = (size.width * marker).coerceIn(9f, size.width - 9f)
            drawCircle(surface, 8.dp.toPx(), Offset(mx, size.height / 2))
            drawCircle(ink, 8.dp.toPx(), Offset(mx, size.height / 2), style = Stroke(2.5.dp.toPx()))
        }
        Spacer(Modifier.height(14.dp))
        // Even legend under the bar: proportional columns squeeze the short bands' labels.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            bands.forEach { (b, label) ->
                val here = score in b.first until b.second
                val (name, range) = label.split("\n")
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (here) b.third.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(b.third))
                        Spacer(Modifier.width(5.dp))
                        Text(range, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 1)
                    }
                    Text(
                        name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                        color = if (here) MaterialTheme.colorScheme.onSurface else AutoPilotColors.TextSecondary,
                        fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                        softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible,
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutCoach(specs: VehicleSpecs) {
    var open by remember { mutableStateOf(false) }
    InstrumentCard(onClick = { open = !open }, modifier = Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(AutoPilotColors.Brand.soft()), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Info, null, tint = AutoPilotColors.Brand, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("What is the driving coach?", style = MaterialTheme.typography.titleSmall)
                Text("A co-driver that watches how the engine is used and scores it.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
            }
            Icon(AppIcons.Chevron, null, tint = AutoPilotColors.TextTertiary, modifier = Modifier.size(18.dp).rotate(if (open) 90f else 0f))
        }
        if (open) {
            Spacer(Modifier.height(12.dp))
            Para("What it does", "While you drive, the coach reads engine speed, road speed, pedal position, engine load, coolant temperature and fuel flow several times a second. When it sees a habit that wastes fuel or wears the engine, it shows a short tip (and can say it aloud). Each tip costs a few points from an eco score that starts every trip at 100.")
            Para("Why use it", "Smooth, early-shifting driving typically uses 10-20% less fuel, and gentle warm-ups, avoiding labouring and letting turbos cool make engines, clutches and brakes last longer. The score turns that into one number you can improve trip by trip.")
            Para("How it stays fair", "Every rule must hold for a moment before it counts (so a brief blip is ignored), then stays quiet for a cool-down, so one moment gives one tip, not a stream. Limits come from your car: redline ${specs.effectiveRedline} rpm, torque band from ${specs.effectiveTorqueLow} rpm, ${specs.transmission.label.lowercase()} gearbox${if (specs.aspiration.forced) ", turbo" else ""}. Set your car in My Car for the most accurate coaching.")
        }
    }
}

@Composable
private fun Para(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 6.dp))
    Text(com.autopilot.obd.ui.format.UnitText.localize(body, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
}

// ------------------------------------------------------------------ numbers

@Composable
private fun TripNumbers(state: CoachState, unit: String) {
    fun dur(s: Long) = if (s >= 60) "${s / 60}m ${s % 60}s" else "${s}s"
    val tiles = listOf(
        Tile("Idle time", dur(state.idleSeconds), "Engine running, car stopped", AppIcons.Clock, AutoPilotColors.Blue),
        Tile("Idle waste", "%.0f %s".format(Locale.US, state.idleWaste * 1000, if (unit == "kg") "g" else "mL"), "Estimate: burned idling past 45 s", AppIcons.Fuel, AutoPilotColors.Amber),
        Tile("Braking waste", "%.0f %s".format(Locale.US, state.brakingWaste * 1000, if (unit == "kg") "g" else "mL"), "Estimate: speed lost in hard stops", AppIcons.Alert, AutoPilotColors.Red),
        Tile("Free coasting", dur(state.coastingSeconds), "In gear, pedal up: no fuel used", AppIcons.Leaf, AutoPilotColors.Green),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { NumberTile(it, Modifier.weight(1f)) } }
        }
    }
}

private data class Tile(val label: String, val value: String, val hint: String, val icon: ImageVector, val color: Color)

@Composable
private fun NumberTile(t: Tile, modifier: Modifier) {
    InstrumentCard(modifier, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(t.color.soft(0.14f)), contentAlignment = Alignment.Center) {
                Icon(t.icon, null, tint = t.color, modifier = Modifier.size(15.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(t.label, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextSecondary)
        }
        Spacer(Modifier.height(10.dp))
        Text(t.value, style = DataDisplay.copy(fontSize = 24.sp), color = MaterialTheme.colorScheme.onSurface)
        Text(t.hint, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

@Composable
private fun BreakdownCard(b: ScoreBreakdown) {
    InstrumentCard {
        b.lines.forEachIndexed { i, line ->
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(line.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(line.detail, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
                val pts = if (i == 0) "100" else (if (line.points >= 0) "+" else "−") + "%.1f".format(Locale.US, kotlin.math.abs(line.points)).removeSuffix(".0")
                Text(pts, style = MaterialTheme.typography.titleMedium, color = if (i == 0) MaterialTheme.colorScheme.onSurface else if (line.points >= 0) AutoPilotColors.Green else AutoPilotColors.Red)
            }
            if (i < b.lines.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline))
        }
        if (b.lines.size == 1) {
            Text("No deductions yet. Points come off only when a rule below fires.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(scoreColor(b.total).soft(0.12f)).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Eco score", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("${b.total} · ${b.grade}", style = MaterialTheme.typography.titleMedium, color = scoreColor(b.total))
        }
        Spacer(Modifier.height(8.dp))
        Text("Kept between 0 and 100. Resets for every trip; past trips keep their score in Trips.", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

// ------------------------------------------------------------------ rules and log

@Composable
private fun RuleCard(rule: CoachRule, count: Int) {
    var open by remember { mutableStateOf(false) }
    val color = eventColor(rule.type)
    InstrumentCard(onClick = { open = !open }, contentPadding = 14.dp, modifier = Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(color.soft(if (rule.active) 0.14f else 0.06f)), contentAlignment = Alignment.Center) {
                Icon(eventIcon(rule.type), null, tint = if (rule.active) color else AutoPilotColors.TextTertiary, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(rule.type.title, style = MaterialTheme.typography.titleSmall, color = if (rule.active) MaterialTheme.colorScheme.onSurface else AutoPilotColors.TextTertiary)
                Text(if (rule.active) rule.penalty else "Not used for this car", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
            if (count > 0) StatusBadge("$count×", color)
            Spacer(Modifier.width(6.dp))
            Icon(AppIcons.Chevron, null, tint = AutoPilotColors.TextTertiary, modifier = Modifier.size(16.dp).rotate(if (open) 90f else 0f))
        }
        if (open) {
            Spacer(Modifier.height(10.dp))
            Para("When it triggers", rule.trigger)
            Para("Why it matters", rule.why)
            Para("Effect on score", rule.penalty)
        }
    }
}

@Composable
private fun EventLog(events: List<CoachEvent>) {
    InstrumentCard {
        if (events.isEmpty()) {
            Text("No tips yet. Every tip appears here with the time it happened.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
            return@InstrumentCard
        }
        events.take(30).forEachIndexed { i, e ->
            val color = eventColor(e.type)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(18.dp)) {
                    Box(Modifier.padding(top = 4.dp).size(10.dp).clip(CircleShape).background(color))
                    if (i < minOf(events.size, 30) - 1) Box(Modifier.padding(top = 4.dp).width(2.dp).height(36.dp).background(MaterialTheme.colorScheme.outline))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.type.title, style = MaterialTheme.typography.titleSmall, color = color, modifier = Modifier.weight(1f))
                        Text(timeFormat.format(Date(e.atMs)), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                    }
                    Text(com.autopilot.obd.ui.format.UnitText.localize(e.message, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
                }
            }
        }
    }
}
