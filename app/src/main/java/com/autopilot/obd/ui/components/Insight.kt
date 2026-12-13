package com.autopilot.obd.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.analysis.Level
import com.autopilot.obd.analysis.PidKnowledge
import com.autopilot.obd.analysis.PidRange
import com.autopilot.obd.analysis.VehicleContext
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.telemetry.pid.PidDefinition
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataMedium
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

// ------------------------------------------------------------------ level colours

/** Colour that represents a judgement. Normal values stay ink so colour always means something. */
fun levelColor(level: Level): Color = when (level) {
    Level.NORMAL -> AutoPilotColors.Green
    Level.LOW_WATCH, Level.HIGH_WATCH -> AutoPilotColors.Amber
    Level.LOW_ALERT, Level.HIGH_ALERT -> AutoPilotColors.Red
    Level.COLD -> AutoPilotColors.Blue
    Level.INFO -> AutoPilotColors.Brand
    Level.UNKNOWN -> AutoPilotColors.TextTertiary
}

@Composable
fun levelValueColor(level: Level): Color = when (level) {
    Level.NORMAL, Level.INFO -> MaterialTheme.colorScheme.onSurface
    Level.UNKNOWN -> AutoPilotColors.TextTertiary
    else -> levelColor(level)
}

// ------------------------------------------------------------------ long-press info

/** Opens the parameter info sheet for a PID. Provided once at the root. */
val LocalPidInfo = staticCompositionLocalOf<(Int) -> Unit> { {} }

/** Returns an opener that also gives a haptic tick, for use as onLongClick. */
@Composable
fun rememberPidInfo(): (Int) -> Unit {
    val open = LocalPidInfo.current
    val haptics = LocalHapticFeedback.current
    return remember(open, haptics) {
        { pid: Int ->
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            open(pid)
        }
    }
}

// ------------------------------------------------------------------ range bar

private data class Zone(val from: Double, val to: Double, val color: Color)

private fun zones(range: PidRange): List<Zone> {
    if (!range.judged) return listOf(Zone(range.displayMin, range.displayMax, AutoPilotColors.Brand.copy(alpha = 0.22f)))
    val out = mutableListOf<Zone>()
    val lo = range.displayMin
    val hi = range.displayMax
    val idealLo = (range.idealLow ?: lo).coerceIn(lo, hi)
    val idealHi = (range.idealHigh ?: hi).coerceIn(lo, hi)
    val alertLo = range.alertLow?.coerceIn(lo, idealLo)
    val alertHi = range.alertHigh?.coerceIn(idealHi, hi)
    if (alertLo != null && alertLo > lo) out += Zone(lo, alertLo, AutoPilotColors.Red)
    if (range.idealLow != null && idealLo > (alertLo ?: lo)) out += Zone(alertLo ?: lo, idealLo, AutoPilotColors.Amber)
    out += Zone(idealLo, maxOf(idealHi, idealLo + (hi - lo) * 0.01), AutoPilotColors.Green)
    if (range.idealHigh != null && (alertHi ?: hi) > idealHi) out += Zone(idealHi, alertHi ?: hi, AutoPilotColors.Amber)
    if (alertHi != null && alertHi < hi) out += Zone(alertHi, hi, AutoPilotColors.Red)
    return out
}

/**
 * Horizontal colour-zone bar: red (outside healthy), amber (watch), green (typical), with a marker
 * at the current value. [labels] adds the ideal limits underneath, in display units.
 */
