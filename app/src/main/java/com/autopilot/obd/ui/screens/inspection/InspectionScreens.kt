package com.autopilot.obd.ui.screens.inspection

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autopilot.obd.database.entities.InspectionEntity
import com.autopilot.obd.inspection.Check
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.Checklist
import com.autopilot.obd.inspection.InspectionStep
import com.autopilot.obd.inspection.Section
import com.autopilot.obd.inspection.Verdict
import com.autopilot.obd.inspection.report
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.ui.screens.garage.ScoreRing
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun verdictColor(v: Verdict): Color = when (v) {
    Verdict.AVOID -> AutoPilotColors.Red
    Verdict.NEGOTIATE -> AutoPilotColors.Amber
    Verdict.LOOKS_GOOD -> AutoPilotColors.Green
    Verdict.NOT_FINISHED -> AutoPilotColors.TextTertiary
}

internal fun statusColor(s: CheckStatus): Color = when (s) {
    CheckStatus.GOOD -> AutoPilotColors.Green
    CheckStatus.WATCH -> AutoPilotColors.Amber
    CheckStatus.PROBLEM -> AutoPilotColors.Red
    else -> AutoPilotColors.TextTertiary
}

@Composable
internal fun InspectionList(content: LazyListScope.() -> Unit) = LazyColumn(
    // Text fields near the bottom must stay reachable above the keyboard.
    Modifier.fillMaxSize().imePadding(),
    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

@Composable
internal fun Small(text: String, modifier: Modifier = Modifier, color: Color = AutoPilotColors.TextSecondary) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = color)

// ------------------------------------------------------------------ saved inspections

