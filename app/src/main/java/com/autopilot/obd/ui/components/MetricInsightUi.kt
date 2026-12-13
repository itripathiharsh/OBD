package com.autopilot.obd.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.analysis.Level
import com.autopilot.obd.analysis.MetricInsight
import com.autopilot.obd.analysis.MetricUnit
import com.autopilot.obd.analysis.PidRange
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay
import com.autopilot.obd.ui.theme.DataMedium
import java.util.Locale
import kotlin.math.abs

/** Unit conversion and formatting for [MetricInsight] values. */
class MetricDisplay(val imperial: Boolean) {
    fun convert(unit: MetricUnit, v: Double): Double = when (unit) {
        MetricUnit.TEMP -> if (imperial) v * 9 / 5 + 32 else v
        MetricUnit.SPEED, MetricUnit.DISTANCE, MetricUnit.ECONOMY_KG -> if (imperial) v * 0.621371 else v
        MetricUnit.ECONOMY -> if (imperial) v * 2.35215 else v
        MetricUnit.VOLUME, MetricUnit.LPH -> if (imperial) v * 0.264172 else v
        MetricUnit.GRAMS_PER_KM -> if (imperial) v / 0.621371 else v
        MetricUnit.KPA -> if (imperial) v * 0.145038 else v
        MetricUnit.KW -> if (imperial) v * 1.341 else v
        MetricUnit.NM -> if (imperial) v * 0.737562 else v
        MetricUnit.METRES -> if (imperial) v * 3.28084 else v
        else -> v
    }

    fun unitLabel(unit: MetricUnit): String = when (unit) {
        MetricUnit.RPM, MetricUnit.RPM_SPREAD -> "rpm"
        MetricUnit.PERCENT, MetricUnit.SIGNED_PERCENT -> "%"
        MetricUnit.KPA -> if (imperial) "psi" else "kPa"
        MetricUnit.TEMP -> if (imperial) "°F" else "°C"
        MetricUnit.SPEED -> if (imperial) "mph" else "km/h"
        MetricUnit.DISTANCE -> if (imperial) "mi" else "km"
        MetricUnit.ECONOMY -> if (imperial) "mpg" else "km/L"
        MetricUnit.VOLUME -> if (imperial) "gal" else "L"
        MetricUnit.ECONOMY_KG -> if (imperial) "mi/kg" else "km/kg"
        MetricUnit.KG_PER_H -> "kg/h"
        MetricUnit.LPH -> if (imperial) "gal/h" else "L/h"
        MetricUnit.VOLT -> "V"
        MetricUnit.G -> "g"
        MetricUnit.KG -> "kg"
        MetricUnit.GRAMS_PER_KM -> if (imperial) "g/mi" else "g/km"
        MetricUnit.GRAMS_PER_S -> "g/s"
        MetricUnit.RATIO -> "λ"
        MetricUnit.KW -> if (imperial) "hp" else "kW"
        MetricUnit.NM -> if (imperial) "lb·ft" else "Nm"
        MetricUnit.AFR -> ":1"
        MetricUnit.TIMER -> "s"
        MetricUnit.METRES -> if (imperial) "ft" else "m"
        MetricUnit.MONEY -> ""
        MetricUnit.HOURS -> "h"
        MetricUnit.PPM -> "ppm"
        MetricUnit.MG -> "mg"
        MetricUnit.GEAR_RATIO -> ":1"
        MetricUnit.SECONDS, MetricUnit.COUNT -> ""
    }

    private fun decimals(unit: MetricUnit, shown: Double) = when (unit) {
        MetricUnit.VOLT, MetricUnit.G, MetricUnit.LPH, MetricUnit.KG_PER_H, MetricUnit.KG, MetricUnit.VOLUME, MetricUnit.RATIO, MetricUnit.GEAR_RATIO -> 2
        MetricUnit.ECONOMY, MetricUnit.ECONOMY_KG, MetricUnit.SIGNED_PERCENT, MetricUnit.GRAMS_PER_S, MetricUnit.AFR, MetricUnit.TIMER -> 1
        MetricUnit.DISTANCE -> if (abs(shown) < 100) 1 else 0
        MetricUnit.KPA -> if (imperial) 1 else 0
        else -> 0
    }

