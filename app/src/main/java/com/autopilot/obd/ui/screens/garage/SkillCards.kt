package com.autopilot.obd.ui.screens.garage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.coaching.CoachCategory
import com.autopilot.obd.coaching.CoachState
import com.autopilot.obd.coaching.DriverScores
import com.autopilot.obd.coaching.DriverTrends
import com.autopilot.obd.coaching.GearProfile
import com.autopilot.obd.coaching.ShiftGuide
import com.autopilot.obd.coaching.ShiftVerdict
import com.autopilot.obd.coaching.SkillCoach
import com.autopilot.obd.coaching.SkillSummary
import com.autopilot.obd.coaching.TimelinePoint
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.obd.services.AdapterCapability
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.ChartPoint
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.LegendDot
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.components.TrendChart
import com.autopilot.obd.ui.components.soft
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.i18n.tr
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay
import com.autopilot.obd.vehicle.specs.Transmission
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import java.util.Locale
import kotlin.math.roundToInt

private fun verdictColor(v: ShiftVerdict): Color = when (v) {
    ShiftVerdict.GOOD -> AutoPilotColors.Green
    ShiftVerdict.EARLY, ShiftVerdict.LATE -> AutoPilotColors.Amber
    ShiftVerdict.RISKY_DOWN -> AutoPilotColors.Red
    ShiftVerdict.POWER, ShiftVerdict.DOWN -> AutoPilotColors.Blue
}

@Composable
private fun Hint(text: String, color: Color = AutoPilotColors.TextTertiary) {
    Text(UnitText.localize(tr(text), LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = color)
}

@Composable
private fun KmhText(text: String) = UnitText.localize(text, LocalImperial.current)

// ------------------------------------------------------------------------------------------------ live gear

/** The gear the car is in, advice, the last change and how this trip's changes went. */
@Composable
fun GearLiveCard(vm: AutoPilotViewModel, state: CoachState, specs: VehicleSpecs, onMyCar: () -> Unit) {
    val profile by vm.gears.collectAsState()
    val seconds by vm.gearSeconds.collectAsState()
    val live = state.skills
    val summary = state.skillSummary
    val manual = specs.transmission == Transmission.MANUAL
    InstrumentCard {
        if (specs.transmission == Transmission.CVT) {
            Text("Gears", style = MaterialTheme.typography.titleSmall)
            Hint("A CVT has no fixed gears, so there are none to find or judge.")
            return@InstrumentCard
        }
        if (!profile.usable) {
            Text("Learning your gears", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Hint("Your car does not report its gear, so the app learns it: in each gear, speed per 1,000 rpm is always the same. Drive normally and use every gear for a little while; each needs about 10 seconds of steady driving.")
            Spacer(Modifier.height(10.dp))
            val progress = (seconds / 300.0).coerceIn(0.0, 1.0)
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.outline)) {
                Box(Modifier.fillMaxWidth(progress.toFloat()).height(8.dp).clip(RoundedCornerShape(4.dp)).background(AutoPilotColors.Brand))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                tr("Steady driving seen") + ": ${(seconds / 60).roundToInt()} min · " + tr("gears found") + ": ${profile.count}",
                style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary,
            )
            profile.missing?.let { Spacer(Modifier.height(4.dp)); Hint(it, AutoPilotColors.Amber) }
            return@InstrumentCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(78.dp).clip(RoundedCornerShape(20.dp)).background(AutoPilotColors.Brand.soft(0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(live.gear?.toString() ?: if (live.gearNote == "Stopped") "–" else "N", style = DataDisplay.copy(fontSize = 38.sp), color = AutoPilotColors.Brand)
                    Text(tr("of") + " ${profile.count}", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("Gear"), style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextSecondary)
                val note = live.hint ?: live.gearNote
                Text(
                    tr(note ?: if (live.gear != null) "Right gear for this pace" else "Waiting for the car to move"),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (live.hint != null) AutoPilotColors.Amber else MaterialTheme.colorScheme.onSurface,
                )
                live.lastShift?.let { s ->
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(KmhText("${s.from} → ${s.to} · ${s.rpmBefore} → ${s.rpmAfter} rpm · ${s.kmh} km/h"), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextSecondary, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(6.dp))
                        StatusBadge(tr(s.verdict.label), verdictColor(s.verdict))
                    }
                }
            }
        }
        if (!manual) {
            Spacer(Modifier.height(10.dp))
            Hint(
                if (specs.transmission == Transmission.UNKNOWN) "Gear changes are judged only on a manual gearbox. Tell the app your gearbox to turn this on."
                else "Your gearbox (${specs.transmission.label}) changes gear by itself, so the gear is shown but changes are not judged.",
                AutoPilotColors.Amber,
            )
            if (specs.transmission == Transmission.UNKNOWN) {
                Spacer(Modifier.height(6.dp))
                AppButton("Set gearbox in My Car", onMyCar, kind = ButtonKind.Secondary, icon = AppIcons.Car, compact = true)
            }
        } else {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ShiftVerdict.GOOD, ShiftVerdict.EARLY, ShiftVerdict.LATE, ShiftVerdict.RISKY_DOWN).forEach { v ->
                    CountTile(tr(v.label), summary.count(v).toString(), verdictColor(v), Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(8.dp))
            Hint(
                summary.shiftAccuracy?.let { "This trip: $it% of changes up at the right point." }
                    ?: "Accuracy appears after 3 changes up. Hard acceleration and hills are not judged.",
            )
        }
        Spacer(Modifier.height(8.dp))
        com.autopilot.obd.ui.screens.connection.AdapterFeatureNote(vm, AdapterCapability.Feature.GEAR_SHIFTS)
    }
}

