package com.autopilot.obd.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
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

private val CardShape = RoundedCornerShape(18.dp)

/** Soft tint of an accent colour, used for badge and tile backgrounds. */
fun Color.soft(alpha: Float = 0.12f): Color = copy(alpha = alpha)

/**
 * The shared surface: a white card with a hairline border and a very soft shadow.
 *
 * [accent] tints the border for cards that carry a status. [onClick] makes the whole card tappable.
 */
@Composable
fun InstrumentCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: Dp = 16.dp,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val borderColor = accent?.copy(alpha = 0.35f) ?: MaterialTheme.colorScheme.outline
    val interactive = onClick != null || onLongClick != null
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.975f else 1f,
        androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 700f),
        label = "press",
    )
    val base = modifier
        .graphicsLayer { if (interactive) { scaleX = scale; scaleY = scale } }
        .shadow(
            elevation = if (AutoPilotColors.isDark) 0.dp else 2.dp,
            shape = CardShape,
            ambientColor = Color(0x120F172A),
            spotColor = Color(0x120F172A),
        )
        .clip(CardShape)
        .background(MaterialTheme.colorScheme.surface)
        .border(1.dp, borderColor, CardShape)
    val clickable = if (interactive) {
        base.combinedClickable(
            interactionSource = source,
            indication = androidx.compose.material3.ripple(),
            role = Role.Button,
            onClick = onClick ?: onLongClick!!,
            onLongClick = onLongClick,
        )
    } else {
        base
    }
    Column(modifier = clickable.padding(contentPadding), content = content)
}

/** Large screen title with optional subtitle, back button and trailing actions. */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Back, contentDescription = "Back", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                com.autopilot.obd.ui.i18n.tr(title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    com.autopilot.obd.ui.i18n.tr(subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun SectionHeading(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = com.autopilot.obd.ui.i18n.tr(text),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        trailing?.invoke()
    }
}

/** Soft tinted pill with a status dot, e.g. "Live", "Demo", "Stale". */
@Composable
fun StatusBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    pulsing: Boolean = false,
) {
    val alpha = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "badge")
        val animated by transition.animateFloat(
            initialValue = 0.35f,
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
            .clip(RoundedCornerShape(50))
            .background(if (filled) color.soft(0.12f) else Color.Transparent)
            .then(if (filled) Modifier else Modifier.border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(50)))
            .padding(horizontal = 10.dp, vertical = 4.dp),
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
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun DataSourceBadge(source: DataSource, modifier: Modifier = Modifier) {
    when (source) {
        DataSource.DEMO -> StatusBadge("Demo data", AutoPilotColors.Amber, modifier, pulsing = true)
        DataSource.LIVE -> StatusBadge("Live", AutoPilotColors.Green, modifier)
        DataSource.ESTIMATED -> StatusBadge("Estimated", AutoPilotColors.Blue, modifier)
        DataSource.CACHED -> StatusBadge("Cached", AutoPilotColors.TextTertiary, modifier)
    }
}

@Composable
fun StatusDot(connected: Boolean, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    val color = if (connected) AutoPilotColors.Green else AutoPilotColors.BorderStrong
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(color),
    )
}

/** Rounded-square tile holding an icon, tinted by [tint]. */
@Composable
fun IconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 40.dp,
) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(tint.soft(0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(size * 0.5f), tint = tint)
    }
}

enum class ButtonKind { Primary, Secondary, Ghost, Danger, OnBrand, OnBrandSoft }

