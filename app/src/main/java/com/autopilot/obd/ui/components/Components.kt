package com.autopilot.obd.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay
import com.autopilot.obd.ui.theme.DataMedium
import com.autopilot.obd.ui.theme.DataSmall

/** Shared surface card with a subtle border, used by every panel in the app. */
@Composable
fun InstrumentCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val border = accent?.copy(alpha = 0.45f) ?: MaterialTheme.colorScheme.outline
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, border, RoundedCornerShape(16.dp))
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun SectionHeading(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 1.2.sp,
        )
        trailing?.invoke()
    }
}

/** Status dot + label, e.g. "LIVE", "DEMO", "STALE". */
@Composable
fun StatusBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    pulsing: Boolean = false,
) {
    val alpha = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "badge")
        val animated by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
            label = "badgeAlpha",
        )
        animated
    } else {
        1f
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (filled) color.copy(alpha = 0.16f) else Color.Transparent)
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = alpha)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
fun DataSourceBadge(source: DataSource, modifier: Modifier = Modifier) {
    when (source) {
        DataSource.DEMO -> StatusBadge("DEMO", AutoPilotColors.Amber, modifier, filled = true, pulsing = true)
        DataSource.LIVE -> StatusBadge("LIVE", AutoPilotColors.Green, modifier, filled = true)
        DataSource.ESTIMATED -> StatusBadge("ESTIMATED", AutoPilotColors.Blue, modifier)
        DataSource.CACHED -> StatusBadge("CACHED", AutoPilotColors.TextTertiary, modifier)
    }
}

@Composable
fun StatusDot(connected: Boolean, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    val color = if (connected) AutoPilotColors.Green else AutoPilotColors.TextTertiary
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(color),
    )
}

/**
 * A generic numeric sensor card with a thin progress bar.
 *
 * Unsupported values render as "Not supported" rather than 0, per the project's data-integrity rule.
 */
@Composable
fun SensorCard(
    title: String,
    shortName: String,
    reading: SensorReading?,
    modifier: Modifier = Modifier,
    min: Double = 0.0,
    max: Double = 100.0,
    warnAbove: Double? = null,
    warnBelow: Double? = null,
    unitOverride: String? = null,
    showSource: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val value = reading?.value
    val status = reading?.status
    val unit = unitOverride ?: reading?.unit ?: ""
    val warnActive = value != null && ((warnAbove != null && value >= warnAbove) || (warnBelow != null && value <= warnBelow))
    val accent = when {
        status == DataStatus.UNSUPPORTED -> MaterialTheme.colorScheme.outline
        warnActive -> AutoPilotColors.Amber
        status == DataStatus.STALE -> AutoPilotColors.Blue
        status == DataStatus.ERROR -> AutoPilotColors.Red
        reading?.source == DataSource.DEMO -> AutoPilotColors.Amber
        else -> MaterialTheme.colorScheme.primary
    }

    InstrumentCard(modifier = modifier, accent = if (warnActive) AutoPilotColors.Amber else null) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = shortName,
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                    maxLines = 1,
                )
            }
            if (showSource && reading != null) {
                Text(
                    text = when {
                        status == DataStatus.UNSUPPORTED -> "N/A"
                        status == DataStatus.STALE -> "OLD"
                        reading.source == DataSource.DEMO -> "DEMO"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = when {
                    reading == null -> "—"
                    status == DataStatus.UNSUPPORTED -> "—"
                    value == null -> "—"
                    else -> "%.${reading.decimals}f".format(value)
                },
                style = DataMedium.copy(fontSize = 26.sp),
                color = if (value == null) AutoPilotColors.TextTertiary else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = unit,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        val fraction = if (value == null) 0f else ((value - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
        val animated by animateFloatAsState(fraction, tween(320), label = "bar")
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(animated)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent),
            )
        }
        if (status == DataStatus.UNSUPPORTED) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Not supported by this vehicle",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
            )
        }
    }
}

/** Compact metric row used inside detail panels. */
@Composable
fun MetricRow(label: String, value: String, unit: String? = null, modifier: Modifier = Modifier, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = DataSmall.copy(fontSize = 15.sp), color = valueColor, textAlign = TextAlign.End)
            if (unit != null) {
                Spacer(Modifier.width(3.dp))
                Text(unit, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
        }
    }
}

/** Empty / error / loading placeholder with a consistent look. */
@Composable
fun StatePanel(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    action: (@Composable () -> Unit)? = null,
) {
    InstrumentCard(modifier.fillMaxWidth(), accent = accent) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            action()
        }
    }
}

/** Thin horizontal rule with optional label. */
@Composable
fun Divider(label: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline),
        )
        if (label != null) {
            Text(
                label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Box(
                Modifier
                    .weight(1f)
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outline),
            )
        }
    }
}

/** Gradient hero background used on the home screen. */
@Composable
fun HeroBackground(modifier: Modifier = Modifier, accent: Color = MaterialTheme.colorScheme.primary) {
    Box(
        modifier.background(
            Brush.verticalGradient(
                listOf(
                    accent.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.background,
                ),
            ),
        ),
    )
}

/** Big data number with a unit and caption, used by gauges. */
@Composable
fun BigValue(
    value: String,
    unit: String,
    caption: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    captionColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = DataDisplay, color = color)
            Spacer(Modifier.width(4.dp))
            Text(unit, style = MaterialTheme.typography.labelMedium, color = captionColor, modifier = Modifier.padding(bottom = 6.dp))
        }
        Text(caption.uppercase(), style = MaterialTheme.typography.labelSmall, color = captionColor)
    }
}

/** Small pill used for filters and toggles. */
@Composable
fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val bg by animateColorAsState(if (selected) accent.copy(alpha = 0.18f) else Color.Transparent, label = "chipBg")
    val fg by animateColorAsState(if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant, label = "chipFg")
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .background(bg)
            .border(1.dp, if (selected) accent.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}