@Composable
fun InspectionsScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit, onCompare: (List<Long>) -> Unit) {
    val all by vm.inspectionList.collectAsState()
    val scope = rememberCoroutineScope()
    var picking by rememberSaveable { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<Long>()) }

    InspectionList {
        item { ScreenHeader("Used-car check", subtitle = "Inspect a car before you buy it", onBack = onBack) }
        item {
            InstrumentCard(accent = AutoPilotColors.Brand) {
                Text("A guided check in 8 steps, about 45 minutes", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Small("The adapter reads the engine and battery. You check the papers, body, tyres, cabin and the drive. You can stop at any time and continue later.")
                Spacer(Modifier.height(12.dp))
                AppButton("New inspection", icon = AppIcons.Car, onClick = { scope.launch { onOpen(vm.inspections.create("Car ${all.size + 1}")) } })
            }
        }
        if (all.isEmpty()) {
            item { StatePanel("No inspections yet", "Papers, body, tyres and cabin can be checked without an adapter.", icon = AppIcons.Info) }
        } else {
            item {
                SectionHeading("Saved") {
                    if (all.size > 1) TextButton(onClick = { picking = !picking; picked = emptySet() }) { Text(if (picking) "Cancel" else "Compare") }
                }
            }
            if (picking) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Small("Choose 2 or 3 cars.", Modifier.weight(1f))
                    AppButton("Compare ${picked.size}", onClick = { onCompare(picked.toList()) }, enabled = picked.size in 2..3, compact = true)
                }
            }
            items(all, key = { it.id }) { i ->
                val r = remember(i) { i.report() }
                val selected = i.id in picked
                InstrumentCard(
                    accent = if (picking && selected) AutoPilotColors.Brand else null,
                    onClick = { if (!picking) onOpen(i.id) else picked = if (selected) picked - i.id else if (picked.size < 3) picked + i.id else picked },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ScoreRing(r.score)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(i.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(r.verdict.label, style = MaterialTheme.typography.bodyMedium, color = verdictColor(r.verdict))
                            Small(SimpleDateFormat("d MMM yyyy", androidx.compose.ui.platform.LocalConfiguration.current.locales[0]).format(Date(i.updatedAtMs)) + " · ${r.progress}% done" + if (i.isDemo) " · Demo" else "")
                        }
                        if (picking) StatusBadge(if (selected) "Chosen" else "Choose", if (selected) AutoPilotColors.Brand else AutoPilotColors.TextTertiary)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ one inspection: result and steps

@Composable
fun InspectionScreen(vm: AutoPilotViewModel, id: Long, onBack: () -> Unit, onStep: (InspectionStep) -> Unit) {
    val all by vm.inspectionList.collectAsState()
    val i = all.firstOrNull { it.id == id }
    val context = LocalContext.current
    val imperial = LocalImperial.current
    var deleting by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    val reportMessage by vm.reportMessage.collectAsState()

    if (i == null) {
        InspectionList { item { ScreenHeader("Inspection", onBack = onBack) } }
        return
    }
    val r = remember(i) { i.report() }

    InspectionList {
        item { ScreenHeader(i.title, subtitle = if (i.isDemo) "Demo car: not a real inspection" else "Used-car inspection", onBack = onBack) }
        item {
            InstrumentCard(accent = verdictColor(r.verdict)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreRing(r.score, diameter = 84)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.verdict.label, style = MaterialTheme.typography.titleLarge, color = verdictColor(r.verdict), fontWeight = FontWeight.SemiBold)
                        Small("${r.progress}% of the checks done")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(r.verdict.advice, style = MaterialTheme.typography.bodyMedium)
                if (r.leftOut.isNotEmpty()) Small("Not in the score, too few checks: ${r.leftOut.joinToString { it.label }}.", Modifier.padding(top = 6.dp))
                if (r.score == null) Small("No total score until every main area has enough checks.", Modifier.padding(top = 6.dp))
            }
        }
        item { DetailsCard(vm, i) }
        item { SectionHeading("Steps") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InspectionStep.entries.forEach { step ->
                    val open = r.stepOpen(step)
                    val total = r.stepTotal(step)
                    InstrumentCard(onClick = { onStep(step) }, contentPadding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${step.ordinal + 1}. ${step.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Small(if (step.usesCar) "Uses the adapter" else "No adapter needed")
                            }
                            StatusBadge(if (open == 0) "Done" else "${total - open} of $total", if (open == 0) AutoPilotColors.Green else if (open == total) AutoPilotColors.TextTertiary else AutoPilotColors.Blue)
                        }
                    }
                }
            }
        }
        item { SectionHeading("Scores") }
        item {
            InstrumentCard {
                r.sections.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.section.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Small("${s.judged} of ${s.total} checked")
                        }
                        val c = if (s.score == null) AutoPilotColors.TextTertiary else if (s.score >= 80) AutoPilotColors.Green else if (s.score >= 60) AutoPilotColors.Amber else AutoPilotColors.Red
                        StatusBadge(s.score?.toString() ?: "Too few checks", c)
                    }
                }
            }
        }
        val act = r.problems + r.warnings
        if (act.isNotEmpty()) {
            item { SectionHeading("What to act on") }
            items(act, key = { "act-${it.id}" }) { c -> CheckCard(c, imperial) }
        }
        val unknown = r.open
        if (unknown.isNotEmpty()) item {
            InstrumentCard {
                Text("Not checked: ${unknown.size}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Small("Unknown, not good: " + unknown.take(6).joinToString { it.title } + if (unknown.size > 6) " and ${unknown.size - 6} more." else ".")
            }
        }
        item {
            InstrumentCard {
                Text("Never covered by this check", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Checklist.neverCovered.forEach { Small("• $it", Modifier.padding(top = 4.dp)) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (exporting) "Preparing…" else "Share PDF", icon = AppIcons.Share, enabled = !exporting, modifier = Modifier.weight(1f), onClick = {
                    exporting = true
                    vm.exportInspection(i) { file -> exporting = false; if (file != null) vm.shareReport(file, context, "Share inspection") }
                })
                AppButton("Delete", icon = AppIcons.Trash, kind = ButtonKind.Danger, onClick = { deleting = true }, modifier = Modifier.weight(1f))
            }
            Small("The PDF contains the registration and chassis number. Share it only with people who need it.", Modifier.padding(top = 8.dp))
            reportMessage?.let { Small(it, Modifier.padding(top = 4.dp)) }
        }
    }

    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this inspection?") },
        text = { Text("\"${i.title}\" and its photos will be removed from this phone. This cannot be undone.") },
        confirmButton = { TextButton(onClick = { deleting = false; vm.deleteInspection(id); onBack() }) { Text("Delete", color = AutoPilotColors.Red) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Keep") } },
    )
}

@Composable
internal fun CheckCard(c: Check, imperial: Boolean) {
    InstrumentCard(accent = statusColor(c.status)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(c.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            StatusBadge(if (c.critical && c.status == CheckStatus.PROBLEM) "Serious" else c.status.label, statusColor(c.status))
        }
        if (c.detail.isNotBlank()) Text(UnitText.localize(c.detail, imperial), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        if (c.action.isNotBlank()) Small(UnitText.localize(c.action, imperial), Modifier.padding(top = 4.dp))
        if (c.note.isNotBlank()) Small("Your note: ${c.note}", Modifier.padding(top = 4.dp))
        Small(c.source.label, Modifier.padding(top = 6.dp), AutoPilotColors.TextTertiary)
    }
}

@Composable
private fun DetailsCard(vm: AutoPilotViewModel, i: InspectionEntity) {
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable(i.id) { mutableStateOf(listOf(i.dashKm, i.registration, i.paperVin, i.year, i.gearbox, i.askingPrice).all { it == null }) }
    InstrumentCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Car details", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!editing) TextButton(onClick = { editing = true }) { Text("Edit") }
        }
        if (!editing) {
            Small(
                listOfNotNull(
                    i.registration, i.year?.toString(), i.dashKm?.let { "%,.0f km".format(it) },
                    i.gearbox?.let { if (it == "MANUAL") "Manual" else "Automatic" }, i.askingPrice?.let { "Asking %,.0f".format(it) },
                ).joinToString(" · ").ifEmpty { "Nothing entered." },
            )
            return@InstrumentCard
        }
        var title by rememberSaveable { mutableStateOf(i.title) }
        var reg by rememberSaveable { mutableStateOf(i.registration.orEmpty()) }
        var year by rememberSaveable { mutableStateOf(i.year?.toString().orEmpty()) }
        var km by rememberSaveable { mutableStateOf(i.dashKm?.let { "%.0f".format(Locale.US, it) }.orEmpty()) }
        var vin by rememberSaveable { mutableStateOf(i.paperVin.orEmpty()) }
        var price by rememberSaveable { mutableStateOf(i.askingPrice?.let { "%.0f".format(Locale.US, it) }.orEmpty()) }
        // Only what was saved for this car. Another car's profile must not fill it in.
        var gearbox by rememberSaveable { mutableStateOf(i.gearbox) }
        Small("The kilometres and the chassis number are compared with what the car's computer reports.")
        Field("Name, such as White Swift", title) { title = it.take(40) }
        Field("Registration number", reg, caps = true) { reg = it.take(16) }
        Field("Kilometres on the dashboard", km, number = true) { km = it.filter(Char::isDigit).take(7) }
        Field("Chassis number from the RC, or its end", vin, caps = true) { vin = it.take(24) }
        Field("Year of manufacture", year, number = true) { year = it.filter(Char::isDigit).take(4) }
        Field("Asking price (optional)", price, number = true) { price = it.filter(Char::isDigit).take(10) }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip("Manual", gearbox == "MANUAL", { gearbox = "MANUAL" })
            FilterChip("Automatic", gearbox == "AUTOMATIC", { gearbox = "AUTOMATIC" })
        }
        Spacer(Modifier.height(12.dp))
        AppButton("Save details", compact = true, onClick = {
            editing = false
            scope.launch {
                vm.inspections.updateDetails(i.id) {
                    it.copy(
                        title = title.trim().ifEmpty { it.title }, registration = reg.trim().uppercase().ifEmpty { null },
                        year = year.toIntOrNull()?.takeIf { y -> y in 1980..2100 }, dashKm = km.toDoubleOrNull()?.takeIf { v -> v > 0 },
                        paperVin = vin.trim().uppercase().ifEmpty { null }, askingPrice = price.toDoubleOrNull()?.takeIf { v -> v > 0 }, gearbox = gearbox,
                    )
                }
            }
        })
    }
}

