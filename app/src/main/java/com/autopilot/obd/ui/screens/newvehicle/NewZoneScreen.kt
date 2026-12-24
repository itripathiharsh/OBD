package com.autopilot.obd.ui.screens.newvehicle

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.Answer
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.newvehicle.NewFuel
import com.autopilot.obd.newvehicle.NewItem
import com.autopilot.obd.newvehicle.NewJson
import com.autopilot.obd.newvehicle.NewLine
import com.autopilot.obd.newvehicle.NewReport
import com.autopilot.obd.newvehicle.NewScan
import com.autopilot.obd.newvehicle.ScanValues
import com.autopilot.obd.newvehicle.TestValues
import com.autopilot.obd.newvehicle.Zone
import com.autopilot.obd.newvehicle.report
import com.autopilot.obd.newvehicle.setup
import com.autopilot.obd.newvehicle.shownItems
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.i18n.tr
import com.autopilot.obd.ui.screens.inspection.InspectionList
import com.autopilot.obd.ui.screens.inspection.Small
import com.autopilot.obd.ui.screens.inspection.statusColor
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The checks of one place, in the order a person sees them. */
@Composable
fun NewZoneScreen(vm: AutoPilotViewModel, id: Long, zone: Zone, onBack: () -> Unit, onZone: (Zone) -> Unit, onEdit: () -> Unit, onConnect: () -> Unit) {
    val v = vm.newVehicleList.collectAsState().value?.firstOrNull { it.id == id }
    val message by vm.newVehicles.message.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val imperial = LocalImperial.current

    // The camera app may push this app out of memory, so the pending photo must survive that.
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingItem by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val path = pendingPath
        val item = pendingItem
        pendingPath = null
        pendingItem = null
        if (path != null && item != null) { if (taken) vm.keepNewVehiclePhoto(id, item, File(path)) else File(path).delete() }
    }
    if (v == null) {
        InspectionList { item { ScreenHeader("New vehicle check", onBack = onBack) } }
        return
    }
    val r = remember(v, com.autopilot.obd.ui.i18n.Lang.code) { v.report() }
    val answers = remember(v.answers) { NewJson.answers(v.answers) }
    val zones = r.zones(zone.visit)
    val at = zones.indexOf(zone)
    var removing by remember { mutableStateOf(false) }
    var read by rememberSaveable { mutableStateOf(false) }
    val understood = read || ScanValues.parse(v.scan) != null || TestValues.parse(v.tests).any

    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text(tr("Remove the scan and all tests?")) },
        text = { Text(tr("Everything read from the car is deleted from this check. Your own answers and photos stay. Use it when the wrong car was read.")) },
        confirmButton = { TextButton(onClick = { removing = false; scope.launch { vm.newVehicles.clearScan(id) } }) { Text(tr("Remove"), color = AutoPilotColors.Red) } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(tr("Keep")) } },
    )

    InspectionList {
        item { ScreenHeader(zone.label(r.kind), subtitle = tr("Step %1\$d of %2\$d").format(at + 1, zones.size) + " · " + v.title, onBack = onBack) }
        item { InstrumentCard(accent = AutoPilotColors.Brand) { Text(tr(zone.hint(r.kind)), style = MaterialTheme.typography.bodyLarge) } }
        message?.let { m -> item { StatePanel("Please note", m, accent = AutoPilotColors.Amber, icon = AppIcons.Alert) { TextButton(onClick = vm.newVehicles::clearMessage) { Text(tr("OK")) } } } }

        if (zone == Zone.IDENTITY) item { VinCard(v, onEdit) }
        if (zone == Zone.SCAN) {
            item { ScanCard(vm, v, understood, { read = true }, onConnect) }
            if (!v.scanRefused && (ScanValues.parse(v.scan) != null || TestValues.parse(v.tests).any)) item {
                InstrumentCard {
                    (ScanValues.parse(v.scan)?.atMs ?: TestValues.parse(v.tests).takeIf { it.any }?.atMs)?.let { at ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Small(tr("Read on %s").format(SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(at))) + if (v.isDemo) " · " + tr("Demo") else "", Modifier.weight(1f))
                            TextButton(onClick = { removing = true }) { Text(tr("Remove")) }
                        }
                    }
                    if (ScanValues.parse(v.scan) != null) r.zone(Zone.SCAN).filter { it.id.startsWith("scan.") }.forEach { ScanRow(it, imperial) }
                }
            }
        }
        if (v.setup.hasScan && !v.scanRefused && (zone == Zone.DRIVE || zone == Zone.SCAN && understood)) item { TestCards(vm, v, r, zone, onConnect) }
        if (zone == Zone.DRIVE && v.setup.hasScan && !v.scanRefused) item { SectionHeading("Check yourself") }
        if (zone == Zone.REPAIRS) {
            if (r.carried.isEmpty()) item { StatePanel("Nothing to check here", "No problem was written down on the first visit.", icon = AppIcons.Check) }
            else {
                val marks = NewJson.rechecks(v.rechecks)
                items(r.carried, key = { it.id }) { l -> RepairCard(r, l, marks[l.id]) { scope.launch { vm.newVehicles.recheck(id, l.id, it) } } }
            }
        } else {
            items(v.shownItems(answers).filter { it.zone == zone }, key = { it.id }) { item ->
                NewItemCard(
                    item, answers[item.id] ?: Answer(),
                    photoFile = { vm.newVehicles.photo(id, it) },
                    onAnswer = { s -> scope.launch { vm.newVehicles.answer(id, item.id) { it.copy(status = if (it.status == s) CheckStatus.NOT_CHECKED else s) } } },
                    onNote = { n -> scope.launch { vm.newVehicles.answer(id, item.id) { it.copy(note = n) } } },
                    onPhoto = {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) { vm.newVehicles.newPhotoFile(id, item.id) }
                            pendingPath = file.path
                            pendingItem = item.id
                            runCatching { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)) }
                                .onFailure { file.delete(); pendingPath = null; vm.newVehicles.say(tr("No camera app was found on this phone.")) }
                        }
                    },
                    onRemovePhoto = { name -> scope.launch { vm.newVehicles.removePhoto(id, item.id, name) } },
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                zones.getOrNull(at - 1)?.let { AppButton("Previous", onClick = { onZone(it) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f)) }
                val next = zones.getOrNull(at + 1)
                AppButton(if (next == null) tr("See result") else tr("Next: %s").format(tr(next.label(r.kind))), onClick = { if (next == null) onBack() else onZone(next) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun VinCard(v: NewVehicleEntity, onEdit: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(v.vin == null) }
    InstrumentCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CardTitle("Where is the VIN?")
                Small(v.vin?.let { "VIN $it" } ?: tr("Not typed yet. Type it from the vehicle, not from the papers."))
            }
            TextButton(onClick = onEdit) { Text(tr(if (v.vin == null) "Type it" else "Edit")) }
        }
        if (open) { Spacer(Modifier.height(8.dp)); VinPlaces(v.setup.kind) }
        TextButton(onClick = { open = !open }) { Text(tr(if (open) "Hide" else "Show the places")) }
    }
}

