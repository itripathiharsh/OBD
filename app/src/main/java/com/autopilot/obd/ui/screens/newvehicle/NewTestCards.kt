package com.autopilot.obd.ui.screens.newvehicle

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.EngineStage
import com.autopilot.obd.inspection.LiveNow
import com.autopilot.obd.inspection.TestDrive
import com.autopilot.obd.newvehicle.NewLine
import com.autopilot.obd.newvehicle.NewReport
import com.autopilot.obd.newvehicle.NewTest
import com.autopilot.obd.newvehicle.NewTestProgress
import com.autopilot.obd.newvehicle.NewTests
import com.autopilot.obd.newvehicle.ScanValues
import com.autopilot.obd.newvehicle.TestValues
import com.autopilot.obd.newvehicle.Zone
import com.autopilot.obd.newvehicle.setup
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.i18n.tr
import com.autopilot.obd.ui.screens.inspection.Small
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** The tests as the buyer counts them: petrol and gas are two measurements of one test. */
private fun counted(v: NewVehicleEntity): List<List<NewTest>> = NewTests.forSetup(v.setup).groupBy { it.key }.values.toList()

/** The invitation on the first page. It names every test, so that nobody has to look for them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EngineTestCard(v: NewVehicleEntity, onOpen: (Zone) -> Unit) {
    val values = TestValues.parse(v.tests)
    val scanned = ScanValues.parse(v.scan) != null
    val tests = counted(v)
    val done = tests.count { t -> t.all(values::done) } + if (scanned) 1 else 0
    val all = tests.size + 1
    InstrumentCard(accent = if (done == all) AutoPilotColors.Green else AutoPilotColors.Brand) {
        CardTitle(if (done == 0) "Let the app test the car" else tr("%1\$d of %2\$d app tests done").format(done, all))
        if (done == 0) Small(tr("With an OBD adapter the app measures by itself, and you do not have to judge. Best done first, while the engine is cold."), Modifier.padding(top = 2.dp))
        FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Mark("Fault scan", scanned)
            tests.forEach { t -> Mark(t.first().title, t.all(values::done)) }
        }
        Spacer(Modifier.height(12.dp))
        // Once everything before the drive is done, the drive is what is left.
        val next = if (scanned && tests.filter { it.first().zone == Zone.SCAN }.all { t -> t.all(values::done) } && done < all) Zone.DRIVE else Zone.SCAN
        AppButton(if (done == 0) "Start the tests" else if (done < all) "Continue the tests" else "See the results", icon = AppIcons.Plug, onClick = { onOpen(next) }, compact = true)
    }
}

@Composable
private fun Mark(title: String, done: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val color = if (done) AutoPilotColors.Green else AutoPilotColors.TextTertiary
        Canvas(Modifier.size(12.dp)) {
            if (done) drawCircle(color) else drawCircle(color, style = Stroke(1.5.dp.toPx()), radius = size.minDimension / 2 - 1.dp.toPx())
        }
        Spacer(Modifier.width(6.dp))
        Small(tr(title), color = if (done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** All tests of one zone, each with its start button, its live view and its results. */