@Composable
private fun CountTile(label: String, value: String, color: Color, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(color.soft(0.10f)).padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextSecondary, maxLines = 1)
    }
}

// ------------------------------------------------------------------------------------------------ learned gears

/** The car's learned gears, where to change up in each, and a reset. */
@Composable
fun YourGearsCard(vm: AutoPilotViewModel, specs: VehicleSpecs) {
    val profile by vm.gears.collectAsState()
    if (!profile.usable) return
    val guide = remember(specs) { ShiftGuide.of(specs) }
    var confirm by remember { mutableStateOf(false) }
    InstrumentCard {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            HeaderCell("Gear", 0.6f); HeaderCell("km/h per 1,000 rpm", 1.3f); HeaderCell("Change up at", 1.6f); HeaderCell("Seen", 0.8f)
        }
        profile.gears.forEachIndexed { i, g ->
            val n = i + 1
            val up = guide.upshiftRpm(profile, n)
            val upKmh = guide.upshiftKmh(profile, n)
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(SkillCoach.ordinal(n), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(0.6f))
                Text(KmhText("%.1f km/h".format(Locale.US, g.kmhPer1000)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.3f))
                Text(
                    if (up != null && upKmh != null) KmhText("$up rpm · ${upKmh.roundToInt()} km/h") else "—",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.6f),
                )
                Text(
                    if (g.confirmed) "${(g.seconds / 60).roundToInt().coerceAtLeast(1)} min" else tr("learning"),
                    style = MaterialTheme.typography.labelSmall, color = if (g.confirmed) AutoPilotColors.TextSecondary else AutoPilotColors.Amber,
                    modifier = Modifier.weight(0.8f),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Hint("Change up at these points for economy; when you need to pull hard, rev higher. Change down when the engine drops below ${guide.luggingRpm} rpm under load. Times are steady driving in each gear across all your drives.")
        Spacer(Modifier.height(10.dp))
        AppButton("Learn gears again", { confirm = true }, kind = ButtonKind.Ghost, icon = AppIcons.Refresh, compact = true)
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(tr("Learn gears again?")) },
            text = { Text(tr("Use this after a gearbox repair or new tyres of a different size. The gears are learned again from your next drives.")) },
            confirmButton = { TextButton(onClick = { vm.resetGears(); confirm = false }) { Text(tr("Learn again")) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.HeaderCell(text: String, weight: Float) {
    Text(tr(text), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.weight(weight))
}

// ------------------------------------------------------------------------------------------------ trip skills (live)

/** Smoothness, anticipation, clutch use, cornering and hills on the running trip. */
@Composable
fun SkillsNowCard(state: CoachState) {
    val s = state.skillSummary
    val live = state.skills
    val tiles = listOfNotNull(
        Triple("Pedal smoothness", s.smoothness?.let { "$it%" } ?: "—", "Share of pedal moves that were gentle. Shows after a minute of driving."),
        Triple("Anticipation", if (s.anticipationTotal > 0) "${s.anticipationGood} / ${s.anticipationTotal}" else "—", "Slow-downs where you lifted off early instead of braking late."),
        Triple("Cornering", s.maxLateralG?.let { "%.2f g".format(Locale.US, it) } ?: "—", "Strongest sideways pull in a bend. Above 0.36 g counts as sharp (${s.sharpTurns} so far)."),
        Triple("Road slope", live.gradientPct?.let { "%+.0f%%".format(Locale.US, it) } ?: "—", s.climbM?.let { "Climbed %.0f m so far. From the phone's air-pressure sensor.".format(Locale.US, it) } ?: "Needs a phone with an air-pressure sensor."),
        Triple("Clutch slipping", "${s.clutchSlipSeconds} s", "Time the engine ran faster than the gear explains."),
        Triple("Rolling in neutral", "${s.neutralSeconds} s", "Time rolling with the engine at idle above 20 km/h."),
        if (s.revMatchTotal > 0) Triple("Rev-matching", "${s.revMatchGood} / ${s.revMatchTotal}", "Changes down where the engine met the new gear within 15%. Optional skill; not scored.") else null,
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (label, value, hint) ->
                    InstrumentCard(Modifier.weight(1f), contentPadding = 14.dp) {
                        Text(tr(label), style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextSecondary)
                        Spacer(Modifier.height(6.dp))
                        Text(value, style = DataDisplay.copy(fontSize = 22.sp), color = MaterialTheme.colorScheme.onSurface)
                        Text(UnitText.localize(tr(hint), LocalImperial.current), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ phone sensors and voice

@Composable
fun PhoneSensorsCard(vm: AutoPilotViewModel, state: CoachState) {
    val settings by vm.settings.collectAsState()
    InstrumentCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Use the phone's motion sensors"), style = MaterialTheme.typography.titleSmall)
                Hint("For cornering and hills. Put the phone in a holder; a loose phone is ignored while it moves.")
            }
            Switch(settings.phoneSensors, { vm.setPhoneSensors(it) })
        }
        Spacer(Modifier.height(8.dp))
        SensorLine("Gyroscope (cornering)", vm.phoneHasGyro)
        SensorLine("Air-pressure sensor (hills)", vm.phoneHasBarometer)
        if (settings.phoneSensors && state.skills.lateralG != null) SensorLine("Phone steady in a holder", state.skills.phoneSteady)
        Spacer(Modifier.height(4.dp))
        Hint("No permission is needed. Only the results (sideways g, slope) are kept with the trip. Braking is measured from the car's own speed, which is more reliable than the phone.")
    }
}

@Composable
private fun SensorLine(label: String, ok: Boolean) {
    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr(label), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary, modifier = Modifier.weight(1f))
        StatusBadge(tr(if (ok) "Yes" else "No"), if (ok) AutoPilotColors.Green else AutoPilotColors.TextTertiary)
    }
}

/** Which kinds of tip are spoken. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceKinds(vm: AutoPilotViewModel) {
    val settings by vm.settings.collectAsState()
    if (!settings.voiceCoaching) return
    Spacer(Modifier.height(10.dp))
    Text(tr("Speak these kinds of tip"), style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextSecondary)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CoachCategory.entries.forEach { c ->
            val on = c.name !in settings.voiceMuted
            FilterChip(tr(c.label), on, { vm.setVoiceMuted(c, on) })
        }
    }
    Spacer(Modifier.height(4.dp))
    Hint("Gear tips sound like \"Shift up to fourth\". At most one tip every 20 seconds, so the voice never chatters.")
}

// ------------------------------------------------------------------------------------------------ trip report

/** Driver scores, gear changes and the trip timeline in the trip report. */
@Composable
fun TripSkillsSection(vm: AutoPilotViewModel, trip: TripEntity) {
    val summary = remember(trip.skills) { SkillSummary.fromJson(trip.skills) }
    val scores = remember(trip) { DriverScores.of(trip) }
    SectionHeading("Driver scores")
    Spacer(Modifier.height(10.dp))
    InstrumentCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(scores.overall, diameter = 72)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("Overall"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Hint("Average of the parts below that apply to this trip. Eco and safety count most.")
            }
        }
        Spacer(Modifier.height(12.dp))
        ScoreBar("Eco", scores.eco, "Fuel-wasting habits: revs, idling, sudden throttle, gear choice.")
        ScoreBar("Safety", scores.safety, "Hard stops, hard starts and sharp bends, per 10 km.")
        ScoreBar("Gear changes", scores.gears, if (summary?.manual == true) "Changes up made at the right point." else "Manual gearbox only, after 3 judged changes.")
        ScoreBar("Pedal smoothness", scores.smoothness, "Gentle pedal moves; needs a pedal or throttle reading.")
        ScoreBar("Anticipation", scores.anticipation, "Slow-downs started by lifting off early.")
        if (summary == null) {
            Spacer(Modifier.height(6.dp))
            Hint("Trips saved before version 1.7 have only eco and safety scores.")
        }
    }
    if (summary != null && (summary.gearsKnown > 0 || summary.maxLateralG != null)) {
        Spacer(Modifier.height(14.dp))
        InstrumentCard {
            if (summary.gearsKnown > 0) {
                Text(tr("Gears on this trip"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                val total = summary.gearSeconds.sum().coerceAtLeast(1)
                summary.gearSeconds.forEachIndexed { i, sec ->
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(SkillCoach.ordinal(i + 1), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(40.dp))
                        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.outline)) {
                            Box(Modifier.fillMaxWidth(sec.toFloat() / total).height(10.dp).clip(RoundedCornerShape(5.dp)).background(AutoPilotColors.Brand))
                        }
                        Text(if (sec >= 60) "${sec / 60}m" else "${sec}s", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.width(44.dp).padding(start = 8.dp))
                    }
                }
                if (summary.manual) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ShiftVerdict.GOOD, ShiftVerdict.EARLY, ShiftVerdict.LATE, ShiftVerdict.RISKY_DOWN).forEach { v ->
                            CountTile(tr(v.label), summary.count(v).toString(), verdictColor(v), Modifier.weight(1f))
                        }
                    }
                }
                val extras = listOfNotNull(
                    summary.count(ShiftVerdict.POWER).takeIf { it > 0 }?.let { "$it changes under hard acceleration (not judged)" },
                    summary.revMatch?.let { "Rev-matching: $it% of changes down were smooth" },
                    summary.clutchSlipSeconds.takeIf { it > 0 }?.let { "Clutch slipping: $it s" },
                    summary.neutralSeconds.takeIf { it > 0 }?.let { "Rolling in neutral: $it s" },
                )
                extras.forEach { Spacer(Modifier.height(4.dp)); Hint(it, AutoPilotColors.TextSecondary) }
            }
            if (summary.maxLateralG != null || summary.climbM != null) {
                if (summary.gearsKnown > 0) Spacer(Modifier.height(10.dp))
                summary.maxLateralG?.let { Hint("Strongest bend: %.2f g sideways · sharp bends: %d".format(Locale.US, it, summary.sharpTurns), AutoPilotColors.TextSecondary) }
                summary.climbM?.let { Hint("Climbed: %.0f m".format(Locale.US, it), AutoPilotColors.TextSecondary) }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    TripTimelineCard(vm, trip, summary)
}