/** What a scan can and cannot say comes first. The scan button appears only after that was read. */
@Composable
private fun ScanCard(vm: AutoPilotViewModel, v: NewVehicleEntity, understood: Boolean, onRead: () -> Unit, onConnect: () -> Unit) {
    val scope = rememberCoroutineScope()
    val connection by vm.connectionState.collectAsState()
    val scanning by vm.newVehicles.scanning.collectAsState()
    val testing by vm.newVehicles.test.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdviceCard("Before you scan", NewScan.limits, accent = AutoPilotColors.Amber)
        InstrumentCard {
            when {
                v.scanRefused -> {
                    CardTitle("The dealer did not allow the adapter")
                    Small(tr("This is written in the report as \"not done\". It is not proof of a fault."))
                    Spacer(Modifier.height(10.dp))
                    AppButton("Undo", kind = ButtonKind.Secondary, compact = true, onClick = { scope.launch { vm.newVehicles.edit(v.id) { it.copy(scanRefused = false) } } })
                }
                !understood -> {
                    AppButton("I have read this", onClick = onRead, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { scope.launch { vm.newVehicles.edit(v.id) { it.copy(scanRefused = true) } } }) { Text(tr("The dealer refused")) }
                }
                connection != ConnectionState.CONNECTED -> {
                    CardTitle("Not connected")
                    Small(tr("Plug the adapter into this car, switch the ignition on, and connect."))
                    Spacer(Modifier.height(10.dp))
                    AppButton("Connect", icon = AppIcons.Plug, onClick = onConnect, compact = true)
                    TextButton(onClick = { scope.launch { vm.newVehicles.edit(v.id) { it.copy(scanRefused = true) } } }) { Text(tr("The dealer refused")) }
                }
                else -> {
                    CardTitle(if (v.setup.fuel in NewFuel.OWN_START) "1. Fault scan" else "Fault scan")
                    Small(tr(if (v.setup.fuel in NewFuel.OWN_START) "Ignition on, engine still off. Reads the fault codes, the VIN and the distance counters. Nothing is cleared." else "Switch the car on (ready to drive), but leave it parked. Reads the fault codes, the VIN and the counters. Nothing is cleared."))
                    Spacer(Modifier.height(10.dp))
                    AppButton(if (scanning) "Scanning…" else "Run scan", onClick = { vm.newVehicles.scan(v.id) }, enabled = !scanning && !testing.active, compact = true)
                }
            }
        }
    }
}