    /** Value text without unit. */
    fun text(unit: MetricUnit, v: Double?): String {
        if (v == null) return "—"
        val shown = convert(unit, v)
        return when (unit) {
            MetricUnit.SECONDS -> duration(v.toLong(), long = true)
            MetricUnit.RPM_SPREAD -> "±" + "%.0f".format(Locale.US, shown)
            MetricUnit.SIGNED_PERCENT -> (if (shown >= 0) "+" else "") + "%.1f".format(Locale.US, shown)
            MetricUnit.MONEY -> "₹" + "%.0f".format(Locale.US, shown)
            else -> "%.${decimals(unit, shown)}f".format(Locale.US, shown)
        }
    }

    /** Compact text for range-bar tick labels (already in display units). */
    fun tick(unit: MetricUnit): (Double) -> String = { shown ->
        when (unit) {
            MetricUnit.SECONDS -> duration(shown.toLong(), long = false)
            MetricUnit.VOLT -> "%.1f".format(Locale.US, shown)
            MetricUnit.G -> "%.2f".format(Locale.US, shown)
            MetricUnit.RATIO -> "%.2f".format(Locale.US, shown)
            MetricUnit.LPH, MetricUnit.ECONOMY, MetricUnit.AFR, MetricUnit.TIMER -> "%.1f".format(Locale.US, shown)
            else -> "%.0f".format(Locale.US, shown)
        }
    }

    fun range(unit: MetricUnit, r: PidRange): PidRange {
        fun c(x: Double?) = x?.let { convert(unit, it) }
        return r.copy(
            displayMin = convert(unit, r.displayMin), displayMax = convert(unit, r.displayMax),
            idealLow = c(r.idealLow), idealHigh = c(r.idealHigh), alertLow = c(r.alertLow), alertHigh = c(r.alertHigh),
        )
    }

    private fun duration(s: Long, long: Boolean): String = when {
        s >= 3600 -> if (long) "%dh %02dm".format(Locale.US, s / 3600, (s % 3600) / 60) else "%dh".format(Locale.US, s / 3600)
        s >= 60 -> if (long) "%dm %02ds".format(Locale.US, s / 60, s % 60) else "%dm".format(Locale.US, s / 60)
        else -> "${s}s"
    }
}

/** A metric ready to show: the insight plus the unit system it should be displayed in. */
data class ShownMetric(val insight: MetricInsight, val imperial: Boolean)

/** Opens the metric explanation sheet. Provided once at the root, next to [LocalPidInfo]. */
val LocalMetricInfo = staticCompositionLocalOf<(ShownMetric) -> Unit> { {} }

private fun tone(level: Level): Color? = when {
    level.isAlert -> AutoPilotColors.Red
    level.isWatch -> AutoPilotColors.Amber
    else -> null
}

/**
 * An analysis box: value coloured by its judgement, a colour-zone bar showing where it sits between
 * low, typical and high, and a one-line verdict. Tap or long-press opens the full explanation.
 */
