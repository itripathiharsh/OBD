package com.autopilot.obd.ui.screens.analysis

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.Finding
import com.autopilot.obd.analysis.FindingSeverity
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.MetricInsight
import com.autopilot.obd.analysis.MetricKnowledge as K
import com.autopilot.obd.analysis.MetricUnit
import com.autopilot.obd.analysis.SectionInsights
import com.autopilot.obd.ui.components.SummaryCard
import com.autopilot.obd.analysis.PidStats
import com.autopilot.obd.analysis.SystemArea
import com.autopilot.obd.analysis.SystemHealth
import com.autopilot.obd.analysis.SystemStatus
import com.autopilot.obd.telemetry.pid.PidCategory
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.CentredBar
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.InsightTile
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.MetricTile
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.TwoColumnGrid
import com.autopilot.obd.ui.components.rememberPidInfo
import com.autopilot.obd.ui.components.soft
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import java.util.Locale
import kotlin.math.abs

/** Section titles shared by the live Analysis tab and the recording replay. */
val analysisSections = listOf("Summary", "Engine", "Fuel & economy", "Charging", "Driving", "Emissions", "Statistics")

/** Unit-aware formatting for derived metrics. */
class Fmt(val imperial: Boolean) {
    fun n(v: Double?, d: Int = 0): String = v?.let { "%.${d}f".format(Locale.US, it) } ?: "—"
    fun speed(kph: Double?) = n(kph?.let { if (imperial) it * 0.621371 else it })
    val speedUnit get() = if (imperial) "mph" else "km/h"
    fun dist(km: Double?) = n(km?.let { if (imperial) it * 0.621371 else it }, 1)
    val distUnit get() = if (imperial) "mi" else "km"
    fun temp(c: Double?) = n(c?.let { if (imperial) it * 9 / 5 + 32 else it })
    val tempUnit get() = if (imperial) "°F" else "°C"
    fun duration(ms: Long): String {
        val s = ms / 1000
        return when {
            s >= 3600 -> "%dh %02dm".format(s / 3600, (s % 3600) / 60)
            s >= 60 -> "%dm %02ds".format(s / 60, s % 60)
            else -> "${s}s"
        }
    }
}

private val pagePadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp)

/**
 * One analysis section. [top] lets the live tab put the recording card above the summary.
 */
@Composable
fun AnalysisPage(
    page: Int,
    a: AnalysisSnapshot,
    imperial: Boolean,
    onOpenSection: (Int) -> Unit = {},
    top: (LazyListScope.() -> Unit)? = null,
    specs: VehicleSpecs? = null,
    /** When opened from a Home system card: that system's status and findings go first. */
    focus: SystemArea? = null,
) {
    val f = Fmt(imperial)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (page == 0) top?.invoke(this)
        if (a.sampleCount == 0L) {
            item {
                StatePanel(
                    "Waiting for data",
                    "Analysis starts as soon as the vehicle sends live values. Leave the engine running for a minute for idle and charging checks.",
                    accent = AutoPilotColors.TextTertiary,
                    icon = AppIcons.Chart,
                )
            }
            return@LazyColumn
        }
        if (focus != null) focusHeader(a, focus)
        if (page in 1..5) {
            item { SummaryCard("${analysisSections[page]} summary", SectionInsights.lead(page, a), SectionInsights.of(page, a, specs), imperial) }
        } else if (page == 0) {
            item {
                SummaryCard("Summary of all checks", "Key values from every section, worst first. Tap a line for the explanation.", (1..5).flatMap { SectionInsights.of(it, a, specs) }, imperial)
            }
        }
        when (page) {
            0 -> summary(a, f, onOpenSection)
            1 -> engine(a, f, specs, focus)
            2 -> fuel(a, f, specs)
            3 -> charging(a, f)
            4 -> driving(a, f, specs)
            5 -> emissions(a, f)
            else -> statistics(a, imperial)
        }
    }
}

// ------------------------------------------------------------------ summary

fun areaPage(area: SystemArea) = when (area) {
    SystemArea.ENGINE, SystemArea.COOLING, SystemArea.AIR -> 1
    SystemArea.FUEL -> 2
    SystemArea.ELECTRICAL -> 3
    SystemArea.DRIVING -> 4
    SystemArea.EMISSIONS -> 5
}