@Composable
internal fun ScanRow(l: NewLine, imperial: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(l.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Small(UnitText.localize(l.detail, imperial))
            if (l.action.isNotBlank()) Small(UnitText.localize(l.action, imperial))
        }
        Spacer(Modifier.width(8.dp))
        StatusBadge(tr(newStatusLabel(l)), statusColor(l.status))
    }
}

internal fun newStatusLabel(l: NewLine): String = when {
    l.fixed -> "Repaired"
    l.stops -> "Serious"
    l.status == CheckStatus.NOT_AVAILABLE -> if (l.fromCar) "Not reported" else "Does not apply"
    else -> l.status.label
}

@Composable
private fun RepairCard(r: NewReport, l: NewLine, mark: Boolean?, onMark: (Boolean?) -> Unit) {
    Column {
        IssueCard(r, l)
        Spacer(Modifier.height(6.dp))
        OptionRow(tr("Repaired or corrected, I have seen it"), "", AutoPilotColors.Green, mark == true) { onMark(if (mark == true) null else true) }
        OptionRow(tr("Still open"), "", AutoPilotColors.Red, mark == false) { onMark(if (mark == false) null else false) }
    }
}

@Composable
private fun NewItemCard(
    item: NewItem, answer: Answer, photoFile: (String) -> File, onAnswer: (CheckStatus) -> Unit,
    onNote: (String) -> Unit, onPhoto: () -> Unit, onRemovePhoto: (String) -> Unit,
) {
    var noting by rememberSaveable(item.id) { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    val imperial = LocalImperial.current
    val t = item.text
    fun words(s: String) = UnitText.localize(s, imperial)
    InstrumentCard(accent = if (answer.status.judged) statusColor(answer.status) else null) {
        Row(verticalAlignment = Alignment.Top) {
            Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (item.stop) StatusBadge(tr("STOP check"), AutoPilotColors.Red) else if (item.optional) StatusBadge(tr("Optional"), AutoPilotColors.TextTertiary)
        }
        Small(words(t.how), Modifier.padding(top = 2.dp, bottom = 6.dp))
        @Composable
        fun option(label: String, s: CheckStatus) = OptionRow(words(label), tr(s.label), statusColor(s), answer.status == s) { onAnswer(s) }
        option(t.good, CheckStatus.GOOD)
        t.watch?.let { option(it, CheckStatus.WATCH) }
        option(t.problem, CheckStatus.PROBLEM)
        if (item.mayNotApply) OptionRow(tr("Does not apply"), "", statusColor(CheckStatus.NOT_AVAILABLE), answer.status == CheckStatus.NOT_AVAILABLE) { onAnswer(CheckStatus.NOT_AVAILABLE) }
        if (answer.status == CheckStatus.WATCH || answer.status == CheckStatus.PROBLEM) Text(words(t.action), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium)
        if (answer.note.isNotBlank() && !noting) Small(tr("Your note: %s").format(answer.note), Modifier.padding(top = 6.dp))
        if (noting) {
            var text by rememberSaveable(item.id) { mutableStateOf(answer.note) }
            OutlinedTextField(text, { text = it.take(300) }, label = { Text(tr("Note")) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            TextButton(onClick = { onNote(text.trim()); noting = false }) { Text(tr("Save note")) }
        }
        if (answer.photos.isNotEmpty()) Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            answer.photos.forEach { name -> Thumb(photoFile(name), tr("Open photo")) { viewing = name } }
        }
        if (!noting) Row {
            TextButton(onClick = { noting = true }) { Text(tr(if (answer.note.isBlank()) "Add note" else "Edit note")) }
            if (item.photo && answer.photos.size < 4) TextButton(onClick = onPhoto) { Text(tr("Take photo")) }
        }
    }
    viewing?.let { name ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(t.title) },
            text = { loadPhoto(photoFile(name), 1)?.let { Image(it, t.title, Modifier.fillMaxWidth()) } },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text(tr("Close")) } },
            dismissButton = { TextButton(onClick = { viewing = null; onRemovePhoto(name) }) { Text(tr("Delete photo"), color = AutoPilotColors.Red) } },
        )
    }
}

@Composable
private fun OptionRow(label: String, state: String, color: Color, on: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) color.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .selectable(selected = on, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
        if (on && state.isNotEmpty()) Small(state, color = color)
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
