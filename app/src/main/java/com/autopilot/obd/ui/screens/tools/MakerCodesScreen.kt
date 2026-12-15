package com.autopilot.obd.ui.screens.tools

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.makercodes.MakerCode
import com.autopilot.obd.makercodes.MakerCodeRules
import com.autopilot.obd.makercodes.MakerResult
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Values that only one maker's cars know. The codes come from the user; the app reads and decodes them. */
@Composable
fun MakerCodesScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onConnect: () -> Unit) {
    val capability by vm.capability.collectAsState()
    val codes by vm.makerCodes.codes.collectAsState()
    val results by vm.makerResults.collectAsState()
    val reading by vm.makerReading.collectAsState()
    val connected = vm.connectionState.collectAsState().value == ConnectionState.CONNECTED
    val cars = remember(codes) { codes.map { it.car }.distinct().sorted() }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val car = picked?.takeIf { it in cars } ?: cars.firstOrNull()
    val shown = codes.filter { it.car == car }
    // "" opens an empty form.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingCar by rememberSaveable { mutableStateOf(false) }
    var importText by remember { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { s ->
                        // A code list is a few kilobytes. Anything huge was picked by mistake.
                        val bytes = ByteArray(MAX_FILE + 1)
                        var n = 0
                        while (n < bytes.size) { val r = s.read(bytes, n, bytes.size - n); if (r < 0) break; n += r }
                        if (n > MAX_FILE) null else String(bytes, 0, n)
                    }
                }.getOrNull()
            }
            if (text == null) note = "This file could not be read as a code list." else importText = text
        }
    }

    editing?.let { id ->
        CodeForm(
            old = codes.firstOrNull { it.id == id }, car = car.orEmpty(), onClose = { editing = null },
            onSave = { vm.saveMakerCodes(listOf(it)); picked = it.car; editing = null },
            onDelete = { vm.deleteMakerCode(id); editing = null },
        )
        return
    }

    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Maker codes", subtitle = "Extra values for any make, with your own codes", onBack = onBack) }
        item {
            InstrumentCard(accent = AutoPilotColors.Brand) {
                Text("Every maker has private codes, for example for gearbox temperature or the real mileage. They are not public, so this app has none built in. Add codes you have, or import a Torque code file (CSV).", style = MaterialTheme.typography.bodyMedium)
                Small("A code from another model can show a wrong number. Trust a value only if it makes sense, and set a good range only if you know it. The app only reads; it blocks codes that write.", Modifier.padding(top = 6.dp))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Add code", onClick = { editing = "" }, compact = true)
                AppButton("Import file", onClick = { open.launch(arrayOf("*/*")) }, kind = ButtonKind.Secondary, compact = true)
            }
        }
        note?.let { n -> item { StatePanel("Please note", n, accent = AutoPilotColors.Amber, icon = AppIcons.Alert) { TextButton(onClick = { note = null }) { Text("OK") } } } }

        if (cars.isNotEmpty()) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    cars.forEach { c -> FilterChip(c, c == car, { picked = c }) }
                }
            }
            item {
                if (!connected) StatePanel("Not connected", "Connect the adapter to read these values.", icon = AppIcons.Plug) { AppButton("Connect", onClick = onConnect, compact = true) }
                else AppButton(if (reading) "Reading…" else "Read from the car", onClick = { vm.readMakerCodes(shown) }, enabled = !reading && capability?.allows(com.autopilot.obd.obd.services.AdapterCapability.Feature.MAKER_CODES) != false, modifier = Modifier.fillMaxWidth())
            }
            if (connected) item { com.autopilot.obd.ui.screens.connection.AdapterFeatureNote(vm, com.autopilot.obd.obd.services.AdapterCapability.Feature.MAKER_CODES) }
            items(shown, key = { it.id }) { c -> CodeCard(c, results[c.id]) { editing = c.id } }
            item { TextButton(onClick = { deletingCar = true }) { Text("Delete all codes of $car", color = AutoPilotColors.Red) } }
        }
    }

    if (deletingCar && car != null) AlertDialog(
        onDismissRequest = { deletingCar = false },
        title = { Text("Delete ${shown.size} codes?") },
        text = { Text("All codes of $car are removed from this phone. This cannot be undone.") },
        confirmButton = { TextButton(onClick = { vm.deleteMakerCar(car); deletingCar = false }) { Text("Delete", color = AutoPilotColors.Red) } },
        dismissButton = { TextButton(onClick = { deletingCar = false }) { Text("Cancel") } },
    )
    importText?.let { text ->
        var name by remember { mutableStateOf(car.orEmpty()) }
        AlertDialog(
            onDismissRequest = { importText = null },
            title = { Text("Import codes") },
            text = { OutlinedTextField(name, { name = it.take(40) }, label = { Text("Which car are they for?") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val r = MakerCodeRules.importCsv(text, name.trim())
                    vm.saveMakerCodes(r.codes)
                    if (r.codes.isNotEmpty()) picked = name.trim()
                    note = buildString {
                        append(if (r.codes.isEmpty()) "No usable code was found in this file." else "${r.codes.size} codes imported.")
                        if (r.refused.isNotEmpty()) append(" ${r.refused.size} left out: " + r.refused.take(3).joinToString(" ") + if (r.refused.size > 3) " …" else "")
                    }
                    importText = null
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { importText = null }) { Text("Cancel") } },
        )
    }
}

