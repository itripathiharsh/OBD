package com.autopilot.obd.ui.screens.garage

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.analysis.HealthTrend
import com.autopilot.obd.analysis.HealthTrends
import com.autopilot.obd.analysis.MetricComparison
import com.autopilot.obd.analysis.TripComparison
import com.autopilot.obd.analysis.TripInsights
import com.autopilot.obd.analysis.TripKind
import com.autopilot.obd.analysis.TrendStatus
import com.autopilot.obd.analysis.Verdict
import com.autopilot.obd.database.entities.RecordingSessionEntity
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.BarItem
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.ChartPoint
import com.autopilot.obd.ui.components.DeltaChip
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.LegendDot
import com.autopilot.obd.ui.components.RangeBar
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.components.TrendChart
import com.autopilot.obd.ui.components.TripBars
import com.autopilot.obd.ui.components.verdictColor
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.theme.AutoPilotColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Four clearly different hues, none of them red or green, so a kind never reads as good or bad. */
fun kindColor(k: TripKind): Color = when (k) {
    TripKind.SHORT -> AutoPilotColors.Amber
    TripKind.CITY -> AutoPilotColors.Purple
    TripKind.MIXED -> if (AutoPilotColors.isDark) Color(0xFF2DD4BF) else Color(0xFF0D9488)
    TripKind.HIGHWAY -> AutoPilotColors.Brand
}

private val shortDate = SimpleDateFormat("d MMM", Locale.getDefault())
private val longDate = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())

/** Number formats for trip figures in the user's units. Values come in metric. */
private class TripFormat(private val imperial: Boolean, private val gas: Boolean) {
    fun economy(v: Double) = if (gas) "%.1f %s".format(if (imperial) v * 0.621371 else v, if (imperial) "mi/kg" else "km/kg")
    else "%.1f %s".format(if (imperial) v * 2.35215 else v, if (imperial) "mpg" else "km/L")
    fun costPerKm(v: Double) = if (imperial) "₹%.2f/mi".format(v / 0.621371) else "₹%.2f/km".format(v)
    fun speed(v: Double) = "%.0f %s".format(if (imperial) v * 0.621371 else v, if (imperial) "mph" else "km/h")
    fun distance(v: Double) = "%.1f %s".format(if (imperial) v * 0.621371 else v, if (imperial) "mi" else "km")

    fun of(m: TripInsights.Metric, v: Double): String = when (m) {
        TripInsights.Metric.ECONOMY -> economy(v)
        TripInsights.Metric.COST -> costPerKm(v)
        TripInsights.Metric.ECO_SCORE -> v.roundToInt().toString()
        TripInsights.Metric.IDLE -> "${v.roundToInt()}%"
        TripInsights.Metric.HARSH -> "%.1f /10 %s".format(if (imperial) v / 0.621371 else v, if (imperial) "mi" else "km")
        TripInsights.Metric.SPEED -> speed(v)
    }

    /** Short form for axis labels. */
    fun axis(m: TripInsights.Metric, v: Double): String = when (m) {
        TripInsights.Metric.ECONOMY -> "%.0f".format(if (gas) (if (imperial) v * 0.621371 else v) else (if (imperial) v * 2.35215 else v))
        TripInsights.Metric.COST -> "%.1f".format(if (imperial) v / 0.621371 else v)
        TripInsights.Metric.SPEED -> "%.0f".format(if (imperial) v * 0.621371 else v)
        else -> of(m, v)
    }

    fun signal(s: HealthTrends.Signal, v: Double): String =
        if (s == HealthTrends.Signal.HOT_COOLANT && imperial) "%.0f °F".format(v * 9 / 5 + 32) else HealthTrends.format(s, v)
}

// ------------------------------------------------------------------------------------------------ trip report

