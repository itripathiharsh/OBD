package com.autopilot.obd.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.analysis.Verdict
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One value on a chart. [color] overrides the line colour for this point's dot (for example by trip kind). */
data class ChartPoint(val label: String, val value: Double, val color: Color? = null)

fun verdictColor(v: Verdict): Color = when (v) {
    Verdict.BETTER -> AutoPilotColors.Green
    Verdict.WORSE -> AutoPilotColors.Red
    Verdict.USUAL -> AutoPilotColors.Brand
    Verdict.NEUTRAL -> AutoPilotColors.Blue
}

/** Small rounded label such as "9% better", coloured by verdict. */
@Composable
fun DeltaChip(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = if (AutoPilotColors.isDark) 0.22f else 0.12f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Coloured dot with a label, for chart legends. */
@Composable
fun LegendDot(label: String, color: Color, modifier: Modifier = Modifier, dashed: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (dashed) {
            Canvas(Modifier.size(width = 14.dp, height = 8.dp)) {
                drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f)))
            }
        } else {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        }
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextSecondary)
    }
}

// ------------------------------------------------------------------------------------------------ geometry

/** Monotone cubic (Fritsch-Carlson) through the points: smooth, and never overshoots a real value. */
private fun smoothPath(xs: FloatArray, ys: FloatArray): Path {
    val path = Path()
    val n = xs.size
    if (n == 0) return path
    path.moveTo(xs[0], ys[0])
    if (n == 1) return path
    val d = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / max(xs[it + 1] - xs[it], 0.001f) }
    val m = FloatArray(n)
    m[0] = d[0]; m[n - 1] = d[n - 2]
    for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
    for (i in 0 until n - 1) {
        if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
        val a = m[i] / d[i]; val b = m[i + 1] / d[i]
        val s = a * a + b * b
        if (s > 9f) { val t = 3f / sqrt(s); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i] }
    }
    for (i in 0 until n - 1) {
        val h = xs[i + 1] - xs[i]
        path.cubicTo(xs[i] + h / 3, ys[i] + m[i] * h / 3, xs[i + 1] - h / 3, ys[i + 1] - m[i + 1] * h / 3, xs[i + 1], ys[i + 1])
    }
    return path
}

/** Three tidy axis values covering [lo]..[hi]. */
private fun niceTicks(lo: Double, hi: Double): List<Double> {
    val span = hi - lo
    if (span <= 0) return listOf(lo)
    val raw = span / 3.5
    val mag = Math.pow(10.0, Math.floor(Math.log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * mag }.first { it >= raw }
    val first = Math.ceil(lo / step) * step
    return generateSequence(first) { it + step }.takeWhile { it <= hi + step * 1e-6 }.toList()
}

private fun DrawScope.tooltip(tm: TextMeasurer, anchor: Offset, title: String, body: String, area: Rect) {
    val ink = if (AutoPilotColors.isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
    val onInk = if (AutoPilotColors.isDark) Color(0xFF0F172A) else Color.White
    val t1 = tm.measure(title, TextStyle(fontSize = 11.sp, color = onInk.copy(alpha = 0.7f)))
    val t2 = tm.measure(body, TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = onInk))
    val padH = 10.dp.toPx(); val padV = 7.dp.toPx()
    val w = max(t1.size.width, t2.size.width) + padH * 2
    val h = t1.size.height + t2.size.height + padV * 2
    var left = anchor.x - w / 2
    left = left.coerceIn(area.left, area.right - w)
    var top = anchor.y - h - 12.dp.toPx()
    if (top < 0f) top = anchor.y + 12.dp.toPx()
    drawRoundRect(Color.Black.copy(alpha = 0.12f), Offset(left, top + 2.dp.toPx()), Size(w, h), CornerRadius(10.dp.toPx()))
    drawRoundRect(ink, Offset(left, top), Size(w, h), CornerRadius(10.dp.toPx()))
    drawText(t1, topLeft = Offset(left + padH, top + padV))
    drawText(t2, topLeft = Offset(left + padH, top + padV + t1.size.height))
}

/** Small label on a reference line, with a background so it stays readable over bars and lines. */
private fun DrawScope.pill(tm: TextMeasurer, text: String, leftMid: Offset, color: Color) {
    val t = tm.measure(text, TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = color))
    val ph = 6.dp.toPx(); val pv = 2.dp.toPx()
    val w = t.size.width + ph * 2; val h = t.size.height + pv * 2
    val top = leftMid.y - h / 2
    val bg = if (AutoPilotColors.isDark) Color(0xFF111827) else Color.White
    drawRoundRect(bg, Offset(leftMid.x, top), Size(w, h), CornerRadius(h / 2))
    drawRoundRect(color.copy(alpha = 0.45f), Offset(leftMid.x, top), Size(w, h), CornerRadius(h / 2), style = Stroke(1.dp.toPx()))
    drawText(t, topLeft = Offset(leftMid.x + ph, top + pv))
}

