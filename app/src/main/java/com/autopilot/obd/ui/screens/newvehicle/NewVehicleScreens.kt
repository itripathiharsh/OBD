package com.autopilot.obd.ui.screens.newvehicle

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.newvehicle.DealerMessage
import com.autopilot.obd.newvehicle.Feature
import com.autopilot.obd.newvehicle.NewChecklist
import com.autopilot.obd.newvehicle.NewFuel
import com.autopilot.obd.newvehicle.NewLine
import com.autopilot.obd.newvehicle.NewReport
import com.autopilot.obd.newvehicle.NewSetup
import com.autopilot.obd.newvehicle.NewVerdict
import com.autopilot.obd.newvehicle.VehicleKind
import com.autopilot.obd.newvehicle.Visit
import com.autopilot.obd.newvehicle.Zone
import com.autopilot.obd.newvehicle.currentVisit
import com.autopilot.obd.newvehicle.place
import com.autopilot.obd.newvehicle.report
import com.autopilot.obd.newvehicle.setup
import com.autopilot.obd.newvehicle.with
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.SegmentedControl
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.i18n.tr
import com.autopilot.obd.ui.screens.inspection.InspectionList
import com.autopilot.obd.ui.screens.inspection.Small
import com.autopilot.obd.ui.screens.inspection.statusColor
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun verdictColor(v: NewVerdict): Color = when (v) {
    NewVerdict.REJECT -> AutoPilotColors.Red
    NewVerdict.AFTER_REPAIRS -> AutoPilotColors.Amber
    NewVerdict.ACCEPT -> AutoPilotColors.Green
    NewVerdict.NOT_FINISHED -> AutoPilotColors.TextTertiary
}

