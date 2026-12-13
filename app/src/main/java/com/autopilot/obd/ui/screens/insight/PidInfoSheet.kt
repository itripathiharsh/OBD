package com.autopilot.obd.ui.screens.insight

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.analysis.Level
import com.autopilot.obd.analysis.PidKnowledge
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.LocalMetricInfo
import com.autopilot.obd.ui.components.LocalPidInfo
import com.autopilot.obd.ui.components.MetricInfoContent
import com.autopilot.obd.ui.components.ShownMetric
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.RangeBar
import com.autopilot.obd.ui.components.Sparkline
import com.autopilot.obd.ui.components.levelColor
import com.autopilot.obd.ui.components.levelValueColor
import com.autopilot.obd.ui.components.rangeLabelFormatter
import com.autopilot.obd.ui.components.soft
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay

/** A saved recording: sheets opened from it must explain its values, not the live ones. */
class RecordedData(val snapshot: com.autopilot.obd.analysis.AnalysisSnapshot, val series: Map<Int, List<Pair<Long, Double>>>)

/** Provides the long-press opener to everything below it and shows the sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PidInfoHost(vm: AutoPilotViewModel, recorded: RecordedData? = null, content: @Composable () -> Unit) {
    var openPid by rememberSaveable { mutableStateOf<Int?>(null) }
    var openMetric by remember { mutableStateOf<ShownMetric?>(null) }
    val opener = remember { { pid: Int -> openMetric = null; openPid = pid } }
    val metricOpener = remember { { m: ShownMetric -> openMetric = m } }
    val settings by vm.settings.collectAsState()
    CompositionLocalProvider(
        LocalPidInfo provides opener, LocalMetricInfo provides metricOpener,
        com.autopilot.obd.ui.format.LocalImperial provides UnitDisplay.isImperial(settings.unitSystem),
    ) {
        content()
        val metric = openMetric
        if (metric != null) {
            ModalBottomSheet(
                onDismissRequest = { openMetric = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            ) {
                MetricInfoContent(metric, onOpenPid = opener)
            }
        }
        val pid = openPid
        if (pid != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
            ModalBottomSheet(
                onDismissRequest = { openPid = null },
                sheetState = sheetState,
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            ) {
                PidInfoContent(vm, pid, recorded)
            }
        }
    }
}

@Composable
private fun PidInfoContent(vm: AutoPilotViewModel, pid: Int, recorded: RecordedData?) {
    val definition = PidRegistry.find(pid) ?: return
    val readings by vm.readings.collectAsState()
    val liveAnalysis by vm.analysis.collectAsState()
    val analysis = recorded?.snapshot ?: liveAnalysis
    val settings by vm.settings.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val reading = if (recorded == null) readings[pid] else null
    val ctx = analysis.context
    val value = if (recorded != null) recorded.series[pid]?.lastOrNull()?.second else reading?.value?.takeIf { reading.status.isUsable }
    fun say(text: String) = com.autopilot.obd.ui.format.UnitText.localize(text, imperial)
    val insight = PidKnowledge.insight(pid, value, ctx)
    val stats = analysis.stats[pid]
    val unit = UnitDisplay.unitLabel(definition, imperial)
    val fmt = rangeLabelFormatter(definition, imperial)
    fun show(v: Double?) = v?.let { "%.${definition.decimals}f".format(UnitDisplay.convert(definition, it, imperial).value) } ?: "—"

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp)
            .navigationBarsPadding(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(definition.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "PID ${definition.hex} · ${definition.category.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = AutoPilotColors.TextTertiary,
                )
            }
            LevelChip(insight.level, reading?.status)
        }
        Spacer(Modifier.height(18.dp))

        Row(verticalAlignment = Alignment.Bottom) {
            Text(show(value), style = DataDisplay.copy(fontSize = 44.sp), color = levelValueColor(insight.level))
            Spacer(Modifier.width(6.dp))
            Text(unit, style = MaterialTheme.typography.titleMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(bottom = 8.dp))
        }
        Text(if (recorded != null) "Last value in this recording · ${ctx.label}" else ctx.label, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)

        val range = insight.range
        if (range != null) {
            Spacer(Modifier.height(18.dp))
            SheetLabel(if (range.judged) "Typical range for this vehicle now" else "Reference")
            Spacer(Modifier.height(4.dp))
            Text(say(range.condition), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            RangeBar(range, value, height = 10.dp, labels = true, format = fmt, markerColor = levelColor(insight.level).takeIf { insight.level != Level.INFO } ?: AutoPilotColors.Ink)
            if (range.judged) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Legend(AutoPilotColors.Green, "Typical ${range.idealLow?.let(fmt) ?: "…"}–${range.idealHigh?.let(fmt) ?: "…"} $unit")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Legend(AutoPilotColors.Amber, "Watch")
                    if (range.alertLow != null || range.alertHigh != null) {
                        val parts = listOfNotNull(range.alertLow?.let { "below ${fmt(it)}" }, range.alertHigh?.let { "above ${fmt(it)}" })
                        Legend(AutoPilotColors.Red, "Out of range: ${parts.joinToString(" or ")}")
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        SheetLabel("Why it reads this")
        Spacer(Modifier.height(4.dp))
        Text(say(insight.explanation), style = MaterialTheme.typography.bodyMedium)

        if (insight.advice != null) {
            Spacer(Modifier.height(14.dp))
            val tone = levelColor(insight.level)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(tone.soft(0.10f))
                    .padding(14.dp),
            ) {
                Text("What to check", style = MaterialTheme.typography.labelLarge, color = tone)
                Spacer(Modifier.height(4.dp))
                Text(say(insight.advice), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(20.dp))
        SheetLabel(if (recorded != null) "Whole recording" else "Last minutes")
        Spacer(Modifier.height(8.dp))
        val series = remember(reading?.timestampMs, recorded, imperial) {
            val all = recorded?.series?.get(pid).orEmpty().ifEmpty { if (recorded == null) vm.telemetryBuffer.series(pid) else emptyList() }
            val cutoff = if (recorded != null) 0L else (all.lastOrNull()?.first ?: 0) - 180_000
            com.autopilot.obd.ui.format.ChartSeries.downsample(all.filter { it.first >= cutoff }).map { it.first to UnitDisplay.convert(definition, it.second, imperial).value }
        }
        Sparkline(series, accent = levelColor(insight.level).takeIf { insight.level != Level.INFO && insight.level != Level.UNKNOWN } ?: AutoPilotColors.Brand, height = 96.dp)

        if (stats != null && stats.count > 0) {
            Spacer(Modifier.height(16.dp))
            SheetLabel(if (recorded != null) "This recording" else "This session")
            MetricRow("Minimum", show(stats.min), unit)
            MetricRow("Average", show(stats.mean), unit)
            MetricRow("Maximum", show(stats.max), unit)
            stats.stdDev?.let { sd ->
                val sdShown = if (definition.toImperial != null && imperial) {
                    (UnitDisplay.convert(definition, (stats.mean ?: 0.0) + sd, true).value - UnitDisplay.convert(definition, stats.mean ?: 0.0, true).value)
                } else {
                    sd
                }
                MetricRow("Variation (±1σ)", "%.${definition.decimals.coerceAtLeast(1)}f".format(sdShown), unit)
            }
            MetricRow("Samples", "${stats.count}", stats.rateHz?.let { "· %.1f per second".format(it) })
        }

        Spacer(Modifier.height(16.dp))
        SheetLabel("What it measures")
        Spacer(Modifier.height(4.dp))
        Text(definition.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        definition.note?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
        }

        Spacer(Modifier.height(16.dp))
        SheetLabel("Technical")
        MetricRow("Request", "01 ${definition.hex}")
        MetricRow("Formula", definition.formula)
        if (recorded == null) MetricRow("Last response", reading?.raw?.takeIf { it.isNotBlank() } ?: "—")
        MetricRow("Source", if (recorded != null) "Recording" else reading?.source?.label ?: "—")
        Spacer(Modifier.height(14.dp))
        Text(
            "Ranges are generic engineering values for healthy passenger vehicles of this fuel type and engine state, " +
                "worked out on the phone from the live data. They are not manufacturer specifications.",
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
        )
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp), color = AutoPilotColors.TextTertiary, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun LevelChip(level: Level, status: DataStatus?) {
    val (label, color) = when {
        status == DataStatus.STALE -> "Stale" to AutoPilotColors.Blue
        status == DataStatus.UNSUPPORTED -> "Not supported" to AutoPilotColors.TextTertiary
        else -> level.label to levelColor(level)
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(color.soft(0.12f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(RoundedCornerShape(50))
                .background(color),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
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
