package com.autopilot.obd.ui.screens.newvehicle

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.newvehicle.NewReport
import com.autopilot.obd.newvehicle.VehicleKind
import com.autopilot.obd.newvehicle.Zone
import com.autopilot.obd.ui.i18n.tr
import com.autopilot.obd.ui.screens.inspection.Small
import com.autopilot.obd.ui.theme.AutoPilotColors

/** How far a zone is, for its badge and its colour on the map. */
internal data class ZoneState(val done: Int, val total: Int, val color: Color) {
    val finished: Boolean get() = done == total
}

@Composable
internal fun zoneState(r: NewReport, z: Zone): ZoneState {
    val lines = r.zone(z)
    val counted = if (z == Zone.REPAIRS) lines else lines.filter { !it.optional && it.status != CheckStatus.NOT_AVAILABLE }.ifEmpty { lines.filter { it.status != CheckStatus.NOT_AVAILABLE } }
    val done = if (z == Zone.REPAIRS) lines.count { it.fixed } else counted.count { it.status.judged }
    val color = when {
        lines.any { it.stops } -> AutoPilotColors.Red
        lines.any { it.open } -> AutoPilotColors.Amber
        done == counted.size -> AutoPilotColors.Green
        done == 0 -> AutoPilotColors.TextTertiary
        else -> AutoPilotColors.Blue
    }
    return ZoneState(done, counted.size, color)
}

/**
 * The walk seen from above. Front, right, rear and left lie where they are on the vehicle, and the dotted line shows
 * which way to go. Every label opens its zone.
 */
@Composable
internal fun WalkMap(r: NewReport, onZone: (Zone) -> Unit) {
    val zones = r.zones(com.autopilot.obd.newvehicle.Visit.FIRST)
    val line = AutoPilotColors.BorderStrong
    val fill = AutoPilotColors.SurfaceAlt
    val glass = AutoPilotColors.Brand.copy(alpha = 0.18f)
    val route = AutoPilotColors.Brand
    Box(Modifier.fillMaxWidth().height(300.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            // The drawing is made for a box of 200 x 300 and centred.
            val k = size.height / 300f
            translate((size.width - 200f * k) / 2f, 0f) {
                scale(k, k, Offset.Zero) {
                    if (r.kind == VehicleKind.CAR) carFromAbove(line, fill, glass) else bikeFromAbove(line, fill, glass)
                    route(route)
                }
            }
        }
        @Composable
        fun spot(z: Zone, at: Alignment) {
            if (z in zones) ZoneSpot(tr(z.label(r.kind)), zones.indexOf(z) + 1, zoneState(r, z), Modifier.align(at)) { onZone(z) }
        }
        spot(Zone.FRONT, Alignment.TopCenter)
        spot(Zone.RIGHT, Alignment.CenterEnd)
        spot(Zone.REAR, Alignment.BottomCenter)
        spot(Zone.LEFT, Alignment.CenterStart)
        spot(Zone.CABIN, Alignment.Center)
    }
}

@Composable
private fun ZoneSpot(label: String, number: Int, s: ZoneState, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.widthIn(min = 76.dp, max = 116.dp).heightIn(min = 48.dp).clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, s.color, shape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text("$number. $label", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface)
        Text("${s.done}/${s.total}", style = MaterialTheme.typography.labelMedium, color = s.color, fontWeight = FontWeight.SemiBold)
    }
}

private fun DrawScope.carFromAbove(line: Color, fill: Color, glass: Color) {
    val body = Path().apply {
        moveTo(66f, 76f)
        quadraticTo(68f, 58f, 100f, 56f)
        quadraticTo(132f, 58f, 134f, 76f)
        lineTo(136f, 226f)
        quadraticTo(134f, 243f, 100f, 244f)
        quadraticTo(66f, 243f, 64f, 226f)
        close()
    }
    listOf(Offset(59f, 86f), Offset(133f, 86f), Offset(59f, 188f), Offset(133f, 188f)).forEach {
        drawRoundRect(line, it, Size(8f, 30f), CornerRadius(3f))
    }
    drawPath(body, fill)
    drawPath(body, line, style = Stroke(2f, join = StrokeJoin.Round))
    val front = Path().apply { moveTo(72f, 118f); quadraticTo(100f, 104f, 128f, 118f); lineTo(121f, 134f); quadraticTo(100f, 127f, 79f, 134f); close() }
    val rear = Path().apply { moveTo(79f, 204f); quadraticTo(100f, 210f, 121f, 204f); lineTo(126f, 220f); quadraticTo(100f, 228f, 74f, 220f); close() }
    listOf(front, rear).forEach { drawPath(it, glass); drawPath(it, line, style = Stroke(1.5f)) }
    // Mirrors and lamps make the front readable at a glance.
    drawLine(line, Offset(65f, 122f), Offset(54f, 126f), 5f, StrokeCap.Round)
    drawLine(line, Offset(135f, 122f), Offset(146f, 126f), 5f, StrokeCap.Round)
    drawLine(AutoPilotColors.Amber, Offset(72f, 66f), Offset(83f, 61f), 4f, StrokeCap.Round)
    drawLine(AutoPilotColors.Amber, Offset(128f, 66f), Offset(117f, 61f), 4f, StrokeCap.Round)
    drawLine(AutoPilotColors.Red, Offset(69f, 236f), Offset(82f, 240f), 4f, StrokeCap.Round)
    drawLine(AutoPilotColors.Red, Offset(131f, 236f), Offset(118f, 240f), 4f, StrokeCap.Round)
}