@Composable
internal fun CardTitle(text: String, modifier: Modifier = Modifier) = Text(tr(text), modifier, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

/** A card with a title and numbered or dotted lines of advice. */
@Composable
internal fun AdviceCard(title: String, lines: List<String>, numbered: Boolean = false, accent: Color? = null) {
    val imperial = LocalImperial.current
    InstrumentCard(accent = accent) {
        CardTitle(title)
        lines.forEachIndexed { i, s ->
            Row(Modifier.padding(top = 6.dp)) {
                Small(if (numbered) "${i + 1}." else "•", Modifier.width(if (numbered) 22.dp else 14.dp))
                Small(UnitText.localize(tr(s), imperial), Modifier.weight(1f))
            }
        }
    }
}

/** General advice, not tied to one check. Kept together so a test can prove it is translated. */
internal object NewAdvice {
    val rules = listOf(
        "Inspect it before registration and before the last payment. After registration it is much harder to refuse.",
        "Inspect the exact vehicle kept for you, by its VIN, not a display vehicle.",
        "Go in daylight, with the vehicle washed and dry, before accessories are fitted.",
        "Take 1 to 2 hours. Do not go on the delivery day, when everyone is in a hurry.",
        "Sign nothing until every problem is repaired or written down by the dealer.",
    )
    val wrong = listOf(
        "Take a photo and stay calm. A small mark can be written down with a date for the repair.",
        "A faulty part, an old tyre or a weak battery should be repaired or replaced before registration.",
        "For a serious problem, ask in writing for another vehicle or a refund.",
        "Write to the sales manager with the VIN, then to the maker's customer care.",
        "If that does not help, call the National Consumer Helpline: 1915. It helps to settle the matter, but it is not a court.",
    )
    val after = listOf(
        "First day: save the policy, invoice and roadside number on your phone.",
        "First week: look under the parked vehicle for leaks. Try everything again in rain or a wash.",
        "First 1,000 km: follow the owner's manual. Avoid full acceleration, high engine speed and long idling, and vary your speed.",
        "First service: go by date or km, whichever comes first. Report every noise and ask for a job card.",
        "Registration certificate: check name, address, numbers, fuel and lender when it arrives.",
    )
}

// ------------------------------------------------------------------ saved checks

@Composable
fun NewChecksScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onNew: () -> Unit, onOpen: (Long) -> Unit) {
    val all = vm.newVehicleList.collectAsState().value.orEmpty()
    InspectionList {
        item { ScreenHeader("New vehicle check", subtitle = "Inspect it before you accept it", onBack = onBack) }
        item {
            InstrumentCard(accent = AutoPilotColors.Brand) {
                CardTitle("Walk around it once, and miss nothing")
                Small(tr("For a new car or two-wheeler. Two visits: before registration, and on delivery day. You look and answer. With an OBD adapter the app also tests the engine of a car by itself. Works without internet."))
                Spacer(Modifier.height(12.dp))
                AppButton("New check", icon = AppIcons.Check, onClick = onNew)
            }
        }
        if (all.isNotEmpty()) {
            item { SectionHeading("Saved") }
            items(all, key = { it.id }) { v ->
                val r = remember(v, com.autopilot.obd.ui.i18n.Lang.code) { v.report() }
                InstrumentCard(accent = verdictColor(r.verdict), onClick = { onOpen(v.id) }) {
                    Text(v.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(tr(r.verdict.label), style = MaterialTheme.typography.bodyMedium, color = verdictColor(r.verdict), fontWeight = FontWeight.SemiBold)
                    val day = SimpleDateFormat("d MMM yyyy", androidx.compose.ui.platform.LocalConfiguration.current.locales[0]).format(Date(v.updatedAtMs))
                    Small(listOfNotNull(day, tr(r.visit.label), tr("%d%% done").format(r.progress), if (v.isDemo) tr("Demo") else null).joinToString(" · "))
                }
            }
        }
        item { AdviceCard("Five rules", NewAdvice.rules, numbered = true) }
    }
}

// ------------------------------------------------------------------ setup

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewSetupScreen(vm: AutoPilotViewModel, id: Long, onBack: () -> Unit, onSaved: (Long) -> Unit) {
    val all = vm.newVehicleList.collectAsState().value
    val old = all?.firstOrNull { it.id == id }
    if (all == null || (id != 0L && old == null)) {
        InspectionList { item { ScreenHeader("New vehicle check", onBack = onBack) } }
        return
    }
    val scope = rememberCoroutineScope()
    val start = remember { old?.setup ?: NewSetup() }
    var kind by rememberSaveable { mutableStateOf(start.kind) }
    var fuel by rememberSaveable { mutableStateOf(start.fuel) }
    var features by rememberSaveable { mutableStateOf(start.features.map { it.name }) }
    var quick by rememberSaveable { mutableStateOf(start.quick) }
    var title by rememberSaveable { mutableStateOf(old?.title.orEmpty()) }
    var vin by rememberSaveable { mutableStateOf(old?.vin.orEmpty()) }
    var km by rememberSaveable { mutableStateOf(old?.dashKm?.let { "%.0f".format(Locale.US, it) }.orEmpty()) }
    var dealer by rememberSaveable { mutableStateOf(old?.dealer.orEmpty()) }
    var places by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val setup = NewSetup(kind, fuel, features.map { Feature.valueOf(it) }.toSet(), quick)

    InspectionList {
        item { ScreenHeader(if (id == 0L) "New check" else "Details", subtitle = "You see only the checks that fit your vehicle", onBack = onBack) }
        item {
            InstrumentCard {
                CardTitle("What are you buying?")
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VehicleKind.entries.forEach { k -> FilterChip(tr(k.label), kind == k, { kind = k; if (fuel !in NewFuel.forKind(k)) fuel = NewFuel.PETROL }) }
                }
                CardTitle("Fuel", Modifier.padding(top = 16.dp))
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NewFuel.forKind(kind).forEach { f -> FilterChip(tr(f.label), fuel == f, { fuel = f }) }
                }
            }
        }
        item {
            InstrumentCard {
                CardTitle("What does your variant have?")
                Small(tr("Tick only what is on the maker's feature list. The rest stays hidden."), Modifier.padding(bottom = 4.dp))
                Feature.forKind(kind).forEach { f ->
                    val on = f.name in features
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox) { features = if (it) features + f.name else features - f.name },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Text(tr(f.label), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        item {
            InstrumentCard {
                CardTitle("How much time do you have?")
                Spacer(Modifier.height(8.dp))
                SegmentedControl(listOf(tr("Full check"), tr("10 minutes")), if (quick) 1 else 0, { quick = it == 1 })
                Small(
                    if (quick) tr("Only the %d most important checks, for when you are already at the dealer.").format(setup.items.size)
                    else tr("%d checks. Allow 1 to 2 hours. You can stop at any time and continue later.").format(setup.items.size),
                    Modifier.padding(top = 8.dp),
                )
            }
        }
        item {
            InstrumentCard {
                CardTitle("Your vehicle")
                Field(tr("Name, such as Red Nexon"), title) { title = it.take(40) }
                Field(tr("VIN (chassis number)"), vin, caps = true) { v -> vin = v.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(17) }
                vinHint(vin)?.let { Small(it, Modifier.padding(top = 4.dp), AutoPilotColors.Amber) }
                TextButton(onClick = { places = !places }) { Text(tr(if (places) "Hide" else "Where is the VIN?")) }
                if (places) VinPlaces(kind)
                Field(tr("Odometer, km"), km, number = true) { km = it.filter(Char::isDigit).take(6) }
                Field(tr("Dealer (optional)"), dealer) { dealer = it.take(60) }
                Small(tr("You can add these later. The VIN is printed on every photo in the PDF."), Modifier.padding(top = 8.dp))
            }
        }
        item {
            AppButton(if (id == 0L) "Start" else "Save", enabled = !saving, modifier = Modifier.fillMaxWidth(), onClick = {
                saving = true
                scope.launch {
                    fun fill(v: NewVehicleEntity) = v.with(setup).copy(
                        title = title.trim().ifEmpty { tr("My new vehicle") }, vin = vin.ifEmpty { null },
                        dashKm = km.toDoubleOrNull(), dealer = dealer.trim().ifEmpty { null },
                    )
                    val saved = if (id == 0L) vm.newVehicles.create(fill(NewVehicleEntity(createdAtMs = 0, updatedAtMs = 0, title = ""))) else { vm.newVehicles.edit(id, ::fill); id }
                    onSaved(saved)
                }
            })
        }
    }
}

/** Typing help only. A VIN is never rejected, because the plate is right and not the app. */
internal fun vinHint(vin: String): String? = when {
    vin.isEmpty() -> null
    vin.any { it in "IOQ" } -> tr("A VIN never has the letters I, O or Q. Look again for 1 or 0.")
    vin.length < 17 -> tr("%d of 17 characters.").format(vin.length)
    else -> null
}

@Composable
private fun Field(label: String, value: String, number: Boolean = false, caps: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (number) KeyboardType.Number else KeyboardType.Text, autoCorrectEnabled = !caps,
            capitalization = if (caps) KeyboardCapitalization.Characters else KeyboardCapitalization.Sentences,
        ),
    )
}