// ------------------------------------------------------------------------------------------------ trend line

/**
 * Line chart of one figure over trips. The shaded band and dashed line show what is usual for this car;
 * the newest point glows. Touch or drag to read any point; [onSelect] gets the index (null when cleared).
 */
@Composable
fun TrendChart(
    points: List<ChartPoint>,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    accent: Color = AutoPilotColors.Brand,
    usual: Double? = null,
    low: Double? = null,
    high: Double? = null,
    height: Dp = 190.dp,
    onSelect: ((Int?) -> Unit)? = null,
) {
    if (points.isEmpty()) return
    val tm = rememberTextMeasurer()
    val reveal = remember(points) { Animatable(0f) }
    LaunchedEffect(points) { reveal.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "pulseT",
    )
    var selected by remember(points) { mutableStateOf<Int?>(null) }
    val grid = AutoPilotColors.Border
    val labelColor = AutoPilotColors.TextTertiary
    val surface = MaterialTheme.colorScheme.surface

    val values = points.map { it.value }
    val extra = listOfNotNull(usual, low, high)
    var lo = (values + extra).min()
    var hi = (values + extra).max()
    if (hi - lo < 1e-9) { lo -= 1; hi += 1 }
    val pad = (hi - lo) * 0.14
    lo -= pad; hi += pad
    val ticks = niceTicks(lo, hi)

    fun indexAt(x: Float, width: Float, left: Float, right: Float): Int {
        if (points.size == 1) return 0
        val f = ((x - left) / (width - left - right)).coerceIn(0f, 1f)
        return (f * (points.size - 1) + 0.5f).toInt().coerceIn(0, points.size - 1)
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(points) {
                val leftPad = 44.dp.toPx(); val rightPad = 14.dp.toPx()
                detectTapGestures { o ->
                    val i = indexAt(o.x, size.width.toFloat(), leftPad, rightPad)
                    selected = if (selected == i) null else i
                    onSelect?.invoke(selected)
                }
            }
            .pointerInput(points) {
                val leftPad = 44.dp.toPx(); val rightPad = 14.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { o -> selected = indexAt(o.x, size.width.toFloat(), leftPad, rightPad); onSelect?.invoke(selected) },
                    onHorizontalDrag = { change, _ -> selected = indexAt(change.position.x, size.width.toFloat(), leftPad, rightPad); onSelect?.invoke(selected) },
                )
            },
    ) {
        val left = 44.dp.toPx(); val right = 14.dp.toPx()
        val top = 14.dp.toPx(); val bottom = 24.dp.toPx()
        val w = size.width - left - right
        val h = size.height - top - bottom
        fun x(i: Int) = left + if (points.size == 1) w / 2 else w * i / (points.size - 1)
        fun y(v: Double) = top + (h * (1 - (v - lo) / (hi - lo))).toFloat()
        val area = Rect(0f, 0f, size.width, size.height)

        // Grid and axis values
        val axisStyle = TextStyle(fontSize = 10.sp, color = labelColor)
        val usualY = usual?.let { y(it) }
        ticks.forEach { t ->
            val yy = y(t)
            drawLine(grid.copy(alpha = 0.6f), Offset(left, yy), Offset(left + w, yy), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 6f)))
            // The "usual" label takes the gutter where it sits.
            if (usualY != null && abs(usualY - yy) < 12.dp.toPx()) return@forEach
            val tl = tm.measure(format(t), axisStyle)
            drawText(tl, topLeft = Offset(left - tl.size.width - 8.dp.toPx(), yy - tl.size.height / 2))
        }

        // Usual band and line
        if (low != null && high != null) {
            val y1 = y(high); val y2 = y(low)
            drawRect(
                Brush.verticalGradient(listOf(accent.copy(alpha = 0.13f), accent.copy(alpha = 0.06f)), y1, y2),
                Offset(left, y1), Size(w, max(y2 - y1, 1.5f)),
            )
        }
        usual?.let { u ->
            val yy = y(u)
            drawLine(accent.copy(alpha = 0.7f), Offset(left, yy), Offset(left + w, yy), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f)))
            val probe = tm.measure("usual", TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold))
            pill(tm, "usual", Offset((left - probe.size.width - 12.dp.toPx() - 2.dp.toPx()).coerceAtLeast(0f), yy), accent)
        }

        // X labels: first and last
        val xStyle = TextStyle(fontSize = 10.sp, color = labelColor)
        val first = tm.measure(points.first().label, xStyle)
        drawText(first, topLeft = Offset(left, size.height - first.size.height))
        if (points.size > 1) {
            val last = tm.measure(points.last().label, xStyle)
            drawText(last, topLeft = Offset(left + w - last.size.width, size.height - last.size.height))
        }

        val xs = FloatArray(points.size) { x(it) }
        val ys = FloatArray(points.size) { y(points[it].value) }
        val line = smoothPath(xs, ys)
        val revealX = left + w * reveal.value + 2f
        clipRect(right = revealX) {
            if (points.size > 1) {
                val fill = Path().apply {
                    addPath(line)
                    lineTo(xs.last(), top + h)
                    lineTo(xs.first(), top + h)
                    close()
                }
                drawPath(fill, Brush.verticalGradient(listOf(accent.copy(alpha = 0.26f), accent.copy(alpha = 0.0f)), top, top + h))
                val lastColor = points.last().color
                val stroke = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                if (lastColor == null || points.size < 2) {
                    drawPath(line, accent, style = stroke)
                } else {
                    // History in the chart colour; the step into the newest point in that point's own colour.
                    val split = xs[xs.size - 2]
                    clipRect(right = split) { drawPath(line, accent, style = stroke) }
                    clipRect(left = split) { drawPath(line, lastColor, style = stroke) }
                }
            }
            points.forEachIndexed { i, p ->
                if (i == points.lastIndex) return@forEachIndexed
                drawCircle(surface, 4.2.dp.toPx(), Offset(xs[i], ys[i]))
                drawCircle(p.color ?: accent, 2.8.dp.toPx(), Offset(xs[i], ys[i]))
            }
        }
        // Newest point: halo and ring
        if (reveal.value > 0.95f) {
            val c = Offset(xs.last(), ys.last())
            val lastColor = points.last().color ?: accent
            drawCircle(lastColor.copy(alpha = 0.25f * (1 - pulse)), 6.dp.toPx() + 10.dp.toPx() * pulse, c)
            drawCircle(surface, 7.dp.toPx(), c)
            drawCircle(lastColor, 5.dp.toPx(), c)
        }

        // Selection guide and tooltip
        selected?.let { i ->
            val c = Offset(xs[i], ys[i])
            drawLine(AutoPilotColors.TextSecondary.copy(alpha = 0.5f), Offset(c.x, top), Offset(c.x, top + h), 1.dp.toPx())
            drawCircle(surface, 7.dp.toPx(), c)
            drawCircle(points[i].color ?: accent, 5.dp.toPx(), c, style = Stroke(3.dp.toPx()))
            tooltip(tm, c, points[i].label, format(points[i].value), area)
        }
    }
}