@Composable
fun RangeBar(
    range: PidRange,
    value: Double?,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp,
    labels: Boolean = false,
    format: (Double) -> String = { "%.0f".format(it) },
    markerColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val span = (range.displayMax - range.displayMin).takeIf { it > 0 } ?: 1.0
    val target = value?.let { ((it - range.displayMin) / span).coerceIn(0.0, 1.0).toFloat() }
    val fraction by animateFloatAsState(target ?: 0f, tween(220), label = "marker")
    val surface = MaterialTheme.colorScheme.surface
    val zoneList = remember(range) { zones(range) }
    Column(modifier) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height + 8.dp),
        ) {
            val barH = height.toPx()
            val top = (size.height - barH) / 2
            val gap = 2.dp.toPx()
            zoneList.forEachIndexed { index, zone ->
                val x0 = ((zone.from - range.displayMin) / span * size.width).toFloat()
                val x1 = ((zone.to - range.displayMin) / span * size.width).toFloat()
                val left = if (index == 0) x0 else x0 + gap / 2
                val right = if (index == zoneList.lastIndex) x1 else x1 - gap / 2
                if (right > left) {
                    drawRoundRect(
                        color = zone.color.copy(alpha = if (zone.color.alpha < 1f) zone.color.alpha else 0.78f),
                        topLeft = Offset(left, top),
                        size = Size(right - left, barH),
                        cornerRadius = CornerRadius(barH / 2, barH / 2),
                    )
                }
            }
            if (target != null) {
                val cx = fraction * size.width
                val r = barH * 0.95f
                drawCircle(surface, radius = r + 2.5.dp.toPx(), center = Offset(cx, size.height / 2))
                drawCircle(markerColor, radius = r, center = Offset(cx, size.height / 2))
                drawCircle(surface, radius = r * 0.42f, center = Offset(cx, size.height / 2))
            }
        }
        if (labels && range.judged) {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .height(18.dp),
            ) {
                val w = maxWidth
                // Ideal limits first; an alert limit is labelled only where it will not collide.
                val minGap = span * 0.14
                val shown = mutableListOf<Double>()
                listOfNotNull(range.idealLow, range.idealHigh, range.alertLow, range.alertHigh)
                    .distinct()
                    .filter { it > range.displayMin && it < range.displayMax }
                    .forEach { c -> if (shown.none { kotlin.math.abs(it - c) < minGap }) shown += c }
                shown.forEach { limit ->
                        val x = w * ((limit - range.displayMin) / span).toFloat()
                        Text(
                            format(limit),
                            style = MaterialTheme.typography.labelSmall,
                            color = AutoPilotColors.TextTertiary,
                            modifier = Modifier.offset(x = (x - 14.dp).coerceIn(0.dp, w - 28.dp)),
                            maxLines = 1,
                        )
                    }
            }
        }
    }
}

// ------------------------------------------------------------------ live tile

/**
 * A live parameter tile: value coloured by its judgement, a compact range bar showing where it sits,
 * and the verdict. Tap or long-press opens the explanation sheet.
 */