// ------------------------------------------------------------------ one check: result, map and zones

@Composable
fun NewCheckScreen(vm: AutoPilotViewModel, id: Long, onBack: () -> Unit, onEdit: () -> Unit, onZone: (Zone) -> Unit) {
    val v = vm.newVehicleList.collectAsState().value?.firstOrNull { it.id == id }
    val context = LocalContext.current
    val imperial = LocalImperial.current
    val scope = rememberCoroutineScope()
    val message by vm.newVehicles.message.collectAsState()
    val reportMessage by vm.reportMessage.collectAsState()
    var deleting by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var sending by rememberSaveable { mutableStateOf(false) }
    if (v == null) {
        InspectionList { item { ScreenHeader("New vehicle check", onBack = onBack) } }
        return
    }
    val r = remember(v, com.autopilot.obd.ui.i18n.Lang.code) { v.report() }
    val setup = v.setup

    InspectionList {
        item {
            ScreenHeader(v.title, onBack = onBack, subtitle = if (v.isDemo) "Demo car: not a real check"
            else listOfNotNull(tr(setup.kind.label), tr(setup.fuel.label), if (setup.quick) tr("10 minutes") else null).joinToString(" · "))
        }
        message?.let { m -> item { StatePanel("Please note", m, accent = AutoPilotColors.Amber, icon = AppIcons.Alert) { TextButton(onClick = vm.newVehicles::clearMessage) { Text(tr("OK")) } } } }
        item {
            SegmentedControl(Visit.entries.map { tr(it.label) }, v.currentVisit.ordinal, { n -> scope.launch { vm.newVehicles.edit(id) { it.copy(visit = Visit.entries[n].name) } } })
        }
        item { ResultCard(r) }
        if (setup.hasScan && r.visit == Visit.FIRST && !v.scanRefused) item { EngineTestCard(v, onZone) }
        if (v.vin == null) item {
            StatePanel("Add the VIN", "It proves which vehicle you inspected, and it is printed on every photo in the PDF.", accent = AutoPilotColors.Amber, icon = AppIcons.Info) {
                AppButton("Add details", onClick = onEdit, compact = true)
            }
        } else item {
            InstrumentCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        CardTitle("VIN ${v.vin}")
                        Small(listOfNotNull(v.dashKm?.let { UnitText.localize("%,.0f km".format(it), imperial) }, v.dealer).joinToString(" · ").ifEmpty { tr("No odometer entered") })
                    }
                    TextButton(onClick = onEdit) { Text(tr("Edit")) }
                }
            }
        }
        if (r.visit == Visit.FIRST) item {
            InstrumentCard {
                CardTitle("Your walk around it")
                Small(tr("Tap a place to open its checks."), Modifier.padding(bottom = 10.dp))
                WalkMap(r, onZone)
            }
        }
        item { SectionHeading("Steps") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                r.zones(r.visit).forEachIndexed { n, z ->
                    val s = zoneState(r, z)
                    InstrumentCard(onClick = { onZone(z) }, contentPadding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${n + 1}. ${tr(z.label(r.kind))}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            val open = r.zone(z).count { it.open }
                            StatusBadge(
                                when {
                                    z == Zone.SCAN && v.scanRefused -> tr("Refused by dealer")
                                    z != Zone.REPAIRS && open > 0 -> tr("%d open").format(open)
                                    z == Zone.SCAN && s.done == 0 -> tr("Optional")
                                    s.finished -> tr("Done")
                                    else -> tr("%1\$d of %2\$d").format(s.done, s.total)
                                },
                                if (z == Zone.SCAN && v.scanRefused) AutoPilotColors.TextTertiary else s.color,
                            )
                        }
                    }
                }
            }
        }
        val issues = r.issues
        if (issues.isNotEmpty()) {
            item { SectionHeading("Open problems") }
            item { AppButton("Send to dealer", icon = AppIcons.Share, onClick = { sending = true }, modifier = Modifier.fillMaxWidth()) }
            items(issues, key = { "issue-${it.id}" }) { l -> IssueCard(r, l) }
            item { AdviceCard("If something is wrong", NewAdvice.wrong, numbered = true, accent = AutoPilotColors.Amber) }
        }
        val unknown = r.unchecked
        if (unknown.isNotEmpty()) item {
            InstrumentCard {
                CardTitle(tr("Not checked: %d").format(unknown.size))
                Small(tr("Unknown, not good:") + " " + unknown.groupBy { it.zone }.entries.joinToString(" · ") { (z, l) -> "${tr(z.label(r.kind))} ${l.size}" })
            }
        }
        if (r.visit == Visit.DELIVERY) item { AdviceCard("After delivery", NewAdvice.after) }
        item { AdviceCard("Never covered by this check", NewChecklist.neverCovered) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (exporting) "Preparing…" else "Share PDF", icon = AppIcons.Share, enabled = !exporting, modifier = Modifier.weight(1f), onClick = {
                    exporting = true
                    vm.exportNewVehicle(v) { file -> exporting = false; if (file != null) vm.shareReport(file, context, tr("Share PDF")) }
                })
                AppButton("Delete", icon = AppIcons.Trash, kind = ButtonKind.Danger, onClick = { deleting = true }, modifier = Modifier.weight(1f))
            }
            Small(tr("The PDF has the VIN and your photos in it, each photo with date, time and VIN. This is general advice: the owner's manual and a mechanic you trust come first."), Modifier.padding(top = 8.dp))
            reportMessage?.let { Small(it, Modifier.padding(top = 4.dp)) }
        }
    }

    if (sending) SendDialog(v, r, vm) { sending = false }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(tr("Delete this check?")) },
        text = { Text(tr("\"%s\" and its photos will be removed from this phone. This cannot be undone.").format(v.title)) },
        confirmButton = { TextButton(onClick = { deleting = false; vm.deleteNewVehicle(id); onBack() }) { Text(tr("Delete"), color = AutoPilotColors.Red) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(tr("Keep")) } },
    )
}