@Composable
internal fun TestCards(vm: AutoPilotViewModel, v: NewVehicleEntity, r: NewReport, zone: Zone, onConnect: () -> Unit) {
    val connection by vm.connectionState.collectAsState()
    val progress by vm.newVehicles.test.collectAsState()
    val scanning by vm.newVehicles.scanning.collectAsState()
    val connected = connection == ConnectionState.CONNECTED
    val mine = progress.takeIf { it.active && it.checkId == v.id }
    val values = TestValues.parse(v.tests)
    val tests = counted(v).filter { it.first().zone == zone }

    val view = LocalView.current
    DisposableEffect(mine != null) {
        val before = view.keepScreenOn
        if (mine != null) view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tests.forEachIndexed { i, t ->
            val lines = r.zone(zone).filter { it.id.startsWith(NewTests.prefix(t.first())) }
            // In the scan zone the fault scan above is number 1.
            TestCard(vm, v, t, if (zone == Zone.SCAN) "${i + 2}. " else "", lines, values, mine?.takeIf { it.test in t }, connected, connected && !progress.active && !scanning, onConnect)
        }
        if (zone == Zone.SCAN && tests.isEmpty()) InstrumentCard {
            CardTitle("No engine test for this car")
            Small(tr("A hybrid or electric car decides by itself when its engine or motor runs, so these tests would not be safe or fair. The fault scan above and the measured drive in the next step still work."))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestCard(
    vm: AutoPilotViewModel, v: NewVehicleEntity, tests: List<NewTest>, number: String, lines: List<NewLine>, values: TestValues,
    running: NewTestProgress?, connected: Boolean, free: Boolean, onConnect: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val imperial = LocalImperial.current
    val test = tests.first()
    val done = tests.any(values::done)
    InstrumentCard(accent = if (running != null) AutoPilotColors.Green else null) {
        Row(verticalAlignment = Alignment.Top) {
            CardTitle(number + tr(test.title), Modifier.weight(1f))
            when {
                running != null -> StatusBadge(tr("Measuring"), AutoPilotColors.Green)
                lines.any { it.open } -> StatusBadge(tr("%d open").format(lines.count { it.open }), if (lines.any { it.status == CheckStatus.PROBLEM }) AutoPilotColors.Red else AutoPilotColors.Amber)
                done -> StatusBadge(tr("Done"), AutoPilotColors.Green)
            }
        }
        val intro = running == null && !done
        if (intro) Small(UnitText.localize(tr(test.intro), imperial), Modifier.padding(top = 2.dp))
        if (test == NewTest.ENGINE && intro) Small(tr("At the start, also look at the warning lights and the exhaust, and listen. You answer these points in the next step."), Modifier.padding(top = 6.dp))
        if (test == NewTest.DRIVE && running == null && v.setup.fuel in com.autopilot.obd.newvehicle.NewFuel.OWN_START) {
            Small(tr("Gearbox"), Modifier.padding(top = 10.dp, bottom = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(tr("Manual"), values.manual == true, { scope.launch { vm.newVehicles.setManual(v.id, true) } })
                FilterChip(tr("Automatic"), values.manual == false, { scope.launch { vm.newVehicles.setManual(v.id, false) } })
            }
        }
        if (running != null) {
            Spacer(Modifier.height(12.dp))
            if (test == NewTest.DRIVE) DriveNow(running) else {
                running.stage?.let { EngineNow(it, running.now) }
                Text(UnitText.localize(running.hint, imperial), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { running.done }, modifier = Modifier.fillMaxWidth(), color = AutoPilotColors.Green)
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (test == NewTest.DRIVE) AppButton(if (running.ending) "Scanning…" else "Finish drive", onClick = vm.newVehicles::endTest, enabled = !running.ending, compact = true)
                if (running.stage == EngineStage.WARM_UP || running.stage == EngineStage.MEASURE) AppButton("End now and save", onClick = vm.newVehicles::endTest, enabled = !running.ending, compact = true)
                AppButton("Cancel", onClick = vm.newVehicles::cancelTest, enabled = !running.ending, kind = ButtonKind.Secondary, compact = true)
            }
        } else {
            if (done) Column(Modifier.padding(top = 6.dp)) { lines.forEach { ScanRow(it, imperial) } }
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !connected -> AppButton("Connect", icon = AppIcons.Plug, onClick = onConnect, kind = ButtonKind.Secondary, compact = true)
                    tests.size > 1 -> {
                        AppButton("On petrol", onClick = { vm.newVehicles.startTest(v.id, NewTest.PETROL) }, enabled = free, kind = if (values.petrolTrim == null) ButtonKind.Primary else ButtonKind.Secondary, compact = true)
                        AppButton("On gas", onClick = { vm.newVehicles.startTest(v.id, NewTest.GAS) }, enabled = free, kind = if (values.petrolTrim != null && values.gasTrim == null) ButtonKind.Primary else ButtonKind.Secondary, compact = true)
                    }
                    else -> AppButton(
                        if (test == NewTest.DRIVE) (if (done) "Drive again" else "Start drive") else if (done) "Repeat test" else "Start test",
                        icon = if (done) null else AppIcons.Play, onClick = { vm.newVehicles.startTest(v.id, test) }, enabled = free,
                        kind = if (done) ButtonKind.Secondary else ButtonKind.Primary, compact = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun DriveNow(p: NewTestProgress) {
    val d = p.drive ?: return
    val imperial = LocalImperial.current
    fun us(pattern: String, x: Double) = UnitText.localize(pattern.format(Locale.US, x), imperial)
    Row {
        StatBlock("Distance", us("%.1f km", d.distanceKm), Modifier.weight(1f))
        StatBlock("Top speed", us("%.0f km/h", d.maxSpeedKph), Modifier.weight(1f))
        StatBlock("Hottest", d.maxCoolantC?.let { us("%.0f °C", it) } ?: "–", Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Small(if (d.enough) tr("Far enough for a result. Park before you finish.") else UnitText.localize(tr("Needs at least 3 km, and 40 km/h once."), imperial))
    Spacer(Modifier.height(8.dp))
    LinearProgressIndicator(progress = { (d.distanceKm / TestDrive.MIN_KM).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = AutoPilotColors.Green)
}

/** The running engine: the four parts of the test, a rev counter, and a thermometer that fills up to the mark. */
@Composable
private fun EngineNow(stage: EngineStage, now: LiveNow) {
    val imperial = LocalImperial.current
    val quiet = MaterialTheme.colorScheme.surfaceVariant
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EngineStage.entries.forEach { s ->
            val color = if (s.ordinal < stage.ordinal) AutoPilotColors.Green else if (s == stage) AutoPilotColors.Brand else quiet
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(color))
                Small(tr(s.label), Modifier.padding(top = 4.dp), if (s == stage) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val rpm by animateFloatAsState((now.rpm ?: 0.0).toFloat(), tween(300), label = "rpm")
    val heat by animateFloatAsState((now.coolantC ?: 0.0).toFloat(), tween(600), label = "coolant")
    val needle = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        // The numbers beside it say the same, so a screen reader skips the drawing.
        Canvas(Modifier.size(112.dp).clearAndSetSemantics { }) {
            val w = 9.dp.toPx()
            val box = Size(size.width - w, size.height - w)
            fun arc(color: Color, from: Float, sweep: Float) = drawArc(color, from, sweep, false, Offset(w / 2, w / 2), box, style = Stroke(w, cap = StrokeCap.Round))
            arc(quiet, 135f, 270f)
            // Where a healthy warm engine idles.
            arc(AutoPilotColors.Green.copy(alpha = 0.35f), 135f + 270f * 600 / MAX_RPM, 270f * 400 / MAX_RPM)
            val part = (rpm / MAX_RPM).coerceIn(0f, 1f)
            if (part > 0.01f) arc(AutoPilotColors.Brand, 135f, 270f * part)
            val a = Math.toRadians(135.0 + 270.0 * part)
            val c = Offset(size.width / 2, size.height / 2)
            drawLine(needle, c, Offset(c.x + (cos(a) * size.width * 0.32f).toFloat(), c.y + (sin(a) * size.width * 0.32f).toFloat()), 3.dp.toPx(), StrokeCap.Round)
            drawCircle(needle, 5.dp.toPx(), c)
        }
        Spacer(Modifier.width(16.dp))
        Canvas(Modifier.size(22.dp, 104.dp).clearAndSetSemantics { }) {
            val bulb = size.width / 2
            val tube = size.width * 0.5f
            val left = (size.width - tube) / 2
            val bottom = size.height - bulb
            fun y(c: Float) = bottom - (bottom - tube) * (c / 120f).coerceIn(0f, 1f)
            val color = if (heat > 105) AutoPilotColors.Red else if (heat >= 80) AutoPilotColors.Green else AutoPilotColors.Blue
            drawRoundRect(quiet, Offset(left, 0f), Size(tube, bottom), CornerRadius(tube / 2))
            drawCircle(if (now.coolantC == null) quiet else color, bulb, Offset(size.width / 2, bottom))
            if (now.coolantC != null) drawRoundRect(color, Offset(left, y(heat)), Size(tube, bottom - y(heat)), CornerRadius(tube / 2))
            drawLine(needle, Offset(0f, y(80f)), Offset(size.width, y(80f)), 2.dp.toPx())
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Value("Engine speed", now.rpm?.let { "%,.0f rpm".format(Locale.US, it) })
            Value("Temperature", now.coolantC?.let { UnitText.localize("%.0f °C".format(Locale.US, it), imperial) })
            Value("Battery", now.volts?.let { "%.1f V".format(Locale.US, it) })
            now.trimPct?.let { Value("Mixture", "%+.0f%%".format(Locale.US, it)) }
        }
    }
}

private const val MAX_RPM = 4_000f

@Composable
private fun Value(label: String, value: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Small(tr(label), Modifier.weight(1f))
        Text(value ?: "–", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}
