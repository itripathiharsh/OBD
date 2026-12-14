package com.autopilot.obd.ui.screens.inspection

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.inspection.Answer
import com.autopilot.obd.inspection.Check
import com.autopilot.obd.inspection.CheckSource
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.Checklist
import com.autopilot.obd.inspection.ChecklistItem
import com.autopilot.obd.inspection.GuidedKind
import com.autopilot.obd.inspection.GuidedProgress
import com.autopilot.obd.inspection.InspectionJson
import com.autopilot.obd.inspection.InspectionStep
import com.autopilot.obd.inspection.TestDrive
import com.autopilot.obd.inspection.report
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun InspectionStepScreen(vm: AutoPilotViewModel, id: Long, step: InspectionStep, onBack: () -> Unit, onStep: (InspectionStep) -> Unit, onConnect: () -> Unit) {
    val all by vm.inspectionList.collectAsState()
    val i = all.firstOrNull { it.id == id }
    val connection by vm.connectionState.collectAsState()
    val session by vm.sessionState.collectAsState()
    val drive by vm.inspections.drive.collectAsState()
    val scanning by vm.inspections.scanning.collectAsState()
    val guided by vm.inspections.guided.collectAsState()
    val message by vm.inspections.message.collectAsState()
    val analysis by vm.analysis.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val imperial = LocalImperial.current
    val connected = connection == ConnectionState.CONNECTED

    // Copies live results while this page is open.
    LaunchedEffect(id, step, connected) {
        while (connected && step.usesCar) { vm.inspections.capture(id, step); delay(4_000) }
    }
    val view = LocalView.current
    DisposableEffect(step) {
        val before = view.keepScreenOn
        if (step.usesCar) view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }

    // The camera app may push this app out of memory, so the pending photo must survive that.
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingItem by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val path = pendingPath
        val item = pendingItem
        pendingPath = null
        pendingItem = null
        if (path != null && item != null) {
            if (taken) vm.keepInspectionPhoto(id, item, File(path)) else File(path).delete()
        }
    }

    if (i == null) {
        InspectionList { item { ScreenHeader(step.label, onBack = onBack) } }
        return
    }
    val report = remember(i) { i.report() }
    val answers = remember(i.answers) { InspectionJson.answers(i.answers) }
    val blocked = if (connected && session.vehicle != null) vm.inspections.blockedReason(i) else null

    InspectionList {
        item { ScreenHeader(step.label, subtitle = "Step ${step.ordinal + 1} of ${InspectionStep.entries.size} · ${i.title}", onBack = onBack) }
        item { InstrumentCard(accent = AutoPilotColors.Brand) { Text(UnitText.localize(step.instruction, imperial), style = MaterialTheme.typography.bodyLarge) } }
        message?.let { m ->
            item { StatePanel("Please note", m, accent = AutoPilotColors.Amber, icon = AppIcons.Alert) { TextButton(onClick = vm.inspections::clearMessage) { Text("OK") } } }
        }

        if (step.usesCar) {
            when {
                !connected -> item {
                    StatePanel("Not connected", "Connect the adapter to fill in the checks read from the car. You can still do the rest of this step.", icon = AppIcons.Plug) {
                        AppButton("Connect", onClick = onConnect, compact = true)
                    }
                }
                blocked != null -> item { StatePanel("Different car", blocked, accent = AutoPilotColors.Red, icon = AppIcons.Alert) }
                step == InspectionStep.START -> item {
                    InstrumentCard {
                        Text("Fault scan", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Small("Reads the codes, the car's self-checks and its test results. Nothing is cleared.")
                        Spacer(Modifier.height(10.dp))
                        AppButton(if (scanning) "Scanning…" else "Run scan", onClick = { vm.inspections.scan(id) }, enabled = !scanning && !guided.active, compact = true)
                    }
                }
                step == InspectionStep.DRIVE -> item {
                    val mine = drive.active && drive.inspectionId == id
                    InstrumentCard(accent = if (mine) AutoPilotColors.Green else null) {
                        Text(if (mine) "Measuring the drive" else "Measured test drive", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (mine) {
                            Spacer(Modifier.height(8.dp))
                            Row {
                                StatBlock("Distance", UnitText.localize("%.1f km".format(drive.distanceKm), imperial), Modifier.weight(1f))
                                StatBlock("Top speed", UnitText.localize("%.0f km/h".format(drive.maxSpeedKph), imperial), Modifier.weight(1f))
                                StatBlock("Hottest", drive.maxCoolantC?.let { UnitText.localize("%.0f °C".format(it), imperial) } ?: "–", Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(8.dp))
                            Small(if (drive.enough) "Far enough for a result. Park before you finish." else UnitText.localize("Needs at least %.0f km and %.0f km/h.".format(TestDrive.MIN_KM, TestDrive.MIN_SPEED), imperial))
                        } else {
                            Small("Watches temperature, warnings and clutch slip. Scans for new codes at the end.")
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (mine) {
                                AppButton(if (drive.finishing) "Scanning…" else "Finish drive", onClick = vm.inspections::finishDrive, enabled = !drive.finishing, compact = true)
                                AppButton("Cancel", onClick = vm.inspections::cancelDrive, enabled = !drive.finishing, kind = ButtonKind.Secondary, compact = true)
                            } else {
                                AppButton("Start drive", icon = AppIcons.Play, onClick = { vm.inspections.startDrive(id) }, enabled = !drive.active && !guided.active, compact = true)
                            }
                        }
                    }
                }
            }
            if (connected && blocked == null) {
                val mine = guided.takeIf { it.active && it.inspectionId == id }
                val free = !guided.active && !drive.active && !scanning
                fun start(k: GuidedKind) = vm.inspections.startGuided(id, k)
                if (step == InspectionStep.START) item { GuidedCard(GuidedKind.PEDAL, mine, free, vm.inspections::cancelGuided, ::start) }
                val diesel = analysis.context.fuel == FuelKind.DIESEL
                if (step == InspectionStep.IDLE && !diesel) {
                    item { GuidedCard(GuidedKind.SENSORS, mine, free, vm.inspections::cancelGuided, ::start) }
                    item { GasCard(mine, free, vm.inspections::cancelGuided, ::start) }
                }
            }
            if (connected && session.vehicle != null && session.vin == null) item {
                Small("This car does not report its VIN, so the app cannot tell it apart from another such car. Make sure the adapter is in the car you are inspecting.")
            }
            item { SectionHeading("Read from the car") }
            item {
                InstrumentCard {
                    report.checks.filter { it.step == step && it.source == CheckSource.CAR }.forEach { CarRow(it, imperial) }
                }
            }
        }

        val manual = Checklist.items.filter { it.step == step }
        if (manual.isNotEmpty()) {
            if (step.usesCar) item { SectionHeading("Check yourself") }
            items(manual, key = { it.id }) { item ->
                ItemCard(
                    item = item,
                    answer = answers[item.id] ?: Answer(),
                    photoFile = { vm.inspections.photo(id, it) },
                    onAnswer = { s -> scope.launch { vm.inspections.answer(id, item.id) { it.copy(status = if (it.status == s) CheckStatus.NOT_CHECKED else s) } } },
                    onNote = { n -> scope.launch { vm.inspections.answer(id, item.id) { it.copy(note = n) } } },
                    onPhoto = {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) { vm.inspections.newPhotoFile(id, item.id) }
                            pendingPath = file.path
                            pendingItem = item.id
                            runCatching { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)) }
                                .onFailure { file.delete(); pendingPath = null; vm.inspections.say("No camera app was found on this phone.") }
                        }
                    },
                    onRemovePhoto = { name -> scope.launch { vm.inspections.removePhoto(id, item.id, name) } },
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InspectionStep.entries.getOrNull(step.ordinal - 1)?.let { AppButton("Previous", onClick = { onStep(it) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f)) }
                val next = InspectionStep.entries.getOrNull(step.ordinal + 1)
                AppButton(if (next == null) "See result" else "Next step", onClick = { if (next == null) onBack() else onStep(next) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Running(g: GuidedProgress, onCancel: () -> Unit) {
    Spacer(Modifier.height(8.dp))
    Text(UnitText.localize(g.hint, LocalImperial.current), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
    LinearProgressIndicator(progress = { g.done }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(10.dp))
    AppButton("Cancel", onClick = onCancel, kind = ButtonKind.Secondary, compact = true)
}

@Composable
private fun GuidedCard(kind: GuidedKind, running: GuidedProgress?, free: Boolean, onCancel: () -> Unit, onStart: (GuidedKind) -> Unit) {
    val g = running?.takeIf { it.kind == kind }
    InstrumentCard(accent = if (g != null) AutoPilotColors.Green else null) {
        Text("Test: ${kind.title}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Small(kind.intro)
        if (g != null) Running(g, onCancel)
        else {
            Spacer(Modifier.height(10.dp))
            AppButton("Start test", onClick = { onStart(kind) }, enabled = free, compact = true)
        }
    }
}

/** Only for cars that can switch between petrol and gas, so it stays small. */
@Composable
private fun GasCard(running: GuidedProgress?, free: Boolean, onCancel: () -> Unit, onStart: (GuidedKind) -> Unit) {
    val g = running?.takeIf { it.kind == GuidedKind.PETROL_TRIM || it.kind == GuidedKind.GAS_TRIM }
    InstrumentCard(accent = if (g != null) AutoPilotColors.Green else null) {
        Text("Test: petrol and gas compared", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Small(g?.kind?.intro ?: "Only if the car also runs on CNG or LPG. Measure both fuels, a minute each, with a warm idling engine. A large difference points to the gas kit.")
        if (g != null) Running(g, onCancel)
        else {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("On petrol", onClick = { onStart(GuidedKind.PETROL_TRIM) }, enabled = free, compact = true)
                AppButton("On gas", onClick = { onStart(GuidedKind.GAS_TRIM) }, enabled = free, kind = ButtonKind.Secondary, compact = true)
            }
        }
    }
}

@Composable
private fun CarRow(c: Check, imperial: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(c.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Small(UnitText.localize(listOf(c.detail, c.action).filter { it.isNotBlank() }.joinToString(" "), imperial))
        }
        Spacer(Modifier.width(8.dp))
        StatusBadge(
            when {
                c.status == CheckStatus.PROBLEM && c.critical -> "Serious"
                c.status == CheckStatus.NOT_CHECKED -> "Waiting"
                c.status == CheckStatus.NOT_AVAILABLE -> "Not reported"
                else -> c.status.label
            },
            statusColor(c.status),
        )
    }
}

@Composable
private fun ItemCard(
    item: ChecklistItem,
    answer: Answer,
    photoFile: (String) -> File,
    onAnswer: (CheckStatus) -> Unit,
    onNote: (String) -> Unit,
    onPhoto: () -> Unit,
    onRemovePhoto: (String) -> Unit,
) {
    var noting by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    val imperial = LocalImperial.current
    InstrumentCard(accent = if (answer.status.judged) statusColor(answer.status) else null) {
        Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Small(item.how, Modifier.padding(top = 2.dp, bottom = 6.dp))
        OptionRow(item.good, CheckStatus.GOOD, answer.status, onAnswer)
        item.watch?.let { OptionRow(it, CheckStatus.WATCH, answer.status, onAnswer) }
        OptionRow(item.problem, CheckStatus.PROBLEM, answer.status, onAnswer)
        if (answer.status == CheckStatus.WATCH || answer.status == CheckStatus.PROBLEM) Small(UnitText.localize(item.action, imperial), Modifier.padding(top = 6.dp))
        if (answer.note.isNotBlank() && !noting) Small("Your note: ${answer.note}", Modifier.padding(top = 6.dp))
        if (noting) {
            var text by rememberSaveable(item.id) { mutableStateOf(answer.note) }
            OutlinedTextField(text, { text = it.take(300) }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            TextButton(onClick = { onNote(text.trim()); noting = false }) { Text("Save note") }
        }
        if (answer.photos.isNotEmpty()) {
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                answer.photos.forEach { name -> Thumb(photoFile(name), "Open photo of ${item.title}") { viewing = name } }
            }
        }
        if (!noting) Row {
            TextButton(onClick = { noting = true }) { Text(if (answer.note.isBlank()) "Add note" else "Edit note") }
            if (item.photo && answer.photos.size < 4) TextButton(onClick = onPhoto) { Text("Take photo") }
        }
    }
    viewing?.let { name ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(item.title) },
            text = { loadPhoto(photoFile(name), 1)?.let { Image(it, "Photo of ${item.title}", Modifier.fillMaxWidth()) } },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { viewing = null; onRemovePhoto(name) }) { Text("Delete photo", color = AutoPilotColors.Red) } },
        )
    }
}

@Composable
private fun OptionRow(label: String, value: CheckStatus, current: CheckStatus, onSelect: (CheckStatus) -> Unit) {
    val on = value == current
    val color = statusColor(value)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) color.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .selectable(selected = on, role = Role.RadioButton) { onSelect(value) }
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
        if (on) Small(value.label, color = color)
    }
}

/** Reads the picture off the main thread. */
@Composable
private fun loadPhoto(file: File, sample: Int): ImageBitmap? = produceState<ImageBitmap?>(null, file.path) {
    value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap() }
}.value

@Composable
private fun Thumb(file: File, label: String, onClick: () -> Unit) {
    val bmp = loadPhoto(file, 4)
    Box(Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)) {
        if (bmp != null) Image(bmp, label, Modifier.size(72.dp), contentScale = ContentScale.Crop)
    }
}