@Composable
private fun ResultCard(r: NewReport) {
    val color = verdictColor(r.verdict)
    InstrumentCard(accent = color) {
        Text(tr(r.verdict.label), style = MaterialTheme.typography.headlineSmall, color = color, fontWeight = FontWeight.SemiBold)
        Text(tr(r.advice), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(progress = { r.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = color)
        val serious = r.issues.count { it.stops }
        Small(
            listOfNotNull(tr("%d%% done").format(r.progress), tr("%d open").format(r.issues.size), if (serious > 0) tr("%d serious").format(serious) else null).joinToString(" · "),
            Modifier.padding(top = 6.dp),
        )
        if (r.quick) Small(tr("This is the 10-minute version. Many checks were left out."), Modifier.padding(top = 4.dp), AutoPilotColors.Amber)
        if (r.verdict != NewVerdict.NOT_FINISHED && r.unchecked.isNotEmpty()) Small(tr("%d checks were not done.").format(r.unchecked.size), Modifier.padding(top = 4.dp), AutoPilotColors.Amber)
    }
}

@Composable
internal fun IssueCard(r: NewReport, l: NewLine) {
    val imperial = LocalImperial.current
    InstrumentCard(accent = if (l.stops) AutoPilotColors.Red else statusColor(l.status)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(r.place(l), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            StatusBadge(tr(if (l.stops) "Serious" else if (l.status == CheckStatus.PROBLEM) "Problem" else "Attention"), statusColor(l.status))
        }
        Text(UnitText.localize(l.detail, imperial), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        if (l.action.isNotBlank()) Small(UnitText.localize(l.action, imperial), Modifier.padding(top = 4.dp))
        if (l.note.isNotBlank()) Small(tr("Your note: %s").format(l.note), Modifier.padding(top = 4.dp))
        if (l.fromCar) Small(tr("Read by the scan"), Modifier.padding(top = 6.dp), AutoPilotColors.TextTertiary)
    }
}

/** The buyer always reads the message first. The phone's own share sheet then sends it. */
@Composable
private fun SendDialog(v: NewVehicleEntity, r: NewReport, vm: AutoPilotViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf(DealerMessage.text(v, r)) }
    val photos = remember { r.issues.flatMap { it.photos } }
    var withPhotos by rememberSaveable { mutableStateOf(photos.isNotEmpty()) }
    var copied by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("Message to the dealer")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Small(tr("Read it and change what you like. You choose where it is sent."), Modifier.padding(bottom = 8.dp))
                OutlinedTextField(text, { text = it; copied = false }, Modifier.fillMaxWidth())
                if (photos.isNotEmpty()) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(withPhotos, role = Role.Checkbox) { withPhotos = it }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(withPhotos, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text(tr("Add photos (%d), with date, time and VIN").format(photos.size), style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("message", text))
                    copied = true
                }) { Text(tr(if (copied) "Copied" else "Copy text")) }
            }
        },
        confirmButton = { TextButton(onClick = { vm.shareWithDealer(v, text, if (withPhotos) photos else emptyList(), context); onClose() }) { Text(tr("Choose app")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("Cancel")) } },
    )
}