@Composable
fun InsightTile(insight: MetricInsight, imperial: Boolean, modifier: Modifier = Modifier) {
    val fmt = remember(imperial) { MetricDisplay(imperial) }
    val openMetric = LocalMetricInfo.current
    val haptics = LocalHapticFeedback.current
    val open = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        openMetric(ShownMetric(insight, imperial))
    }
    val valueColor by animateColorAsState(levelValueColor(insight.level), label = "insightValue")
    val range = insight.range?.let { fmt.range(insight.barUnit, it) }
    val barValue = insight.barValue?.let { fmt.convert(insight.barUnit, it) }
    InstrumentCard(modifier = modifier, accent = tone(insight.level), contentPadding = 14.dp, onClick = open, onLongClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                insight.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.size(7.dp).clip(CircleShape).background(levelColor(insight.level)))
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmt.text(insight.unit, insight.value), style = DataMedium.copy(fontSize = 24.sp), color = valueColor, maxLines = 1)
            val unit = fmt.unitLabel(insight.unit)
            if (unit.isNotEmpty() && insight.value != null) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        if (range != null) {
            RangeBar(range, barValue, height = 5.dp, markerColor = levelColor(insight.level).takeIf { insight.level != Level.INFO } ?: AutoPilotColors.Ink)
        } else {
            Spacer(Modifier.height(13.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            com.autopilot.obd.ui.format.UnitText.localize(insight.verdict, imperial),
            style = MaterialTheme.typography.labelSmall,
            color = if (insight.level == Level.INFO || insight.level == Level.UNKNOWN) AutoPilotColors.TextTertiary else levelColor(insight.level),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(insight.basis ?: " ", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 1)
    }
}

/** Body of the metric explanation sheet. */
@Composable
fun MetricInfoContent(shown: ShownMetric, onOpenPid: (Int) -> Unit) {
    val m = shown.insight
    val fmt = remember(shown.imperial) { MetricDisplay(shown.imperial) }
    val unit = fmt.unitLabel(m.unit)
    fun say(text: String) = com.autopilot.obd.ui.format.UnitText.localize(text, shown.imperial)
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp)
            .navigationBarsPadding(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(m.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            VerdictChip(say(m.verdict), m.level)
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmt.text(m.unit, m.value), style = DataDisplay.copy(fontSize = 44.sp), color = levelValueColor(m.level))
            if (unit.isNotEmpty() && m.value != null) {
                Spacer(Modifier.width(6.dp))
                Text(unit, style = MaterialTheme.typography.titleMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(bottom = 8.dp))
            }
        }

        m.range?.let { raw ->
            val range = fmt.range(m.barUnit, raw)
            val tick = fmt.tick(m.barUnit)
            val barUnit = fmt.unitLabel(m.barUnit)
            val barValue = m.barValue?.let { fmt.convert(m.barUnit, it) }
            Spacer(Modifier.height(18.dp))
            SheetCaption(if (range.judged) "Where it sits" else "Reference scale")
            Spacer(Modifier.height(4.dp))
            Text(say(range.condition), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            RangeBar(range, barValue, height = 10.dp, labels = true, format = tick, markerColor = levelColor(m.level).takeIf { m.level != Level.INFO } ?: AutoPilotColors.Ink)
            if (range.judged) {
                Spacer(Modifier.height(10.dp))
                // A limit at the very end of the scale is no limit at all (e.g. "0 s" for a duration).
                val lo = range.idealLow?.takeIf { it > range.displayMin }
                val hi = range.idealHigh?.takeIf { it < range.displayMax }
                val typical = when {
                    range.idealLow != null && range.idealLow == range.idealHigh -> "Typical: ${tick(range.idealLow)} $barUnit"
                    lo != null && hi != null -> "Typical ${tick(lo)}–${tick(hi)} $barUnit"
                    lo != null -> "Typical: ${tick(lo)} $barUnit or more"
                    hi != null -> "Typical: up to ${tick(hi)} $barUnit"
                    else -> "Typical"
                }
                Legend(AutoPilotColors.Green, typical.trim())
                val watch = listOfNotNull(
                    lo?.takeIf { range.alertLow == null || range.alertLow < it }?.let { "low: below ${tick(it)}" },
                    hi?.takeIf { range.alertHigh == null || range.alertHigh > it }?.let { "high: above ${tick(it)}" },
                )
                if (watch.isNotEmpty()) Legend(AutoPilotColors.Amber, ("Worth watching, " + watch.joinToString(" · ") + " $barUnit").trim())
                val alert = listOfNotNull(range.alertLow?.let { "below ${tick(it)}" }, range.alertHigh?.let { "above ${tick(it)}" })
                if (alert.isNotEmpty()) Legend(AutoPilotColors.Red, "Out of range: " + alert.joinToString(" or ") + " $barUnit")
            }
        }

        Spacer(Modifier.height(20.dp))
        SheetCaption("Why it shows this")
        Spacer(Modifier.height(4.dp))
        Text(say(m.why), style = MaterialTheme.typography.bodyMedium)

        if (m.facts.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            m.facts.forEach { (label, value) -> MetricRow(label, say(value)) }
        }

        m.advice?.let { advice ->
            Spacer(Modifier.height(14.dp))
            val color = levelColor(m.level).takeIf { m.level.isAlert || m.level.isWatch } ?: AutoPilotColors.Brand
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(color.soft(0.10f))
                    .padding(14.dp),
            ) {
                Text("What to check", style = MaterialTheme.typography.labelLarge, color = color)
                Spacer(Modifier.height(4.dp))
                Text(say(advice), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(16.dp))
        SheetCaption(m.basis?.let { "How we know · $it" } ?: "How it is worked out")
        Spacer(Modifier.height(4.dp))
        Text(say(m.how), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        m.pid?.let { pid ->
            Spacer(Modifier.height(14.dp))
            AppButton("Live trace and raw data", { onOpenPid(pid) }, kind = ButtonKind.Secondary, compact = true)
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Ranges are generic engineering values for healthy passenger cars, adjusted for engine state and your car's specs where known. They are not manufacturer specifications.",
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
        )
    }
}

@Composable
private fun SheetCaption(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp), color = AutoPilotColors.TextTertiary, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun VerdictChip(text: String, level: Level) {
    val color = levelColor(level)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(color.soft(0.12f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Box(
            Modifier
                .size(width = 12.dp, height = 6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(color),
        )
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Plain-language summary of a section: a headline (all normal / N worth watching / N need
 * attention), one line per problem with its value and verdict, the healthy highlights, and what is
 * still waiting for data. Every line opens that box's explanation.
 */
@Composable
fun SummaryCard(title: String, lead: String, insights: List<MetricInsight>, imperial: Boolean, modifier: Modifier = Modifier) {
    val fmt = remember(imperial) { MetricDisplay(imperial) }
    val openMetric = LocalMetricInfo.current
    val alerts = insights.filter { it.level.isAlert }
    val watch = insights.filter { it.level.isWatch }
    val normal = insights.filter { it.level == Level.NORMAL || it.level == Level.COLD }
    val pending = insights.filter { it.level == Level.UNKNOWN }
    val (headline, color) = when {
        alerts.isNotEmpty() -> "${alerts.size} need${if (alerts.size == 1) "s" else ""} attention" + (if (watch.isNotEmpty()) " · ${watch.size} worth watching" else "") to AutoPilotColors.Red
        watch.isNotEmpty() -> "${watch.size} worth watching, the rest normal" to AutoPilotColors.Amber
        normal.isNotEmpty() -> "Everything measured looks normal" to AutoPilotColors.Green
        else -> "Collecting data" to AutoPilotColors.TextTertiary
    }
    fun valueOf(m: MetricInsight): String {
        val unit = fmt.unitLabel(m.unit)
        return fmt.text(m.unit, m.value) + if (unit.isNotEmpty() && m.value != null) " $unit" else ""
    }
    InstrumentCard(modifier = modifier, accent = color.takeIf { alerts.isNotEmpty() || watch.isNotEmpty() }, contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp), color = AutoPilotColors.TextTertiary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        }
        Spacer(Modifier.height(6.dp))
        Text(headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = if (color == AutoPilotColors.TextTertiary) MaterialTheme.colorScheme.onSurface else color)
        if (lead.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(com.autopilot.obd.ui.format.UnitText.localize(lead, imperial), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val shownNormal = normal.take(if (alerts.size + watch.size >= 3) 2 else 4)
        val lines = alerts + watch + shownNormal
        if (lines.isNotEmpty()) Spacer(Modifier.height(10.dp))
        lines.forEach { m ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { openMetric(ShownMetric(m, imperial)) }
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(levelColor(m.level)))
                Spacer(Modifier.width(8.dp))
                Text(
                    buildString {
                        append(m.title); append(": "); append(valueOf(m))
                        append(" · "); append(com.autopilot.obd.ui.format.UnitText.localize(m.verdict.replaceFirstChar { it.lowercase() }, imperial))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (m.level.isAlert || m.level.isWatch) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (m.level.isAlert || m.level.isWatch) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        val more = normal.size - shownNormal.size
        if (more > 0) Text("+ $more more normal", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(start = 15.dp, top = 2.dp))
        if (pending.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Still collecting: " + pending.joinToString(", ") { it.title.lowercase() } + ".",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
            )
        }
    }
}