private fun DrawScope.bikeFromAbove(line: Color, fill: Color, glass: Color) {
    drawRoundRect(line, Offset(95f, 58f), Size(10f, 46f), CornerRadius(5f))
    drawRoundRect(line, Offset(93f, 196f), Size(14f, 48f), CornerRadius(7f))
    // Handlebar with grips and mirrors.
    drawLine(line, Offset(66f, 108f), Offset(134f, 108f), 4f, StrokeCap.Round)
    drawLine(line, Offset(62f, 111f), Offset(74f, 108f), 8f, StrokeCap.Round)
    drawLine(line, Offset(138f, 111f), Offset(126f, 108f), 8f, StrokeCap.Round)
    drawCircle(line, 5f, Offset(72f, 95f)); drawCircle(line, 5f, Offset(128f, 95f))
    val tank = Path().apply { moveTo(100f, 106f); quadraticTo(124f, 112f, 114f, 152f); lineTo(86f, 152f); quadraticTo(76f, 112f, 100f, 106f); close() }
    val seat = Path().apply { moveTo(86f, 154f); lineTo(114f, 154f); lineTo(109f, 222f); quadraticTo(100f, 228f, 91f, 222f); close() }
    drawPath(tank, fill); drawPath(tank, line, style = Stroke(2f))
    drawPath(seat, glass); drawPath(seat, line, style = Stroke(2f))
    drawCircle(AutoPilotColors.Amber, 6f, Offset(100f, 100f))
    drawLine(AutoPilotColors.Red, Offset(94f, 230f), Offset(106f, 230f), 5f, StrokeCap.Round)
}

