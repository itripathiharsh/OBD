package com.autopilot.obd.ui.screens.garage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.database.entities.TripPointEntity
import com.autopilot.obd.ownership.RouteCheck
import com.autopilot.obd.reports.ReportUnits
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlin.math.cos

/**
 * The trip's GPS route, drawn as its shape (no map underneath: map tiles would need an online map service),
 * with the distance and speedometer checks. Open the GPX file in any maps app to see it on a map.
 */
@Composable
fun TripRouteCard(vm: AutoPilotViewModel, t: TripEntity) {
    var points by remember(t.id) { mutableStateOf<List<TripPointEntity>?>(null) }
    LaunchedEffect(t.id) { points = vm.tripPoints(t) }
    val p = points ?: return
    val imperial = LocalImperial.current
    if (p.size < 2) {
        InstrumentCard {
            Text(com.autopilot.obd.ui.i18n.tr("Route"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "No GPS route for this trip. Turn on \"Record the route\" in Settings → Connecting to get the route and a speedometer check on later trips.",
                style = MaterialTheme.typography.bodySmall,
                color = AutoPilotColors.TextTertiary,
            )
        }
        return
    }
    val result = remember(p) { RouteCheck.analyse(p) }
    val line = AutoPilotColors.Brand
    val start = AutoPilotColors.Green
    val end = AutoPilotColors.Red
    InstrumentCard {
        Text("Route", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.4f)) {
            val good = p.filter { it.accuracyM <= 50f }.ifEmpty { p }
            val minLat = good.minOf { it.lat }; val maxLat = good.maxOf { it.lat }
            val minLon = good.minOf { it.lon }; val maxLon = good.maxOf { it.lon }
            // Longitude degrees shrink towards the poles; scale them so the shape is not stretched.
            val k = cos(Math.toRadians((minLat + maxLat) / 2))
            val w = ((maxLon - minLon) * k).coerceAtLeast(1e-6)
            val h = (maxLat - minLat).coerceAtLeast(1e-6)
            val pad = 12.dp.toPx()
            val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h).toFloat()
            val ox = (size.width - (w * scale).toFloat()) / 2
            val oy = (size.height - (h * scale).toFloat()) / 2
            fun at(q: TripPointEntity) = Offset(ox + (((q.lon - minLon) * k) * scale).toFloat(), oy + (((maxLat - q.lat)) * scale).toFloat())
            val path = Path().apply { moveTo(at(good.first()).x, at(good.first()).y); good.drop(1).forEach { lineTo(at(it).x, at(it).y) } }
            drawPath(path, line, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(start, 6.dp.toPx(), at(good.first()))
            drawCircle(end, 6.dp.toPx(), at(good.last()))
        }
        Spacer(Modifier.height(8.dp))
        Text("Green: start · Red: end", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        result.gpsKm?.let { gps ->
            val diff = (t.distanceKm - gps) / gps * 100
            Text(
                "Distance: car ${ReportUnits.distance(t.distanceKm, imperial)}, GPS ${ReportUnits.distance(gps, imperial)} (${if (diff >= 0) "+" else ""}${ReportUnits.number(diff, 1)} %).",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            RouteCheck.speedText(result)
                ?: "Speedometer not checked: needs ${RouteCheck.MIN_SPEED_SAMPLES} moments above 30 km/h with clear GPS (had ${result.speedSamples}).",
            style = MaterialTheme.typography.bodySmall,
            color = AutoPilotColors.TextSecondary,
        )
    }
}

@Composable
fun TripShareCard(vm: AutoPilotViewModel, t: TripEntity) {
    val context = LocalContext.current
    var hasRoute by remember(t.id) { mutableStateOf(false) }
    LaunchedEffect(t.id) { hasRoute = vm.tripPoints(t).size >= 2 }
    InstrumentCard {
        Text(com.autopilot.obd.ui.i18n.tr("Share this trip"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(if (hasRoute) "PDF to send to someone, CSV for a spreadsheet, GPX to open the route in a maps app." else "PDF to send to someone, CSV for a spreadsheet.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("PDF", { vm.shareTrip(context, t, "pdf") }, compact = true, icon = AppIcons.Doc)
            AppButton("CSV", { vm.shareTrip(context, t, "csv") }, compact = true, kind = ButtonKind.Secondary)
            if (hasRoute) AppButton("GPX", { vm.shareTrip(context, t, "gpx") }, compact = true, kind = ButtonKind.Secondary, icon = AppIcons.Share)
        }
    }
}