/** The app's one button. Full-height 48dp touch target, rounded, with an optional leading icon. */
@Composable
fun AppButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val (container, content, border) = when (kind) {
        ButtonKind.Primary -> Triple(scheme.primary, scheme.onPrimary, null)
        ButtonKind.Secondary -> Triple(scheme.surface, scheme.onSurface, scheme.outline)
        ButtonKind.Ghost -> Triple(Color.Transparent, scheme.primary, null)
        ButtonKind.Danger -> Triple(AutoPilotColors.Red, Color.White, null)
        ButtonKind.OnBrand -> Triple(Color.White, AutoPilotColors.Brand, null)
        ButtonKind.OnBrandSoft -> Triple(Color.White.copy(alpha = 0.18f), Color.White, null)
    }
    val alpha = if (enabled) 1f else 0.45f
    Row(
        modifier
            .heightIn(min = if (compact) 38.dp else 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(container.copy(alpha = container.alpha * alpha))
            .then(if (border != null) Modifier.border(BorderStroke(1.dp, border), RoundedCornerShape(14.dp)) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(PaddingValues(horizontal = if (compact) 14.dp else 20.dp, vertical = 10.dp)),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, Modifier.size(18.dp), tint = content.copy(alpha = alpha))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            com.autopilot.obd.ui.i18n.tr(label),
            style = MaterialTheme.typography.labelLarge,
            color = content.copy(alpha = alpha),
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * A numeric sensor tile with a thin progress bar.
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
    val definition = reading?.let { com.autopilot.obd.telemetry.pid.PidRegistry.find(it.pid) }
    val shown = if (value != null && definition != null) com.autopilot.obd.ui.format.UnitDisplay.convert(definition, value, com.autopilot.obd.ui.format.LocalImperial.current) else null
    val unit = unitOverride ?: shown?.unit ?: reading?.unit ?: ""
    val warnActive = value != null && ((warnAbove != null && value >= warnAbove) || (warnBelow != null && value <= warnBelow))
    val accent = when {
        status == DataStatus.UNSUPPORTED -> MaterialTheme.colorScheme.outline
        warnActive -> AutoPilotColors.Amber
        status == DataStatus.STALE -> AutoPilotColors.Blue
        status == DataStatus.ERROR -> AutoPilotColors.Red
        else -> MaterialTheme.colorScheme.primary
    }

    InstrumentCard(modifier = modifier, accent = if (warnActive) AutoPilotColors.Amber else null, onClick = onClick, contentPadding = 14.dp) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val tag = when {
                !showSource || reading == null -> ""
                status == DataStatus.UNSUPPORTED -> "N/A"
                status == DataStatus.STALE -> "Stale"
                reading.source == DataSource.DEMO -> "Demo"
                else -> ""
            }
            if (tag.isNotEmpty()) {
                Text(tag, style = MaterialTheme.typography.labelSmall, color = if (status == DataStatus.UNSUPPORTED) AutoPilotColors.TextTertiary else accent)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = when {
                    reading == null || status == DataStatus.UNSUPPORTED || value == null -> "—"
                    else -> "%.${reading.decimals}f".format(shown?.value ?: value)
                },
                style = DataMedium.copy(fontSize = 28.sp),
                color = if (value == null) AutoPilotColors.TextTertiary else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = unit,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        val fraction = if (value == null) 0f else ((value - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
        val animated by animateFloatAsState(fraction, tween(320), label = "bar")
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(animated)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent),
            )
        }
        if (status == DataStatus.UNSUPPORTED) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Not supported by this vehicle",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
            )
        } else if (shortName.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(shortName, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        }
    }
}

/** Compact label/value row used inside detail panels. */
@Composable
fun MetricRow(label: String, value: String, unit: String? = null, modifier: Modifier = Modifier, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(12.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = DataSmall.copy(fontSize = 15.sp), color = valueColor, textAlign = TextAlign.End)
            if (!unit.isNullOrBlank()) {
                Spacer(Modifier.width(3.dp))
                Text(unit, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
        }
    }
}

/** Empty / error / informational panel with a consistent look. */
@Composable
fun StatePanel(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    icon: ImageVector = AppIcons.Info,
    action: (@Composable () -> Unit)? = null,
) {
    InstrumentCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            IconTile(icon, tint = accent)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(com.autopilot.obd.ui.i18n.tr(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Text(com.autopilot.obd.ui.i18n.tr(message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (action != null) {
                    Spacer(Modifier.height(14.dp))
                    action()
                }
            }
        }
    }
}

/** Thin horizontal rule with optional label. */
@Composable
fun Divider(label: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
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
                label,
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

/** Soft gradient wash used behind hero areas. */
@Composable
fun HeroBackground(modifier: Modifier = Modifier, accent: Color = MaterialTheme.colorScheme.primary) {
    Box(
        modifier.background(
            Brush.verticalGradient(
                listOf(
                    accent.copy(alpha = 0.10f),
                    MaterialTheme.colorScheme.background,
                ),
            ),
        ),
    )
}

/** Big data number with a unit and caption. */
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
        Text(caption, style = MaterialTheme.typography.labelMedium, color = captionColor)
    }
}

/** Pill used for filters and toggles. */
@Composable
fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val bg by animateColorAsState(if (selected) accent else MaterialTheme.colorScheme.surface, label = "chipBg")
    val fg by animateColorAsState(if (selected) (if (AutoPilotColors.isDark) Color(0xFF050814) else Color.White) else MaterialTheme.colorScheme.onSurfaceVariant, label = "chipFg")
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (selected) accent else MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Equal-width segmented switch, used for tabs inside a screen. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A single stat: big number over a caption, used in summary rows. */
@Composable
fun StatBlock(label: String, value: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier, horizontalAlignment = Alignment.Start) {
        Text(value, style = DataMedium.copy(fontSize = 26.sp), color = color)
        Text(com.autopilot.obd.ui.i18n.tr(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