// ------------------------------------------------------------------------------------------------ range bar

/**
 * Where one trip sits among earlier trips of the same kind. The track spans the lowest to the highest earlier
 * value, the shaded part is the middle half ("usual"), small dots are the earlier trips, the tick is the
 * typical value, and the large marker is this trip. [betterHigher] puts a small "better" arrow on the right side.
 */
@Composable
fun RangeBar(
    value: Double,
    peers: List<Double>,
    median: Double,
    low: Double,
    high: Double,
    color: Color,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    betterHigher: Boolean? = null,
) {
    val tm = rememberTextMeasurer()
    val slide = remember(value, median) { Animatable(0f) }
    LaunchedEffect(value, median) { slide.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 120f)) }
    val track = AutoPilotColors.SurfaceAlt
    val border = AutoPilotColors.Border
    val labelColor = AutoPilotColors.TextTertiary
    val brand = AutoPilotColors.Brand
    val surface = MaterialTheme.colorScheme.surface
    val ink = AutoPilotColors.TextPrimary

    Canvas(modifier.fillMaxWidth().height(64.dp)) {
        val minV = min(peers.minOrNull() ?: value, value)
        val maxV = max(peers.maxOrNull() ?: value, value)
        val span = (maxV - minV).takeIf { it > 1e-9 } ?: (abs(value) * 0.1 + 1)
        val lo = minV - span * 0.08
        val hi = maxV + span * 0.08
        val side = 10.dp.toPx()
        val w = size.width - side * 2
        fun x(v: Double) = side + (w * ((v - lo) / (hi - lo))).toFloat()
        val cy = 34.dp.toPx()
        val th = 10.dp.toPx()

        // Track and usual band
        drawRoundRect(track, Offset(side, cy - th / 2), Size(w, th), CornerRadius(th / 2))
        drawRoundRect(border, Offset(side, cy - th / 2), Size(w, th), CornerRadius(th / 2), style = Stroke(1f))
        val bx1 = x(low); val bx2 = x(high)
        drawRoundRect(
            Brush.horizontalGradient(listOf(brand.copy(alpha = 0.28f), brand.copy(alpha = 0.42f), brand.copy(alpha = 0.28f)), bx1, max(bx2, bx1 + 1)),
            Offset(bx1, cy - th / 2), Size(max(bx2 - bx1, 3.dp.toPx()), th), CornerRadius(th / 2),
        )
        // Earlier trips
        peers.forEachIndexed { i, p ->
            val dy = if (i % 2 == 0) -1.5.dp.toPx() else 1.5.dp.toPx()
            drawCircle(labelColor.copy(alpha = 0.55f), 2.6.dp.toPx(), Offset(x(p), cy + dy))
        }
        // Typical value tick
        val mx = x(median)
        drawLine(ink.copy(alpha = 0.55f), Offset(mx, cy - th), Offset(mx, cy + th), 2.dp.toPx(), cap = StrokeCap.Round)

        // This trip: slides from the typical value to its own
        val tx = mx + (x(value) - mx) * slide.value
        drawCircle(color.copy(alpha = 0.18f), 13.dp.toPx(), Offset(tx, cy))
        drawCircle(surface, 9.dp.toPx(), Offset(tx, cy))
        drawCircle(color, 6.5.dp.toPx(), Offset(tx, cy))
        val label = tm.measure(format(value), TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color))
        val lx = (tx - label.size.width / 2).coerceIn(0f, size.width - label.size.width)
        drawText(label, topLeft = Offset(lx, cy - 13.dp.toPx() - label.size.height))

        // End labels: the lowest and highest earlier trip, under their own position. Left out where this trip's
        // marker sits, since its value is already printed above it.
        val small = TextStyle(fontSize = 10.sp, color = labelColor)
        val pMin = peers.minOrNull() ?: minV
        val pMax = peers.maxOrNull() ?: maxV
        val l1 = tm.measure(format(pMin), small)
        val l2 = tm.measure(format(pMax), small)
        val under = cy + th / 2 + 4.dp.toPx()
        val l1x = (x(pMin) - l1.size.width / 2).coerceIn(0f, size.width - l1.size.width)
        val l2x = (x(pMax) - l2.size.width / 2).coerceIn(0f, size.width - l2.size.width)
        val clear = 16.dp.toPx()
        if (abs(x(value) - x(pMin)) > clear) drawText(l1, topLeft = Offset(l1x, under))
        if (abs(x(value) - x(pMax)) > clear && l2x > l1x + l1.size.width + 4) drawText(l2, topLeft = Offset(l2x, under))
        if (betterHigher != null) {
            val better = tm.measure(if (betterHigher) "better →" else "← better", TextStyle(fontSize = 10.sp, color = AutoPilotColors.Green.copy(alpha = 0.8f)))
            // In the empty gap away from the end labels, on the "better" side if possible.
            val bx = if (betterHigher) size.width - better.size.width else 0f
            val clash = listOf(l1x to l1.size.width, l2x to l2.size.width).any { (lx, lw) -> bx < lx + lw + 6 && bx + better.size.width + 6 > lx }
            if (!clash) drawText(better, topLeft = Offset(bx, under))
        }
    }
}