private const val MAX_FILE = 500_000

@Composable
private fun Small(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)

private fun number(v: Double): String = (if (v == Math.rint(v) && kotlin.math.abs(v) < 1e12) "%,.0f" else "%,.2f").format(v)

@Composable
private fun CodeCard(c: MakerCode, r: MakerResult?, onEdit: () -> Unit) {
    val fine = (r as? MakerResult.Value)?.let { MakerCodeRules.inRange(c, it.value) }
    InstrumentCard(onClick = onEdit, accent = when (fine) { true -> AutoPilotColors.Green; false -> AutoPilotColors.Red; null -> null }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Small(listOf(c.header, c.request).filter { it.isNotEmpty() }.joinToString(" · "))
            }
            if (r is MakerResult.Value) Text("${number(r.value)} ${c.unit}".trim(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        when (r) {
            null -> Small("Not read yet", Modifier.padding(top = 4.dp))
            is MakerResult.Failed -> Small(r.reason, Modifier.padding(top = 4.dp))
            is MakerResult.Value -> Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                when (fine) {
                    true -> StatusBadge("In your range", AutoPilotColors.Green)
                    false -> StatusBadge("Outside your range", AutoPilotColors.Red)
                    null -> StatusBadge("No range set, not judged", AutoPilotColors.TextTertiary)
                }
                Spacer(Modifier.width(8.dp))
                Small("Raw: ${r.raw.take(40)}", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CodeForm(old: MakerCode?, car: String, onClose: () -> Unit, onSave: (MakerCode) -> Unit, onDelete: () -> Unit) {
    @Composable fun field(start: String) = rememberSaveable { mutableStateOf(start) }
    fun Double?.text() = this?.let { if (it == Math.rint(it)) it.toLong().toString() else it.toString() }.orEmpty()
    var forCar by field(old?.car ?: car)
    var name by field(old?.name.orEmpty())
    var request by field(old?.request.orEmpty())
    var header by field(old?.header ?: "7E0")
    var reply by field(old?.reply.orEmpty())
    var formula by field(old?.formula.orEmpty())
    var unit by field(old?.unit.orEmpty())
    var low by field(old?.low.text())
    var high by field(old?.high.text())
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onClose)
    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        fun input(label: String, value: () -> String, hint: String?, set: (String) -> Unit) = item(key = label) {
            OutlinedTextField(
                value(), { set(it.take(120)); error = null }, label = { Text(label) }, supportingText = hint?.let { { Text(it) } }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        item { ScreenHeader(if (old == null) "Add a code" else "Change code", onBack = onClose) }
        input("Car", { forCar }, "For example: Creta 2021 diesel") { forCar = it }
        input("Name", { name }, "For example: Gearbox temperature") { name = it }
        input("Code", { request }, "Service and identifier, like 221F40") { request = it }
        input("Control unit address", { header }, "7E0 is usually the engine, 7E1 the gearbox. Empty: all.") { header = it }
        input("Formula", { formula }, "A is the first byte: A-40, or (A*256+B)/10") { formula = it }
        input("Unit", { unit }, "Optional") { unit = it }
        input("Good from", { low }, null) { low = it }
        input("Good up to", { high }, "Leave both empty if you do not know the good range.") { high = it }
        input("Reply address", { reply }, "Only if your source gives one") { reply = it }
        error?.let { e -> item { Text(e, color = AutoPilotColors.Red, style = MaterialTheme.typography.bodyMedium) } }
        item {
            AppButton("Save code", modifier = Modifier.fillMaxWidth(), onClick = {
                fun num(t: String) = t.trim().replace(',', '.').takeIf { it.isNotEmpty() }
                val badNumber = listOf(low, high).any { num(it) != null && num(it)!!.toDoubleOrNull() == null }
                val c = MakerCode(
                    id = old?.id ?: java.util.UUID.randomUUID().toString(), car = forCar.trim(), name = name.trim(), request = MakerCodeRules.clean(request),
                    header = MakerCodeRules.clean(header), reply = MakerCodeRules.clean(reply), formula = formula.trim(), unit = unit.trim().take(12),
                    low = num(low)?.toDoubleOrNull(), high = num(high)?.toDoubleOrNull(),
                )
                error = if (badNumber) "The good range must be numbers." else MakerCodeRules.problem(c)
                if (error == null) onSave(c)
            })
        }
        if (old != null) item { TextButton(onClick = onDelete) { Text("Delete this code", color = AutoPilotColors.Red) } }
    }
}