private fun healthColor(h: SystemHealth) = when (h) {
    SystemHealth.OK -> AutoPilotColors.Green
    SystemHealth.WATCH -> AutoPilotColors.Amber
    SystemHealth.ATTENTION -> AutoPilotColors.Red
    SystemHealth.NO_DATA -> AutoPilotColors.TextTertiary
}

fun severityColor(s: FindingSeverity) = when (s) {
    FindingSeverity.INFO -> AutoPilotColors.Brand
    FindingSeverity.WATCH -> AutoPilotColors.Amber
    FindingSeverity.ATTENTION -> AutoPilotColors.Red
}

private fun areaIcon(area: SystemArea) = when (area) {
    SystemArea.ENGINE -> AppIcons.Engine
    SystemArea.COOLING -> AppIcons.Thermo
    SystemArea.FUEL -> AppIcons.Fuel
    SystemArea.AIR -> AppIcons.Gauge
    SystemArea.ELECTRICAL -> AppIcons.Battery
    SystemArea.EMISSIONS -> AppIcons.Leaf
    SystemArea.DRIVING -> AppIcons.Car
}

private fun LazyListScope.summary(a: AnalysisSnapshot, f: Fmt, onOpenSection: (Int) -> Unit) {
    item {
        Text(
            "Based on ${f.duration(a.durationMs)} of data · ${a.sampleCount} samples" +
                (a.derived.samplesPerSecond?.let { " · %.1f/s".format(it) } ?: ""),
            style = MaterialTheme.typography.labelMedium,
            color = AutoPilotColors.TextTertiary,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        )
    }
    item { SectionHeading("Systems") }
    item {
        TwoColumnGrid(a.systems) { status, modifier -> SystemCard(status, modifier) { onOpenSection(areaPage(status.area)) } }
    }
    val active = a.findings.filter { it.active }
    val past = a.findings.filter { !it.active }
    item { SectionHeading(if (active.isEmpty()) "Findings" else "Findings (${active.size})") }
    if (active.isEmpty()) {
        item {
            StatePanel(
                "No issues found",
                "Every check this vehicle's data allows is passing. Checks keep running for as long as data arrives.",
                accent = AutoPilotColors.Green,
                icon = AppIcons.Check,
            )
        }
    } else {
        items(active, key = { "a-" + it.id }) { FindingCard(it) }
    }
    if (past.isNotEmpty()) {
        item { SectionHeading("Seen earlier, now clear") }
        items(past, key = { "p-" + it.id }) { FindingCard(it) }
    }
    item { HowItWorks() }
}