// ------------------------------------------------------------------------------------------------ bars

data class BarItem(val id: Long, val label: String, val value: Double?, val color: Color)

/**
 * One bar per trip, newest on the right, coloured by trip kind. Bars grow in on first show. Tap a bar to read it;
 * [onOpen] is called on a second tap of the same bar. A missing value leaves an empty slot, never a zero.
 */
@Composable
fun TripBars(
    items: List<BarItem>,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
    onOpen: ((Long) -> Unit)? = null,
) {
    if (items.isEmpty()) return
    val tm = rememberTextMeasurer()
    val grow = remember(items) { Animatable(0f) }
    LaunchedEffect(items) { grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    var selected by remember(items) { mutableStateOf<Int?>(null) }
    val grid = AutoPilotColors.Border
    val labelColor = AutoPilotColors.TextTertiary
    val values = items.mapNotNull { it.value }
    val hiRaw = values.maxOrNull() ?: 1.0
    val loRaw = 0.0
    val ticks = niceTicks(loRaw, hiRaw * 1.12)
    val hi = max(ticks.lastOrNull() ?: hiRaw, hiRaw * 1.05)
    val avg = values.takeIf { it.size >= 2 }?.average()

    Canvas(
        modifier.fillMaxWidth().height(height).pointerInput(items) {
            detectTapGestures { o ->
                val left = 40.dp.toPx(); val w = size.width - left - 6.dp.toPx()
                val slot = w / items.size
                val i = ((o.x - left) / slot).toInt()
                if (i !in items.indices || items[i].value == null) { selected = null; return@detectTapGestures }
                if (selected == i) onOpen?.invoke(items[i].id) else selected = i
            }
        },
    ) {
        val left = 40.dp.toPx(); val right = 6.dp.toPx(); val top = 10.dp.toPx(); val bottom = 22.dp.toPx()
        val w = size.width - left - right
        val h = size.height - top - bottom
        fun y(v: Double) = top + (h * (1 - v / hi)).toFloat()
        val axis = TextStyle(fontSize = 10.sp, color = labelColor)
        ticks.forEach { t ->
            val yy = y(t)
            drawLine(grid.copy(alpha = 0.6f), Offset(left, yy), Offset(left + w, yy), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 6f)))
            val tl = tm.measure(format(t), axis)
            drawText(tl, topLeft = Offset(left - tl.size.width - 6.dp.toPx(), yy - tl.size.height / 2))
        }
        val slot = w / items.size
        val bw = (slot * 0.62f).coerceAtMost(22.dp.toPx())
        items.forEachIndexed { i, item ->
            val v = item.value ?: return@forEachIndexed
            val cx = left + slot * i + slot / 2
            // Stagger: later bars start a little later.
            val local = ((grow.value * 1.4f) - i.toFloat() / items.size * 0.4f).coerceIn(0f, 1f)
            val yTop = y(v * local)
            val dim = selected != null && selected != i
            val c = if (dim) item.color.copy(alpha = 0.35f) else item.color
            drawRoundRect(
                Brush.verticalGradient(listOf(c, c.copy(alpha = if (dim) 0.2f else 0.55f)), yTop, top + h),
                Offset(cx - bw / 2, yTop), Size(bw, top + h - yTop), CornerRadius(bw / 2.6f),
            )
        }
        avg?.let { a ->
            val yy = y(a)
            drawLine(AutoPilotColors.TextSecondary.copy(alpha = 0.7f), Offset(left, yy), Offset(left + w, yy), 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f)))
            pill(tm, "average %s".format(format(a)), Offset(left + 4.dp.toPx(), yy), AutoPilotColors.TextSecondary)
        }
        val first = tm.measure(items.first().label, axis)
        drawText(first, topLeft = Offset(left, size.height - first.size.height))
        if (items.size > 1) {
            val last = tm.measure(items.last().label, axis)
            drawText(last, topLeft = Offset(left + w - last.size.width, size.height - last.size.height))
        }
        selected?.let { i ->
            val v = items[i].value ?: return@let
            val cx = left + slot * i + slot / 2
            tooltip(tm, Offset(cx, y(v)), items[i].label + if (onOpen != null) " · tap again to open" else "", format(v), Rect(0f, 0f, size.width, size.height))
        }
    }
}