@Composable
private fun ScoreBar(label: String, score: Int?, hint: String) {
    Column(Modifier.padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(score?.toString() ?: "—", style = MaterialTheme.typography.titleSmall, color = if (score == null) AutoPilotColors.TextTertiary else scoreColor(score))
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.outline)) {
            if (score != null) Box(Modifier.fillMaxWidth(score / 100f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(scoreColor(score)))
        }
        Text(tr(hint), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Speed, rpm and gear over the trip, with every gear change and tip marked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripTimelineCard(vm: AutoPilotViewModel, trip: TripEntity, summary: SkillSummary?) {
    var points by remember(trip.id) { mutableStateOf<List<TimelinePoint>?>(null) }
    LaunchedEffect(trip.id, trip.recordingId) { points = runCatching { vm.tripTimeline(trip) }.getOrDefault(emptyList()) }
    val imperial = LocalImperial.current
    InstrumentCard {
        Text(tr("Trip timeline"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        val p = points
        when {
            p == null -> Hint("Loading…")
            p.size < 5 -> Hint("Needs the trip's sensor recording, which is kept for your most recent trips (Settings). This trip's recording is no longer kept.")
            else -> {
                val start = trip.startedAtMs
                val end = maxOf(trip.endedAtMs, p.last().atMs)
                val maxKmh = (p.maxOf { it.kmh }.coerceAtLeast(20.0) * 1.1)
                val maxRpm = (p.mapNotNull { it.rpm }.maxOrNull() ?: 3000.0).coerceAtLeast(3000.0) * 1.05
                val gears = p.mapNotNull { it.gear }.maxOrNull() ?: 0
                val marks = summary?.timeline.orEmpty()
                val speedColor = AutoPilotColors.Brand
                val rpmColor = AutoPilotColors.Amber
                val gearColor = AutoPilotColors.TextSecondary
                val grid = MaterialTheme.colorScheme.outline
                val markColors = marks.map { m ->
                    when {
                        m.kind.startsWith("E:") -> AutoPilotColors.Red
                        else -> runCatching { verdictColor(ShiftVerdict.valueOf(m.kind)) }.getOrDefault(AutoPilotColors.TextTertiary)
                    }
                }
                Canvas(Modifier.fillMaxWidth().height(200.dp)) {
                    val w = size.width
                    val top = 14f
                    val chartH = size.height * 0.68f
                    val gearTop = top + chartH + 10f
                    val gearH = size.height - gearTop
                    fun x(t: Long) = ((t - start).toFloat() / (end - start).coerceAtLeast(1)) * w
                    for (i in 0..3) drawLine(grid, Offset(0f, top + chartH * i / 3), Offset(w, top + chartH * i / 3), 1f)
                    fun line(sel: (TimelinePoint) -> Double?, max: Double, color: Color, width: Float) {
                        val path = Path(); var open = false
                        p.forEach { pt ->
                            val v = sel(pt)
                            if (v == null) { open = false; return@forEach }
                            val y = top + chartH - (v / max).toFloat() * chartH
                            if (!open) { path.moveTo(x(pt.atMs), y); open = true } else path.lineTo(x(pt.atMs), y)
                        }
                        drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round))
                    }
                    line({ it.rpm }, maxRpm, rpmColor.copy(alpha = 0.75f), 2.5f)
                    line({ it.kmh }, maxKmh, speedColor, 3.5f)
                    // Gear band: one block per stretch in the same gear, taller for higher gears.
                    if (gears > 0) {
                        var i = 0
                        while (i < p.size) {
                            val g = p[i].gear
                            var j = i
                            while (j + 1 < p.size && p[j + 1].gear == g) j++
                            if (g != null) {
                                val h = gearH * g / gears
                                drawRoundRect(gearColor.copy(alpha = 0.25f + 0.6f * g / gears), Offset(x(p[i].atMs), gearTop + gearH - h), Size((x(p[j].atMs) - x(p[i].atMs)).coerceAtLeast(2f), h), CornerRadius(2f))
                            }
                            i = j + 1
                        }
                    }
                    marks.forEachIndexed { k, m ->
                        val mx = x(m.atMs)
                        if (m.kind.startsWith("E:")) drawLine(markColors[k], Offset(mx, top), Offset(mx, top + chartH), 1.5f)
                        else drawCircle(markColors[k], 4.5f, Offset(mx, top - 4f))
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LegendDot(tr(if (imperial) "Speed (up to %.0f mph)".format(maxKmh * 0.621371) else "Speed (up to %.0f km/h)".format(maxKmh)), speedColor)
                    LegendDot(tr("Rpm (up to %.0f)".format(maxRpm)), rpmColor)
                    if (gears > 0) LegendDot(tr("Gear (bottom band)"), gearColor)
                    if (marks.any { !it.kind.startsWith("E:") }) LegendDot(tr("Gear change"), AutoPilotColors.Green)
                    if (marks.any { it.kind.startsWith("E:") }) LegendDot(tr("Tip"), AutoPilotColors.Red)
                }
                val tips = marks.filter { it.kind.startsWith("E:") }
                if (tips.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    val fmt = remember { java.text.SimpleDateFormat("HH:mm", Locale.getDefault()) }
                    tips.groupBy { it.label }.forEach { (label, list) ->
                        Hint("${tr(label)} ×${list.size}: " + list.take(6).joinToString(", ") { fmt.format(java.util.Date(it.atMs)) }, AutoPilotColors.TextSecondary)
                    }
                }
                if (gears == 0) {
                    Spacer(Modifier.height(4.dp))
                    Hint("The gear band appears once your gears are learned.")
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ skills over weeks

/** Weekly trend of the driver scores and badges for steady good habits. */
@Composable
fun DriverSkillsScreen(vm: AutoPilotViewModel, onBack: () -> Unit) {
    val all by vm.trips.collectAsState()
    val real = all.filter { it.source != "DEMO" }
    val trips = real.ifEmpty { all }
    val weeks = remember(trips) { DriverTrends.weeks(trips) }
    val badges = remember(trips) { DriverTrends.badges(trips) }
    var metric by remember { mutableStateOf(0) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader("Your driving skills", subtitle = "Week by week, from your saved trips", onBack = onBack) }
        if (real.isEmpty() && all.isNotEmpty()) item { Hint("Only demo trips so far. These charts fill with your own drives.", AutoPilotColors.Amber) }
        if (weeks.isEmpty()) {
            item { StatePanel("No trips yet", "Drive with the adapter connected. Each week of trips adds a point here.", icon = AppIcons.Car) }
            return@LazyColumn
        }
        item {
            val now = weeks.last()
            val before = weeks.getOrNull(weeks.size - 2)
            InstrumentCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreRing(now.overall, diameter = 72)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(tr("This week"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${now.trips} " + tr("trips") + " · " + UnitText.localize("%.0f km".format(Locale.US, now.km), LocalImperial.current),
                            style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
                        )
                        before?.let {
                            val d = now.overall - it.overall
                            Text(
                                when { d > 0 -> "+$d " + tr("on last week"); d < 0 -> "$d " + tr("on last week"); else -> tr("Same as last week") },
                                style = MaterialTheme.typography.labelMedium, color = if (d >= 0) AutoPilotColors.Green else AutoPilotColors.Red,
                            )
                        }
                    }
                }
            }
        }
        if (weeks.size >= 2) {
            item {
                InstrumentCard {
                    val names = listOf("Overall", "Eco", "Safety", "Gears", "Smoothness")
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        names.forEachIndexed { i, n -> FilterChip(tr(n), metric == i, { metric = i }) }
                    }
                    Spacer(Modifier.height(10.dp))
                    val pts = weeks.mapNotNull { w ->
                        val v = when (metric) { 0 -> w.overall; 1 -> w.eco; 2 -> w.safety; 3 -> w.gears; else -> w.smoothness }
                        v?.let { ChartPoint(w.label, it.toDouble()) }
                    }
                    if (pts.size >= 2) TrendChart(pts, { "%.0f".format(it) }, accent = AutoPilotColors.Brand)
                    else Hint("Not enough weeks with this score yet.")
                }
            }
        }
        item { SectionHeading("Weeks") }
        item {
            InstrumentCard {
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    HeaderCell("Week", 1.2f); HeaderCell("Overall", 1f); HeaderCell("Eco", 0.8f); HeaderCell("Safety", 0.9f); HeaderCell("Gears", 0.8f)
                }
                weeks.asReversed().forEach { w ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(w.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1.2f))
                        Text("${w.overall}", style = MaterialTheme.typography.bodySmall, color = scoreColor(w.overall), modifier = Modifier.weight(1f))
                        Text("${w.eco}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.8f))
                        Text("${w.safety}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.9f))
                        Text(w.gears?.toString() ?: "—", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.8f))
                    }
                }
            }
        }
        item { SectionHeading("Badges") }
        badges.forEach { b ->
            item(key = b.title) {
                InstrumentCard(accent = if (b.earned) AutoPilotColors.Green else null, contentPadding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr(b.title), style = MaterialTheme.typography.titleSmall, color = if (b.earned) AutoPilotColors.Green else MaterialTheme.colorScheme.onSurface)
                            Text(tr(b.how), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
                            Text(b.progress, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                        }
                        StatusBadge(tr(if (b.earned) "Earned" else "Not yet"), if (b.earned) AutoPilotColors.Green else AutoPilotColors.TextTertiary)
                    }
                }
            }
        }
        item {
            Hint("There is no leaderboard against other drivers: that would mean sending your driving to a server. Your scores stay on this phone, so the challenge is your own best week.")
        }
    }
}