@Composable
fun LiveTile(
    definition: PidDefinition,
    reading: SensorReading?,
    context: VehicleContext,
    imperial: Boolean,
    modifier: Modifier = Modifier,
    title: String = definition.shortName,
) {
    val open = rememberPidInfo()
    val value = reading?.value?.takeIf { reading.status.isUsable }
    val level = PidKnowledge.evaluate(definition.pid, value, context)
    val range = PidKnowledge.range(definition.pid, context)
    val shown = value?.let { UnitDisplay.convert(definition, it, imperial).value }
    val unit = UnitDisplay.unitLabel(definition, imperial)
    val accent = when {
        level.isAlert -> AutoPilotColors.Red
        level.isWatch -> AutoPilotColors.Amber
        else -> null
    }
    val valueColor by animateColorAsState(levelValueColor(level), label = "tileValue")
    InstrumentCard(
        modifier = modifier,
        accent = accent,
        contentPadding = 14.dp,
        onClick = { open(definition.pid) },
        onLongClick = { open(definition.pid) },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (reading?.status == DataStatus.STALE) AutoPilotColors.Blue else levelColor(level)),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                shown?.let { "%.${definition.decimals}f".format(it) } ?: "—",
                style = DataMedium.copy(fontSize = 26.sp),
                color = valueColor,
                maxLines = 1,
            )
            Spacer(Modifier.width(4.dp))
            Text(unit, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(bottom = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        if (range != null) {
            RangeBar(range, value, height = 5.dp, markerColor = levelColor(level).takeIf { level != Level.INFO } ?: AutoPilotColors.Ink)
        } else {
            Spacer(Modifier.height(13.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                reading == null -> "Waiting for data"
                reading.status == DataStatus.STALE -> "Stale"
                value == null -> reading.status.label
                range == null || !range.judged -> "Reference value"
                else -> level.label
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (level == Level.INFO || level == Level.UNKNOWN) AutoPilotColors.TextTertiary else levelColor(level),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Lays [items] out two per row inside a lazy list item. */
@Composable
fun <T> TwoColumnGrid(items: List<T>, spacing: Dp = 10.dp, cell: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                row.forEach { cell(it, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ------------------------------------------------------------------ section pager

/**
 * Sections that swipe horizontally, with a pill tab strip that follows the finger.
 * Pages fade and settle slightly as they move, and a light haptic marks each new section.
 */
@Composable
fun SectionPager(
    titles: List<String>,
    modifier: Modifier = Modifier,
    state: PagerState = rememberPagerState { titles.size },
    header: (@Composable () -> Unit)? = null,
    page: @Composable (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val tabs = rememberLazyListState()
    LaunchedEffect(state) {
        snapshotFlow { state.settledPage }.distinctUntilChanged().collect { index ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            tabs.animateScrollToItem((index - 1).coerceAtLeast(0))
        }
    }
    Column(modifier.fillMaxSize()) {
        header?.invoke()
        LazyRow(
            state = tabs,
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
        ) {
            itemsIndexed(titles) { index, title ->
                // Selection blends with the swipe position, so the highlight moves with the finger.
                val distance = abs((state.currentPage + state.currentPageOffsetFraction) - index).coerceAtMost(1f)
                val selected = 1f - distance
                val bg = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surface, AutoPilotColors.Ink, selected)
                val fg = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.background, selected)
                val border = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.outline, AutoPilotColors.Ink, selected)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(bg)
                        .border1(border)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = androidx.compose.material3.ripple(),
                            role = Role.Tab,
                        ) { scope.launch { state.animateScrollToPage(index, animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f)) } }
                        .padding(horizontal = 15.dp, vertical = 8.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
                }
            }
        }
        HorizontalPager(
            state = state,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { index ->
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val offset = abs((state.currentPage - index) + state.currentPageOffsetFraction).coerceIn(0f, 1f)
                        alpha = 1f - offset * 0.35f
                        val s = 1f - offset * 0.04f
                        scaleX = s
                        scaleY = s
                    },
            ) {
                page(index)
            }
        }
    }
}

private fun Modifier.border1(color: Color) = this.border(1.dp, color, RoundedCornerShape(50))

/** Value + caption block used in analysis panels. */
@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    caption: String? = null,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onLongClick: (() -> Unit)? = null,
) {
    InstrumentCard(modifier = modifier, contentPadding = 14.dp, onLongClick = onLongClick, onClick = onLongClick) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = DataMedium.copy(fontSize = 24.sp), color = color, maxLines = 1)
            if (!unit.isNullOrBlank()) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        if (caption != null) {
            Spacer(Modifier.height(4.dp))
            Text(caption, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 2)
        }
    }
}

/** Centred bar for signed values such as fuel trim: green inside ±[ok], amber to ±[alert], red beyond. */
@Composable
fun CentredBar(value: Double?, ok: Double, alert: Double, limit: Double, modifier: Modifier = Modifier) {
    val range = PidRange(-limit, limit, -ok, ok, -alert, alert, condition = "")
    RangeBar(range, value?.coerceIn(-limit, limit), modifier, height = 6.dp, labels = false,
        markerColor = when {
            value == null -> AutoPilotColors.TextTertiary
            abs(value) > alert -> AutoPilotColors.Red
            abs(value) > ok -> AutoPilotColors.Amber
            else -> AutoPilotColors.Green
        })
}

/** Display-unit formatter for a PID's range labels. */
fun rangeLabelFormatter(definition: PidDefinition?, imperial: Boolean): (Double) -> String = { v ->
    val shown = if (definition != null) UnitDisplay.convert(definition, v, imperial).value else v
    val decimals = when {
        definition == null -> 0
        definition.decimals >= 2 -> 2
        abs(shown) < 20 && shown % 1.0 != 0.0 -> 1
        else -> 0
    }
    "%.${decimals}f".format(shown)
}

fun definitionOf(pid: Int): PidDefinition? = PidRegistry.find(pid)