/** A dotted line once around the vehicle, clockwise from the front, ending in an arrow. */
private fun DrawScope.route(color: Color) {
    val path = Path().apply {
        moveTo(142f, 46f)
        quadraticTo(168f, 52f, 168f, 84f)
        lineTo(168f, 218f)
        quadraticTo(166f, 252f, 134f, 256f)
        lineTo(66f, 256f)
        quadraticTo(34f, 252f, 32f, 218f)
        lineTo(32f, 84f)
        quadraticTo(33f, 60f, 48f, 51f)
    }
    drawPath(path, color.copy(alpha = 0.7f), style = Stroke(2.5f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1f, 7f))))
    drawPath(Path().apply { moveTo(38f, 49f); lineTo(48f, 51f); lineTo(43f, 60f) }, color, style = Stroke(2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Where the VIN is usually found. The numbers in the drawing match the list under it. */
@Composable
internal fun VinPlaces(kind: VehicleKind) {
    val line = AutoPilotColors.TextTertiary
    val fill = AutoPilotColors.SurfaceAlt
    val glass = AutoPilotColors.Brand.copy(alpha = 0.18f)
    val mark = AutoPilotColors.Brand
    val measure = rememberTextMeasurer()
    val places = vinPlaces(kind)
    Column {
        Canvas(Modifier.fillMaxWidth().widthIn(max = 460.dp).aspectRatio(320f / 140f)) {
            val k = size.width / 320f
            scale(k, k, Offset.Zero) {
                if (kind == VehicleKind.CAR) carFromTheSide(line, fill, glass) else bikeFromTheSide(line, fill, glass)
                places.forEach { drawCircle(Color.White, 11f, it.at); drawCircle(mark, 9.5f, it.at) }
            }
            places.forEachIndexed { i, p ->
                val t = measure.measure("${i + 1}", TextStyle(color = if (AutoPilotColors.isDark) Color(0xFF050814) else Color.White, fontSize = (11f * k / density / fontScale).sp, fontWeight = FontWeight.Bold))
                drawText(t, topLeft = Offset(p.at.x * k - t.size.width / 2f, p.at.y * k - t.size.height / 2f))
            }
        }
        places.forEachIndexed { i, p ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(mark), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = if (AutoPilotColors.isDark) Color(0xFF050814) else Color.White, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                Text(tr(p.label), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Small(tr("The place differs by model. The owner's manual shows it, and the dealer can point to it."), Modifier.padding(top = 8.dp))
    }
}

internal data class VinPlace(val label: String, val at: Offset)

internal fun vinPlaces(kind: VehicleKind) = if (kind == VehicleKind.CAR) listOf(
    VinPlace("Windscreen: lower corner, read from outside", Offset(224f, 50f)),
    VinPlace("Door frame: pillar behind the driver's door", Offset(138f, 74f)),
    VinPlace("Floor: under or beside a front seat, under a flap", Offset(174f, 92f)),
    VinPlace("Under the bonnet: plate or stamped in the metal", Offset(268f, 58f)),
) else listOf(
    VinPlace("Steering neck: stamped in the frame (chassis number)", Offset(206f, 56f)),
    VinPlace("Engine or motor case: engine or motor number", Offset(160f, 102f)),
)

/** Seen from the driver's side of a right-hand-drive car, so the front is on the right. */
private fun DrawScope.carFromTheSide(line: Color, fill: Color, glass: Color) {
    val body = Path().apply {
        moveTo(20f, 108f); lineTo(16f, 76f)
        quadraticTo(18f, 62f, 34f, 60f)
        lineTo(58f, 58f)
        quadraticTo(74f, 28f, 104f, 27f)
        lineTo(170f, 27f)
        quadraticTo(188f, 28f, 224f, 60f)
        lineTo(284f, 68f)
        quadraticTo(304f, 72f, 305f, 88f)
        lineTo(303f, 108f)
        close()
    }
    drawPath(body, fill)
    drawPath(body, line, style = Stroke(2.2f, join = StrokeJoin.Round))
    val rear = Path().apply { moveTo(70f, 58f); quadraticTo(82f, 36f, 104f, 35f); lineTo(133f, 35f); lineTo(133f, 58f); close() }
    val front = Path().apply { moveTo(143f, 58f); lineTo(143f, 35f); lineTo(170f, 35f); quadraticTo(182f, 37f, 206f, 58f); close() }
    listOf(rear, front).forEach { drawPath(it, glass); drawPath(it, line, style = Stroke(1.5f)) }
    drawLine(line, Offset(138f, 35f), Offset(138f, 104f), 1.5f)
    drawLine(line, Offset(214f, 62f), Offset(212f, 104f), 1.5f)
    drawLine(line, Offset(68f, 62f), Offset(78f, 84f), 1.5f)
    listOf(126f, 200f).forEach { drawLine(line, Offset(it - 8f, 68f), Offset(it, 68f), 3f, StrokeCap.Round) }
    listOf(74f, 252f).forEach { x ->
        drawCircle(fill, 23f, Offset(x, 108f)); drawCircle(line, 19f, Offset(x, 110f)); drawCircle(fill, 10f, Offset(x, 110f))
    }
    drawLine(AutoPilotColors.Amber, Offset(294f, 76f), Offset(301f, 82f), 4f, StrokeCap.Round)
    drawLine(AutoPilotColors.Red, Offset(18f, 74f), Offset(19f, 84f), 4f, StrokeCap.Round)
}

private fun DrawScope.bikeFromTheSide(line: Color, fill: Color, glass: Color) {
    listOf(76f, 252f).forEach { x -> drawCircle(line, 27f, Offset(x, 106f), style = Stroke(6f)); drawCircle(line, 4f, Offset(x, 106f)) }
    val s = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(Path().apply { moveTo(252f, 106f); lineTo(212f, 38f); lineTo(196f, 32f) }, line, style = s)
    drawPath(Path().apply { moveTo(208f, 52f); lineTo(182f, 100f); lineTo(140f, 106f); lineTo(76f, 106f); lineTo(118f, 66f); lineTo(208f, 52f) }, line, style = s)
    val tank = Path().apply { moveTo(142f, 62f); quadraticTo(150f, 38f, 184f, 40f); quadraticTo(204f, 42f, 204f, 54f); lineTo(196f, 64f); close() }
    val seat = Path().apply { moveTo(60f, 58f); quadraticTo(66f, 50f, 100f, 54f); lineTo(142f, 58f); lineTo(140f, 66f); lineTo(76f, 66f); close() }
    drawPath(tank, fill); drawPath(tank, line, style = Stroke(2.2f))
    drawPath(seat, glass); drawPath(seat, line, style = Stroke(2.2f))
    drawRoundRect(fill, Offset(140f, 82f), Size(40f, 34f), CornerRadius(6f)); drawRoundRect(line, Offset(140f, 82f), Size(40f, 34f), CornerRadius(6f), style = Stroke(2.2f))
    drawCircle(AutoPilotColors.Amber, 6f, Offset(222f, 48f))
}