@Composable
fun SystemCard(status: SystemStatus, modifier: Modifier, onClick: (() -> Unit)?) {
    val color = healthColor(status.health)
    InstrumentCard(modifier = modifier, contentPadding = 14.dp, onClick = onClick, accent = color.takeIf { status.health == SystemHealth.WATCH || status.health == SystemHealth.ATTENTION }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(areaIcon(status.area), tint = if (status.health == SystemHealth.NO_DATA) AutoPilotColors.TextTertiary else color, size = 34.dp)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        }
        Spacer(Modifier.height(10.dp))
        Text(status.area.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(status.health.label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(com.autopilot.obd.ui.format.UnitText.localize(status.summary, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun FindingCard(finding: Finding) {
    var expanded by rememberSaveable(finding.id) { mutableStateOf(finding.active && finding.severity != FindingSeverity.INFO) }
    val color = severityColor(finding.severity)
    InstrumentCard(
        modifier = Modifier.animateContentSize(),
        accent = color.takeIf { finding.active },
        contentPadding = 0.dp,
        onClick = { expanded = !expanded },
    ) {
        Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            Box(
                Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(if (finding.active) color else AutoPilotColors.Border),
            )
            Column(Modifier.padding(14.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        finding.severity.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(color.soft(0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(finding.area.label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                    Spacer(Modifier.weight(1f))
                    if (!finding.active) Text("Cleared", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
                Spacer(Modifier.height(6.dp))
                Text(finding.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(com.autopilot.obd.ui.format.UnitText.localize(finding.evidence, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (expanded) {
                    Spacer(Modifier.height(8.dp))
                    Text(com.autopilot.obd.ui.format.UnitText.localize(finding.advice, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun HowItWorks() {
    InstrumentCard(contentPadding = 16.dp) {
        Text("How this analysis works", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Deterministic rules and statistics run on your phone. No AI model and no internet are involved, and every " +
                "verdict shows the numbers behind it. A condition must persist before it is raised, so a single noisy " +
                "sample never triggers a warning.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ------------------------------------------------------------------ section helpers

/** A two-column grid of explained boxes. Null cells (data this car never reports) are skipped. */
private fun LazyListScope.insights(imperial: Boolean, vararg cells: MetricInsight?) {
    val list = cells.filterNotNull()
    if (list.isEmpty()) return
    item { TwoColumnGrid(list) { m, modifier -> InsightTile(m, imperial, modifier) } }
}

/** A raw-parameter box, or null when this car has not reported the parameter. */
private fun pidBox(a: AnalysisSnapshot, pid: Int, title: String, unit: MetricUnit, pick: (PidStats) -> Double? = { it.last }): MetricInsight? =
    a.stats[pid]?.takeIf { it.count > 0 }?.let { K.pidNow(a, pid, title, unit, pick) }

private fun LazyListScope.statRows(a: AnalysisSnapshot, f: Fmt, pids: List<Int>, title: String) {
    val rows = pids.mapNotNull { a.stats[it] }.filter { it.count > 0 }
    if (rows.isEmpty()) return
    item { SectionHeading(title) }
    item {
        InstrumentCard(contentPadding = 0.dp) {
            rows.forEachIndexed { index, s ->
                StatLine(s, f.imperial)
                if (index < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline))
            }
        }
    }
}

@Composable
private fun StatLine(s: PidStats, imperial: Boolean) {
    val definition = PidRegistry.find(s.pid) ?: return
    val open = rememberPidInfo()
    fun v(x: Double?) = x?.let { "%.${definition.decimals}f".format(UnitDisplay.convert(definition, it, imperial).value) } ?: "—"
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = { open(s.pid) }, onLongClick = { open(s.pid) })
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(definition.shortName, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(
                "${s.count} samples" + (s.rateHz?.let { " · %.1f/s".format(it) } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
            )
        }
        StatCol("min", v(s.min))
        StatCol("avg", v(s.mean))
        StatCol("max", v(s.max))
        Text(
            UnitDisplay.unitLabel(definition, imperial),
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
            modifier = Modifier.width(36.dp).padding(start = 6.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun StatCol(label: String, value: String) {
    Column(Modifier.width(58.dp), horizontalAlignment = Alignment.End) {
        Text(value, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

private fun LazyListScope.note(text: String) {
    item {
        Text(text, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
    }
}

private fun LazyListScope.holdHint() = note("Tap or hold any box to see why it reads that value, and where it sits between low, typical and high.")

// ------------------------------------------------------------------ engine (also cooling and air)

private fun LazyListScope.engine(a: AnalysisSnapshot, f: Fmt, specs: VehicleSpecs?, focus: SystemArea?) {
    val im = f.imperial
    val d = a.derived
    fun idle() {
        item { SectionHeading("Idle quality") }
        if (d.idleRpmMean == null) note("Idle checks run while the car is stationary with the engine running. Let it idle for 15 seconds.")
        insights(im, K.idleRpm(a, specs), K.idleStability(a), K.idleLoad(a), K.idleMap(a))
    }
    fun temperature() {
        item { SectionHeading("Temperature and cooling") }
        insights(im, pidBox(a, 0x05, "Coolant now", MetricUnit.TEMP), K.warmup(a), K.startCoolant(a), K.peakCoolant(a), pidBox(a, 0x5C, "Oil temperature", MetricUnit.TEMP))
    }
    fun air() {
        item { SectionHeading("Air intake") }
        insights(
            im,
            pidBox(a, 0x0F, "Intake air temp", MetricUnit.TEMP),
            pidBox(a, 0x10, "Airflow (MAF)", MetricUnit.GRAMS_PER_S),
            pidBox(a, 0x46, "Outside air", MetricUnit.TEMP),
            K.baro(a).takeIf { d.baroKpa != null },
            K.peakBoost(a).takeIf { d.peakBoostKpa != null },
        )
    }
    fun load() {
        item { SectionHeading("Load and speed") }
        insights(im, K.maxRpm(a, specs), K.highRpmTime(a), K.runTime(a), K.avgLoad(a))
    }
    fun power() {
        item { SectionHeading("Power and torque") }
        if (d.powerKw == null && d.peakPowerKw == null) note("Power appears with the engine running when the car reports torque (PIDs 62 + 63) or fuel flow. Peak figures need a firm full-throttle pull.")
        insights(im, K.powerNow(a, specs), K.peakPower(a, specs), K.torque(a, specs, peak = false), K.torque(a, specs, peak = true))
    }
    fun extraSensors() {
        val boxes = listOfNotNull(
            pidBox(a, PidRegistry.channel(0x67, 1), "Coolant sensor 2", MetricUnit.TEMP),
            pidBox(a, PidRegistry.channel(0x68, 1), "Intake air sensor 2", MetricUnit.TEMP),
            pidBox(a, 0x84, "Manifold surface temp", MetricUnit.TEMP),
            pidBox(a, 0x7F, "Engine hours (lifetime)", MetricUnit.HOURS),
            K.odometer(a).takeIf { a.stats[0xA6] != null },
        )
        if (boxes.isEmpty()) return
        item { SectionHeading("Extra sensors and totals") }
        insights(im, *boxes.toTypedArray())
    }
    fun turbo() {
        val boxes = listOfNotNull(
            pidBox(a, 0x70, "Boost commanded", MetricUnit.KPA),
            pidBox(a, PidRegistry.channel(0x70, 1), "Boost actual", MetricUnit.KPA),
            pidBox(a, 0x74, "Turbo speed", MetricUnit.RPM),
            pidBox(a, 0x71, "VGT position", MetricUnit.PERCENT),
            pidBox(a, 0x72, "Wastegate", MetricUnit.PERCENT),
            pidBox(a, 0x6F, "Compressor inlet", MetricUnit.KPA),
            pidBox(a, 0x77, "Charge-air temp", MetricUnit.TEMP),
            pidBox(a, PidRegistry.channel(0x75, 1), "Compressor outlet", MetricUnit.TEMP),
            pidBox(a, PidRegistry.channel(0x75, 2), "Turbine inlet", MetricUnit.TEMP),
            pidBox(a, 0x73, "Exhaust back-pressure", MetricUnit.KPA),
        )
        if (boxes.isEmpty()) return
        item { SectionHeading("Turbo") }
        insights(im, *boxes.toTypedArray())
        note("Boost here is absolute pressure: subtract barometric (about 100 kPa) for gauge boost. Boost actual should follow commanded within ~10 kPa under load.")
    }
    when (focus) {
        SystemArea.COOLING -> { temperature(); idle(); air(); load(); power(); turbo(); extraSensors() }
        SystemArea.AIR -> { air(); turbo(); idle(); temperature(); load(); power(); extraSensors() }
        else -> { idle(); temperature(); load(); power(); air(); turbo(); extraSensors() }
    }
    holdHint()
    statRows(a, f, PidRegistry.all().filter { it.category == PidCategory.ENGINE }.map { it.pid }, "Engine parameters")
}

// ------------------------------------------------------------------ fuel

private fun LazyListScope.fuel(a: AnalysisSnapshot, f: Fmt, specs: VehicleSpecs?) {
    val im = f.imperial
    val d = a.derived
    item { SectionHeading("Economy") }
    insights(im, K.fuelRate(a, specs), K.instantEconomy(a, specs), K.avgEconomy(a, specs), K.fuelUsed(a), K.distance(a), K.co2(a), K.tripCost(a, specs), pidBox(a, 0x2F, "Fuel level", MetricUnit.PERCENT))
    if (d.fuelRateSource == null && a.context.fuel == FuelKind.DIESEL) {
        note("This diesel does not report fuel rate (PID 5E). Diesels run at a varying air-fuel ratio, so fuel flow cannot be derived honestly from airflow.")
    } else if (d.fuelRateSource?.startsWith("Estimated") == true) {
        note("Fuel figures are estimated from mass airflow at the chemically correct ratio (14.7:1). Accuracy is typically within 5–10% in steady driving.")
    }
    if (d.lambda != null || a.stats[0x44] != null) {
        item { SectionHeading("Air-fuel mixture") }
        insights(im, K.lambdaNow(a).takeIf { d.lambda != null }, K.afr(a).takeIf { d.afr != null }, pidBox(a, 0x44, "Commanded λ", MetricUnit.RATIO), pidBox(a, 0x03, "Fuel system status", MetricUnit.COUNT)?.let { m -> m.copy(verdict = when (m.value?.toInt()) { 1 -> "Open loop: warming up"; 2 -> "Closed loop: normal"; 4 -> "Open loop: load or coasting"; 8 -> "Open loop: system fault"; 16 -> "Closed loop: sensor fault"; else -> "Not reported" }) })
    }
    insights(im, pidBox(a, PidRegistry.channel(0x6D, 1), "Rail pressure", MetricUnit.KPA), pidBox(a, 0x6D, "Rail pressure target", MetricUnit.KPA), pidBox(a, 0xA2, "Fuel per stroke", MetricUnit.MG))
    item { SectionHeading("Fuel trims") }
    insights(
        im,
        K.fuelTrim(a, "Idle · bank 1", d.trimIdleB1, idle = true),
        K.fuelTrim(a, "Cruise · bank 1", d.trimLoadB1, idle = false),
        if (d.trimIdleB2 != null || d.trimLoadB2 != null) K.fuelTrim(a, "Idle · bank 2", d.trimIdleB2, idle = true) else null,
        if (d.trimIdleB2 != null || d.trimLoadB2 != null) K.fuelTrim(a, "Cruise · bank 2", d.trimLoadB2, idle = false) else null,
    )
    note(
        "Total trim = short + long term, on a warm engine. Positive means the ECU adds fuel (lean), negative removes it (rich). " +
            "Healthy engines stay within ±10%. Lean only at idle points to a vacuum leak; lean under load points to fuel delivery.",
    )
    statRows(a, f, PidRegistry.all().filter { it.category == PidCategory.FUEL }.map { it.pid }, "Fuel parameters")
}

// ------------------------------------------------------------------ charging

private fun LazyListScope.charging(a: AnalysisSnapshot, f: Fmt) {
    if (a.stats[0x42] == null) {
        item {
            StatePanel("No voltage data", "This vehicle does not report control-module voltage (PID 42).", accent = AutoPilotColors.TextTertiary, icon = AppIcons.Battery)
        }
        return
    }
    item { SectionHeading("Battery and alternator") }
    insights(
        f.imperial,
        pidBox(a, 0x42, "Voltage now", MetricUnit.VOLT),
        K.chargingAvg(a),
        K.restingV(a),
        K.crankingMin(a),
        K.voltExtreme(a, lowest = true),
        K.voltExtreme(a, lowest = false),
    )
    note("Cars with smart charging (most since ~2015) let the voltage fall to ~12.6–13 V while cruising and raise it when braking. Only sustained low voltage at idle with loads on is a fault sign.")
    holdHint()
}

// ------------------------------------------------------------------ driving

private fun LazyListScope.driving(a: AnalysisSnapshot, f: Fmt, specs: VehicleSpecs?) {
    val im = f.imperial
    item { SectionHeading("Trip") }
    insights(im, K.distance(a), K.movingTime(a), K.idleTime(a), K.idleShare(a), K.topSpeed(a), K.avgSpeed(a))
    item { SectionHeading("Driving style") }
    insights(im, K.harshEvents(a, braking = false), K.harshEvents(a, braking = true), K.peakG(a, braking = false), K.peakG(a, braking = true))
    note("Acceleration is derived from the ECU's road speed, which updates about 3–4 times a second in 1 km/h steps, so peaks are smoothed.")
    item { SectionHeading("Gear") }
    insights(im, K.gear(a, specs), pidBox(a, 0xA4, "Gearbox ratio", MetricUnit.GEAR_RATIO))
    item { SectionHeading("Performance timers") }
    note("Recorded automatically during normal driving: each run must be continuous (lifting off cancels it). Only test where it is safe and legal.")
    insights(im, *listOf("0-60", "0-100", "60-100", "80-120", "quarter", "100-0", "60-0").map { K.timer(a, specs, it) }.toTypedArray())
    holdHint()
}

// ------------------------------------------------------------------ emissions

private fun LazyListScope.emissions(a: AnalysisSnapshot, f: Fmt) {
    val im = f.imperial
    item { SectionHeading("Oxygen sensors") }
    insights(im, K.o2Upstream(a), K.o2Downstream(a), pidBox(a, 0x44, "Commanded λ", MetricUnit.RATIO), pidBox(a, 0x24, "Wide-band λ B1S1", MetricUnit.RATIO), pidBox(a, 0x34, "Wide-band λ B1S1", MetricUnit.RATIO))
    item { SectionHeading("Exhaust") }
    insights(
        im,
        K.catalystPeak(a).takeIf { a.stats[0x3C] != null },
        K.milDistance(a).takeIf { a.stats[0x21] != null },
        pidBox(a, 0x2C, "EGR commanded", MetricUnit.PERCENT),
        pidBox(a, 0x7C, "DPF temperature", MetricUnit.TEMP),
    )
    val after = listOfNotNull(
        pidBox(a, 0x3E, "Catalyst B1 sensor 2", MetricUnit.TEMP),
        pidBox(a, 0x78, "Exhaust gas temp", MetricUnit.TEMP),
        pidBox(a, 0x7A, "DPF pressure drop", MetricUnit.KPA),
        pidBox(a, PidRegistry.channel(0x69, 1), "EGR actual", MetricUnit.PERCENT),
        pidBox(a, PidRegistry.channel(0x69, 2), "EGR error", MetricUnit.SIGNED_PERCENT),
        pidBox(a, 0x83, "NOx before SCR", MetricUnit.PPM),
        pidBox(a, PidRegistry.channel(0x83, 1), "NOx after SCR", MetricUnit.PPM),
        pidBox(a, 0x85, "AdBlue level", MetricUnit.PERCENT) ?: pidBox(a, 0x9B, "AdBlue level", MetricUnit.PERCENT),
        pidBox(a, PidRegistry.channel(0x9B, 1), "AdBlue concentration", MetricUnit.PERCENT),
    )
    if (after.isNotEmpty()) {
        item { SectionHeading("Diesel and after-treatment") }
        insights(im, *after.toTypedArray())
        note("DPF pressure drop is judged at idle: it rises as soot builds up and falls after a regeneration. EGR error is actual minus commanded valve opening.")
    }
    note("For the ECU's own catalyst, oxygen-sensor and EVAP test results with their pass limits, run Diagnostics › Monitor tests.")
    holdHint()
    statRows(a, f, PidRegistry.all().filter { it.category == PidCategory.EMISSIONS }.map { it.pid }, "Emissions parameters")
}

// ------------------------------------------------------------------ statistics

private fun LazyListScope.statistics(a: AnalysisSnapshot, imperial: Boolean) {
    val f = Fmt(imperial)
    PidCategory.entries.forEach { category ->
        val pids = PidRegistry.all().filter { it.category == category }.map { it.pid }
        statRows(a, f, pids, category.label)
    }
    note("Min, average and maximum since this session started. Long-press a parameter elsewhere to see it against its typical range.")
}

// ------------------------------------------------------------------ focused view (from Home)

/** Areas whose detail lives on the same page, shown together when a Home card opens that page. */
private fun pageAreas(area: SystemArea): List<SystemArea> = SystemArea.entries.filter { areaPage(it) == areaPage(area) }.sortedBy { if (it == area) 0 else 1 }

private fun LazyListScope.focusHeader(a: AnalysisSnapshot, area: SystemArea) {
    val areas = pageAreas(area)
    a.systems.firstOrNull { it.area == area }?.let { status ->
        item { SystemCard(status, Modifier.fillMaxWidth(), null) }
    }
    val findings = a.findings.filter { it.active && it.area in areas }
    if (findings.isNotEmpty()) {
        item { SectionHeading("Findings (${findings.size})") }
        items(findings, key = { "f-" + it.id }) { FindingCard(it) }
    }
}