@Composable
private fun Field(label: String, value: String, number: Boolean = false, caps: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (number) KeyboardType.Number else KeyboardType.Text,
            capitalization = if (caps) KeyboardCapitalization.Characters else KeyboardCapitalization.Sentences,
        ),
    )
}

// ------------------------------------------------------------------ compare

@Composable
fun InspectionCompareScreen(vm: AutoPilotViewModel, ids: List<Long>, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val all by vm.inspectionList.collectAsState()
    val cars = ids.mapNotNull { id -> all.firstOrNull { it.id == id } }
    val reports = remember(cars) { cars.map { it.report() } }
    InspectionList {
        item { ScreenHeader("Compare", subtitle = "Side by side", onBack = onBack) }
        if (cars.isEmpty()) return@InspectionList
        if (reports.any { it.score == null }) item {
            StatePanel("Not a fair comparison yet", "At least one inspection is unfinished, so it has no total score.", accent = AutoPilotColors.Amber, icon = AppIcons.Alert)
        }
        item {
            InstrumentCard {
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    CompareRow("", cars.map { it.title to null }, bold = true)
                    CompareRow("Result", reports.map { it.verdict.label to verdictColor(it.verdict) })
                    CompareRow("Total", reports.map { (it.score?.toString() ?: "–") to null }, bold = true)
                    Section.entries.forEach { s -> CompareRow(s.label, reports.map { r -> (r.sections.first { it.section == s }.score?.toString() ?: "–") to null }) }
                    CompareRow("Problems", reports.map { it.problems.size.toString() to if (it.problems.isEmpty()) null else AutoPilotColors.Red })
                    CompareRow("Attention", reports.map { it.warnings.size.toString() to null })
                    CompareRow("Checks done", reports.map { "${it.progress}%" to null })
                    CompareRow("Kilometres", cars.map { c -> (c.dashKm?.let { "%,.0f".format(it) } ?: "–") to null })
                    CompareRow("Year", cars.map { (it.year?.toString() ?: "–") to null })
                    CompareRow("Asking price", cars.map { c -> (c.askingPrice?.let { "%,.0f".format(it) } ?: "–") to null })
                }
            }
        }
        items(cars, key = { it.id }) { c -> AppButton("Open ${c.title}", onClick = { onOpen(c.id) }, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun CompareRow(label: String, values: List<Pair<String, Color?>>, bold: Boolean = false) {
    Row(Modifier.padding(vertical = 7.dp)) {
        Small(label, Modifier.width(120.dp).padding(end = 8.dp))
        values.forEach { (text, color) ->
            Text(
                text, Modifier.width(100.dp).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, color = color ?: MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
