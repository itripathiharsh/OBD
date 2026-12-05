package com.autopilot.obd.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Analogue-style gauge drawn with Canvas.
 *
 * The sweep runs from 135° to 405° (a 270° arc). Ticks are generated at meaningful intervals and
 * the needle is animated so a fast PID like RPM does not jitter. The red zone is drawn from
 * [dangerFrom] when supplied.
 */
@Composable
fun ArcGauge(
    value: Double?,
    min: Double,
    max: Double,
    unit: String,
    label: String,
    modifier: Modifier = Modifier,
    decimals: Int = 0,
    dangerFrom: Double? = null,
    warnFrom: Double? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
    demo: Boolean = false,
    stale: Boolean = false,
    tickCount: Int = 10,
    size: Dp = 200.dp,
) {
    val fraction = if (value == null) 0f else ((value - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
    val animated by animateFloatAsState(targetValue = fraction, animationSpec = tween(420), label = "gauge")

    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val centerColor = MaterialTheme.colorScheme.surface
    val dangerColor = AutoPilotColors.Red
    val warnColor = AutoPilotColors.Amber
    val activeColor = when {
        stale -> AutoPilotColors.Blue
        demo -> AutoPilotColors.Amber
        dangerFrom != null && value != null && value >= dangerFrom -> dangerColor
        warnFrom != null && value != null && value >= warnFrom -> warnColor
        else -> accent
    }

    Box(modifier = modifier.width(size).aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val stroke = size.toPx() * 0.075f
            val radius = (min(this.size.width, this.size.height) / 2f) - stroke
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val startAngle = 135f
            val sweep = 270f

            // Track
            drawArc(
                color = trackColor,
                startAngle = startAngle,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2, radius * 2),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )

            // Warning / danger zones
            warnFrom?.let { wf ->
                val start = ((wf - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
                val end = dangerFrom?.let { ((it - min) / (max - min)).coerceIn(0.0, 1.0).toFloat() } ?: 1f
                drawArc(
                    color = warnColor.copy(alpha = 0.45f),
                    startAngle = startAngle + sweep * start,
                    sweepAngle = sweep * (end - start),
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(width = stroke, cap = StrokeCap.Butt),
                )
            }
            dangerFrom?.let { df ->
                val start = ((df - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
                drawArc(
                    color = dangerColor.copy(alpha = 0.55f),
                    startAngle = startAngle + sweep * start,
                    sweepAngle = sweep * (1f - start),
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(width = stroke, cap = StrokeCap.Butt),
                )
            }

            // Active sweep
            drawArc(
                color = activeColor,
                startAngle = startAngle,
                sweepAngle = sweep * animated,
                useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2, radius * 2),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )

            // Ticks
            val tickStroke = Stroke(width = stroke * 0.11f, cap = StrokeCap.Round)
            for (i in 0..tickCount) {
                val t = i / tickCount.toFloat()
                val angle = (startAngle + sweep * t) * PI.toFloat() / 180f
                val outer = Offset(
                    center.x + (radius - stroke * 0.9f) * cos(angle),
                    center.y + (radius - stroke * 0.9f) * sin(angle),
                )
                val inner = Offset(
                    center.x + (radius - stroke * 1.9f) * cos(angle),
                    center.y + (radius - stroke * 1.9f) * sin(angle),
                )
                drawLine(
                    color = if (t <= animated) activeColor.copy(alpha = 0.7f) else AutoPilotColors.TextTertiary.copy(alpha = 0.55f),
                    start = inner,
                    end = outer,
                    strokeWidth = tickStroke.width,
                    cap = StrokeCap.Round,
                )
            }

            // Needle
            val needleAngle = (startAngle + sweep * animated) * PI.toFloat() / 180f
            val needleEnd = Offset(
                center.x + (radius - stroke * 2.6f) * cos(needleAngle),
                center.y + (radius - stroke * 2.6f) * sin(needleAngle),
            )
            drawLine(
                color = activeColor,
                start = center,
                end = needleEnd,
                strokeWidth = stroke * 0.16f,
                cap = StrokeCap.Round,
            )
            drawCircle(color = activeColor, radius = stroke * 0.28f, center = center)
            drawCircle(color = centerColor, radius = stroke * 0.14f, center = center)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = size * 0.18f)) {
            Text(
                text = if (value == null) "—" else "%.${decimals}f".format(value),
                style = DataDisplay.copy(fontSize = size.value.sp * 0.19f),
                color = if (value == null) AutoPilotColors.TextTertiary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = unit,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(size * 0.10f))
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
            )
        }
    }
}

/**
 * Lightweight line chart. Renders from (timestamp, value) pairs and auto-scales to the data, so it
 * works for voltage (13-15) and RPM (700-6000) with no per-PID configuration.
 */
@Composable
fun Sparkline(
    points: List<Pair<Long, Double>>,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    showFill: Boolean = true,
    minOverride: Double? = null,
    maxOverride: Double? = null,
    height: Dp = 90.dp,
) {
    if (points.size < 2) {
        Box(
            modifier
                .fillMaxWidth()
                .height(height)
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Collecting data…", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        }
        return
    }
    val values = points.map { it.second }
    val dataMin = minOverride ?: values.min()
    val dataMax = maxOverride ?: values.max()
    val span = (dataMax - dataMin).takeIf { it > 0.0001 } ?: 1.0
    val startTime = points.first().first
    val endTime = points.last().first
    val timeSpan = (endTime - startTime).takeIf { it > 0 } ?: 1

    Canvas(modifier.fillMaxWidth().height(height)) {
        val w = size.width
        val h = size.height
        val pad = 4f
        fun xOf(t: Long) = pad + (t - startTime).toFloat() / timeSpan * (w - pad * 2)
        fun yOf(v: Double) = h - pad - ((v - dataMin) / span).toFloat() * (h - pad * 2)

        // Grid
        for (i in 1..2) {
            val y = h * i / 3f
            drawLine(
                color = AutoPilotColors.Border.copy(alpha = 0.5f),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1f,
            )
        }

        val path = Path()
        points.forEachIndexed { index, (t, v) ->
            val x = xOf(t)
            val y = yOf(v)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        if (showFill) {
            val fill = Path().apply {
                addPath(path)
                lineTo(xOf(endTime), h)
                lineTo(xOf(startTime), h)
                close()
            }
            drawPath(
                fill,
                brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.22f), accent.copy(alpha = 0.0f)),
                ),
            )
        }
        drawPath(path, color = accent, style = Stroke(width = 2.2f, cap = StrokeCap.Round))
        drawCircle(color = accent, radius = 3.4f, center = Offset(xOf(endTime), yOf(points.last().second)))
    }
}

/** Bar-based comparison used by readiness and code-count summaries. */
@Composable
fun StatPill(label: String, value: String, accent: Color = MaterialTheme.colorScheme.primary, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = accent, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