/** "Compared with your usual" part of a trip report. */
@Composable
fun TripComparisonSection(trip: TripEntity, all: List<TripEntity>) {
    val imperial = LocalImperial.current
    val cmp = remember(trip, all) { TripInsights.compare(trip, all) }
    val f = TripFormat(imperial, trip.fuelUnit == "kg")
    val color = kindColor(cmp.kind)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeading("Compared with your usual")
        InstrumentCard(Modifier.fillMaxWidth(), accent = color) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(cmp.kind.label, color)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (cmp.enoughPeers) "against your last ${cmp.peerCount} ${cmp.kind.plural}" else "${cmp.kind.rule}",
                    style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(cmp.headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (!cmp.enoughPeers) {
                Spacer(Modifier.height(12.dp))
                ProgressDots(cmp.peerCount, TripInsights.MIN_PEERS, color)
                Spacer(Modifier.height(8.dp))
                Text(
                    "A trip is only compared with earlier trips of the same kind, same car and same fuel, so a traffic jam is never judged against a highway run.",
                    style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
                )
                return@InstrumentCard
            }
            mainLine(cmp, trip, all, f)?.let { (row, points) ->
                Spacer(Modifier.height(14.dp))
                Text("${row.metric.label} on your ${cmp.kind.plural}", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                Spacer(Modifier.height(4.dp))
                TrendChart(points, { f.axis(row.metric, it) }, accent = AutoPilotColors.Brand,
                    usual = row.median, low = row.low, high = row.high, height = 170.dp)
            }
        }
        if (cmp.enoughPeers && cmp.rows.isNotEmpty()) {
            InstrumentCard(Modifier.fillMaxWidth()) {
                cmp.rows.forEachIndexed { i, row ->
                    if (i > 0) Spacer(Modifier.height(10.dp))
                    ComparisonRow(row, f)
                }
                Spacer(Modifier.height(6.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LegendDot("This trip", AutoPilotColors.TextPrimary)
                    LegendDot("Earlier trips", AutoPilotColors.TextTertiary.copy(alpha = 0.6f))
                    LegendDot("Usual range", AutoPilotColors.Brand.copy(alpha = 0.45f))
                }
            }
        }
        if (cmp.reasons.isNotEmpty()) {
            val worse = cmp.rows.firstOrNull { it.metric == TripInsights.Metric.ECONOMY || it.metric == TripInsights.Metric.COST }?.verdict == Verdict.WORSE
            InstrumentCard(Modifier.fillMaxWidth(), accent = if (worse) AutoPilotColors.Amber else AutoPilotColors.Green) {
                Text(if (worse) "What the data shows" else "What helped", style = MaterialTheme.typography.labelMedium, color = if (worse) AutoPilotColors.Amber else AutoPilotColors.Green)
                cmp.reasons.forEach {
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Text("•  ", color = AutoPilotColors.TextTertiary)
                        Text(UnitText.localize(it, imperial), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/** Main figure over earlier trips of the same kind plus this one, oldest first. */
private fun mainLine(cmp: TripComparison, trip: TripEntity, all: List<TripEntity>, f: TripFormat): Pair<MetricComparison, List<ChartPoint>>? {
    val row = cmp.rows.firstOrNull { it.metric == TripInsights.Metric.ECONOMY }
        ?: cmp.rows.firstOrNull { it.metric == TripInsights.Metric.COST }
        ?: cmp.rows.firstOrNull { it.metric == TripInsights.Metric.ECO_SCORE } ?: return null
    val points = row.peers.reversed().map { (at, v) -> ChartPoint(shortDate.format(Date(at)), v) } +
        ChartPoint("This trip", row.value, verdictColor(row.verdict).takeIf { row.verdict != Verdict.USUAL })
    return row to points
}

@Composable
private fun ComparisonRow(row: MetricComparison, f: TripFormat) {
    val color = verdictColor(row.verdict)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(row.metric.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text("usually ${f.of(row.metric, row.median)}", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        }
        DeltaChip(row.change, if (row.verdict == Verdict.USUAL) AutoPilotColors.TextSecondary else color)
    }
    RangeBar(
        value = row.value, peers = row.peers.map { it.second }, median = row.median, low = row.low, high = row.high,
        color = if (row.verdict == Verdict.USUAL) AutoPilotColors.Brand else color,
        format = { f.of(row.metric, it) }, betterHigher = row.metric.betterHigher,
    )
}

@Composable
private fun ProgressDots(have: Int, need: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        repeat(need) { i ->
            Box(Modifier.size(12.dp).clip(CircleShape).background(if (i < have) color else color.copy(alpha = 0.18f)))
            Spacer(Modifier.width(6.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text("$have of $need similar trips", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextSecondary)
    }
}

/** Sensor data of the trip: open it, or keep it from being removed. */
@Composable
fun TripRecordingCard(vm: AutoPilotViewModel, trip: TripEntity, onOpenRecording: (Long) -> Unit) {
    val settings by vm.settings.collectAsState()
    var session by remember(trip.recordingId) { mutableStateOf<RecordingSessionEntity?>(null) }
    var loaded by remember(trip.recordingId) { mutableStateOf(false) }
    var keep by remember(trip.id) { mutableStateOf(trip.keep) }
    LaunchedEffect(trip.recordingId) { session = trip.recordingId?.let { vm.recordingSession(it) }; loaded = true }
    if (!loaded) return
    val s = session
    InstrumentCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Sensor data", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (s != null) StatusBadge(if (s.auto) "Saved with the trip" else "Your recording", AutoPilotColors.Brand)
        }
        Spacer(Modifier.height(6.dp))
        if (s == null) {
            Text(
                if (!settings.recordTrips) "Not saved: recording every trip is off in Settings. The figures above are kept either way."
                else "No sensor data is kept for this trip. Only the newest ${settings.tripRecordingsKept} trip recordings are kept, and trips from before version 1.5.0 have none. The figures above stay.",
                style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
            )
            return@InstrumentCard
        }
        val minutes = (((s.endedAtMs ?: s.startedAtMs) - s.startedAtMs) / 60_000).coerceAtLeast(1)
        Text("${s.sampleCount} readings over $minutes min. Open them to see every sensor as a chart.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
        Spacer(Modifier.height(10.dp))
        AppButton("Open sensor charts", { onOpenRecording(s.id) }, icon = AppIcons.Chart, kind = ButtonKind.Secondary)
        if (s.auto) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep this recording", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("Older trip recordings are removed after ${settings.tripRecordingsKept}. A kept one stays.", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
                Switch(keep, { keep = it; vm.setTripKeep(trip.id, it) })
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ trips list

private enum class Overview(val label: String) { ECONOMY("Economy"), COST("Cost/km"), ECO("Eco score"), DISTANCE("Distance") }

/** Bar chart of the newest trips of one car, coloured by kind, with a link to the health trends. */
@Composable
fun TripsOverviewCard(trips: List<TripEntity>, onOpen: (Long) -> Unit, onTrends: () -> Unit) {
    val imperial = LocalImperial.current
    val newest = trips.firstOrNull() ?: return
    val recent = remember(trips) {
        trips.filter { it.vehicleId == newest.vehicleId && it.source == newest.source }.take(20).reversed()
    }
    val f = TripFormat(imperial, newest.fuelUnit == "kg")
    fun value(o: Overview, t: TripEntity): Double? = when (o) {
        Overview.ECONOMY -> t.economy?.takeIf { t.fuelUnit == newest.fuelUnit }?.let { if (t.fuelUnit == "kg") (if (imperial) it * 0.621371 else it) else (if (imperial) it * 2.35215 else it) }
        Overview.COST -> TripInsights.costPerKm(t)?.let { if (imperial) it / 0.621371 else it }
        Overview.ECO -> t.ecoScore.toDouble()
        Overview.DISTANCE -> if (imperial) t.distanceKm * 0.621371 else t.distanceKm
    }
    val options = Overview.entries.filter { o -> recent.count { value(o, it) != null } >= 2 }
    var metric by remember { mutableStateOf(options.firstOrNull() ?: Overview.ECO) }
    val kinds = recent.map { TripInsights.kind(it) }.toSet()
    InstrumentCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Your last ${recent.size} trips", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(newest.vehicleName, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
        }
        if (recent.size < 2) {
            Spacer(Modifier.height(8.dp))
            Text("The chart appears after your second trip.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
        } else {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { o -> FilterChip(o.label, metric == o, { metric = o }) }
            }
            Spacer(Modifier.height(12.dp))
            val items = recent.map { BarItem(it.id, shortDate.format(Date(it.startedAtMs)), value(metric, it), kindColor(TripInsights.kind(it))) }
            val fmt: (Double) -> String = when (metric) {
                Overview.ECO -> { v -> v.roundToInt().toString() }
                Overview.COST -> { v -> "%.1f".format(v) }
                else -> { v -> "%.0f".format(v) }
            }
            Box(Modifier.fillMaxWidth()) { TripBars(items, fmt, onOpen = onOpen) }
            Spacer(Modifier.height(6.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TripKind.entries.filter { it in kinds }.forEach { LegendDot(it.label, kindColor(it)) }
                LegendDot("Average", AutoPilotColors.TextSecondary, dashed = true)
            }
            if (metric == Overview.ECONOMY || metric == Overview.COST) {
                Spacer(Modifier.height(4.dp))
                Text("Different kinds of trip use different amounts of fuel. Each trip report compares only like with like.", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
        }
        Spacer(Modifier.height(12.dp))
        AppButton("Car health over trips", onTrends, icon = AppIcons.Pulse, kind = ButtonKind.Secondary)
    }
}

// ------------------------------------------------------------------------------------------------ health trends

private fun statusColor(s: TrendStatus): Color = when (s) {
    TrendStatus.WORSE -> AutoPilotColors.Red
    TrendStatus.CHANGED -> AutoPilotColors.Amber
    TrendStatus.BETTER -> AutoPilotColors.Green
    TrendStatus.STABLE -> AutoPilotColors.Brand
    TrendStatus.NOT_ENOUGH, TrendStatus.UNAVAILABLE -> AutoPilotColors.TextTertiary
}

private fun statusText(s: TrendStatus): String = when (s) {
    TrendStatus.WORSE -> "Getting worse"
    TrendStatus.CHANGED -> "Changed"
    TrendStatus.BETTER -> "Better"
    TrendStatus.STABLE -> "Steady"
    TrendStatus.NOT_ENOUGH -> "Too few trips"
    TrendStatus.UNAVAILABLE -> "Not reported"
}

@Composable
fun HealthTrendsScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onOpenTrip: (Long) -> Unit) {
    val trips by vm.trips.collectAsState()
    val vehicles = remember(trips) { trips.distinctBy { it.vehicleId }.map { it.vehicleId to it.vehicleName } }
    var vehicleId by remember(vehicles) { mutableStateOf(vehicles.firstOrNull()?.first) }
    var trends by remember { mutableStateOf<List<HealthTrend>?>(null) }
    var count by remember { mutableStateOf(0) }
    LaunchedEffect(vehicleId, trips) {
        val id = vehicleId ?: return@LaunchedEffect
        val list = vm.tripsOf(id)
        count = list.size
        trends = HealthTrends.trends(list)
    }
    val imperial = LocalImperial.current
    val f = TripFormat(imperial, false)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Car health over trips", subtitle = vehicles.firstOrNull { it.first == vehicleId }?.second, onBack = onBack) }
        if (vehicles.size > 1) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    vehicles.forEach { (id, name) -> FilterChip(name, id == vehicleId, { vehicleId = id }) }
                }
            }
        }
        val list = trends
        if (vehicleId == null) {
            item { StatePanel("No trips yet", "Drive with the adapter connected. Each trip adds one point to every chart here.", icon = AppIcons.Car) }
            return@LazyColumn
        }
        if (list == null) return@LazyColumn
        item {
            val worse = list.count { it.status == TrendStatus.WORSE || it.status == TrendStatus.CHANGED }
            val steady = list.count { it.status == TrendStatus.STABLE || it.status == TrendStatus.BETTER }
            InstrumentCard(accent = if (worse > 0) AutoPilotColors.Amber else AutoPilotColors.Brand) {
                Text(
                    when {
                        worse > 0 -> "$worse value${if (worse > 1) "s have" else " has"} changed. Worth a look."
                        steady > 0 -> "No slow changes found over your trips."
                        else -> "Collecting: trends need a few more trips."
                    },
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Each value is measured the same way on every drive ($count trips so far). A change is shown only when your last ${HealthTrends.RECENT} trips differ from the earlier ones by more than the usual trip-to-trip spread. It is a hint to have the car checked, not a diagnosis.",
                    style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
                )
            }
        }
        items(list.sortedBy { order(it.status) }, key = { it.signal.name }) { t -> TrendCard(t, f, imperial, onOpenTrip) }
    }
}

private fun order(s: TrendStatus) = when (s) {
    TrendStatus.WORSE -> 0; TrendStatus.CHANGED -> 1; TrendStatus.BETTER -> 2; TrendStatus.STABLE -> 3; TrendStatus.NOT_ENOUGH -> 4; TrendStatus.UNAVAILABLE -> 5
}

@Composable
private fun TrendCard(t: HealthTrend, f: TripFormat, imperial: Boolean, onOpenTrip: (Long) -> Unit) {
    val color = statusColor(t.status)
    var selected by remember(t) { mutableStateOf<Int?>(null) }
    InstrumentCard(accent = color.takeIf { t.status == TrendStatus.WORSE || t.status == TrendStatus.CHANGED }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.signal.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                t.points.lastOrNull()?.let {
                    Text("Last trip: ${f.signal(t.signal, it.value)}", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
            }
            StatusBadge(statusText(t.status), color)
        }
        Spacer(Modifier.height(8.dp))
        Text(UnitText.localize(t.message, imperial), style = MaterialTheme.typography.bodyMedium)
        if (t.points.size >= 2) {
            Spacer(Modifier.height(10.dp))
            val flagged = t.status == TrendStatus.WORSE || t.status == TrendStatus.CHANGED || t.status == TrendStatus.BETTER
            val points = t.points.mapIndexed { i, p ->
                ChartPoint(shortDate.format(Date(p.atMs)), p.value, color.takeIf { flagged && i == t.points.lastIndex })
            }
            val accent = AutoPilotColors.Brand
            TrendChart(
                points, { v -> f.signal(t.signal, v).substringBefore(' ') }, accent = accent,
                usual = t.usual, low = t.low, high = t.high, height = 160.dp,
                onSelect = { selected = it },
            )
            selected?.let { i ->
                val p = t.points[i]
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${longDate.format(Date(p.atMs))}: ${f.signal(t.signal, p.value)}", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextSecondary, modifier = Modifier.weight(1f))
                    AppButton("Open trip", { onOpenTrip(p.tripId) }, kind = ButtonKind.Ghost, compact = true)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(UnitText.localize(t.signal.what, imperial), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}
