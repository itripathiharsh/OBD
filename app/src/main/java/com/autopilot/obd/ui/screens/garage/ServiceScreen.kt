package com.autopilot.obd.ui.screens.garage

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autopilot.obd.database.entities.ServiceItemEntity
import com.autopilot.obd.ownership.Notifier
import com.autopilot.obd.ownership.OwnershipController
import com.autopilot.obd.ownership.ServiceSchedule
import com.autopilot.obd.reports.ReportUnits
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
import com.autopilot.obd.ui.theme.AutoPilotColors

/** Service and document reminders with the car's odometer. */
@Composable
fun ServiceScreen(vm: AutoPilotViewModel, onBack: () -> Unit) {
    val vehicle by vm.ownerVehicle.collectAsState()
    val rows by vm.serviceRows.collectAsState()
    val odometer by vm.odometer.collectAsState()
    val imperial = LocalImperial.current
    val context = LocalContext.current
    var editing by remember { mutableStateOf<ServiceItemEntity?>(null) }
    var doneFor by remember { mutableStateOf<ServiceItemEntity?>(null) }
    var settingOdo by remember { mutableStateOf(false) }
    var canNotify by remember { mutableStateOf(Notifier.canPost(context)) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }

    LaunchedEffect(vehicle?.id) { if (vehicle != null) vm.ensureServiceItems() }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Service and papers", subtitle = vehicle?.name ?: "Reminders", onBack = onBack) }
        if (vehicle == null) {
            item { StatePanel("No car yet", "Connect to your car once (or try the demo) so the reminders belong to a car.") }
            return@LazyColumn
        }
        item { OdometerCard(odometer, imperial) { settingOdo = true } }
        if (!canNotify && Build.VERSION.SDK_INT >= 33) {
            item {
                StatePanel(
                    "Reminders need notifications",
                    "Allow notifications so the app can tell you when something comes due.",
                    accent = AutoPilotColors.Amber,
                    action = { AppButton("Allow", { askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }, compact = true) },
                )
            }
        }
        val (on, off) = rows.partition { it.item.enabled }
        val ordered = on.sortedWith(compareBy({ order(it.status.level) }, { it.status.kmLeft ?: Double.MAX_VALUE }))
        if (ordered.isNotEmpty()) {
            item { SectionHeading("Reminders") }
            items(ordered, key = { it.item.id }) { r -> ServiceRowCard(r, onEdit = { editing = r.item }, onDone = { doneFor = r.item }) }
        }
        if (off.isNotEmpty()) {
            item { SectionHeading("Not switched on") }
            items(off, key = { it.item.id }) { r -> ServiceRowCard(r, onEdit = { editing = r.item }, onDone = null) }
        }
        item {
            AppButton(
                "Add your own item",
                { vehicle?.let { editing = ServiceItemEntity(vehicleId = it.id, kind = "CUSTOM", title = "", enabled = true) } },
                kind = ButtonKind.Secondary,
                icon = AppIcons.Check,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Text(
                "Intervals are typical values, not your maker's. Check the owner's manual or service booklet and change them to match. " +
                    "Distance comes from the odometer you enter plus trips the app logged since, so drives without the adapter are missed until you update it.",
                style = MaterialTheme.typography.bodySmall,
                color = AutoPilotColors.TextTertiary,
            )
        }
    }

    editing?.let { item -> ServiceEditor(item, imperial, onSave = { vm.saveServiceItem(it); editing = null }, onDelete = { vm.deleteServiceItem(item.id); editing = null }, onDismiss = { editing = null }) }
    doneFor?.let { item -> DoneDialog(item, odometer?.km, imperial, onSave = { ms, km -> vm.markServiceDone(item, ms, km); doneFor = null }, onDismiss = { doneFor = null }) }
    if (settingOdo) OdometerDialog(odometer?.km, imperial, onSave = { vm.setOdometer(it); settingOdo = false }, onDismiss = { settingOdo = false })
}

private fun order(level: ServiceSchedule.Level) = when (level) {
    ServiceSchedule.Level.DUE -> 0
    ServiceSchedule.Level.SOON -> 1
    ServiceSchedule.Level.UNKNOWN -> 2
    ServiceSchedule.Level.OK -> 3
}

@Composable
private fun OdometerCard(odo: OwnershipController.OdometerEstimate?, imperial: Boolean, onSet: () -> Unit) {
    InstrumentCard(onClick = onSet) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Odometer", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(odo?.let { ReportUnits.distance(it.km, imperial, 0) } ?: "Not entered", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        odo == null -> "Enter it once; logged trips keep it up to date."
                        odo.source == "CAR" && odo.exact -> "Read from the car."
                        odo.exact -> "As entered on ${dateText(odo.readingMs)}."
                        else -> "${ReportUnits.distance(odo.readingKm, imperial, 0)} on ${dateText(odo.readingMs)} + ${ReportUnits.distance(odo.tripKmSince, imperial, 0)} of logged trips."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
            AppButton("Update", onSet, kind = ButtonKind.Secondary, compact = true)
        }
    }
}

@Composable
private fun ServiceRowCard(r: OwnershipController.ServiceRow, onEdit: () -> Unit, onDone: (() -> Unit)?) {
    val color = when (r.status.level) {
        ServiceSchedule.Level.DUE -> AutoPilotColors.Red
        ServiceSchedule.Level.SOON -> AutoPilotColors.Amber
        ServiceSchedule.Level.OK -> AutoPilotColors.Green
        ServiceSchedule.Level.UNKNOWN -> AutoPilotColors.TextTertiary
    }
    InstrumentCard(onClick = onEdit, accent = if (r.item.enabled && r.status.level != ServiceSchedule.Level.OK && r.status.level != ServiceSchedule.Level.UNKNOWN) color else null, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(if (r.item.enabled) r.status.text else intervalText(r.item), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (r.item.enabled) {
                StatusBadge(
                    when (r.status.level) {
                        ServiceSchedule.Level.DUE -> if (r.item.expiresMs != null) "Expired" else "Due"
                        ServiceSchedule.Level.SOON -> "Soon"
                        ServiceSchedule.Level.OK -> "OK"
                        ServiceSchedule.Level.UNKNOWN -> "Set up"
                    },
                    color,
                )
            }
        }
        if (onDone != null && r.item.expiresMs == null && (r.item.intervalKm != null || r.item.intervalMonths != null)) {
            Spacer(Modifier.height(8.dp))
            AppButton("Mark done", onDone, kind = ButtonKind.Secondary, compact = true, icon = AppIcons.Check)
        }
    }
}

private fun intervalText(item: ServiceItemEntity): String = when {
    item.expiresMs != null -> "Expires ${dateText(item.expiresMs)}"
    item.intervalKm != null && item.intervalMonths != null -> "Every %,d km or %d months".format(item.intervalKm, item.intervalMonths)
    item.intervalKm != null -> "Every %,d km".format(item.intervalKm)
    item.intervalMonths != null -> "Every ${item.intervalMonths} months"
    else -> "No interval set"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceEditor(item: ServiceItemEntity, imperial: Boolean, onSave: (ServiceItemEntity) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val template = ServiceSchedule.template(item.kind)
    val document = template?.isDocument == true
    var title by remember { mutableStateOf(item.title) }
    var km by remember { mutableStateOf(item.intervalKm?.toString() ?: "") }
    var months by remember { mutableStateOf(item.intervalMonths?.toString() ?: "") }
    var expires by remember { mutableStateOf(item.expiresMs) }
    var lastMs by remember { mutableStateOf(item.lastDoneMs) }
    var lastKm by remember { mutableStateOf(item.lastDoneKm?.let { ReportUnits.number(it, 0) } ?: "") }
    var enabled by remember { mutableStateOf(item.enabled) }
    var picking by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (item.title.isBlank()) "New reminder" else item.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                template?.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary) }
                if (item.kind == "CUSTOM") {
                    OutlinedTextField(title, { title = it.take(40) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Remind me", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Switch(enabled, { enabled = it })
                }
                if (document) {
                    TextButton(onClick = { picking = "expires" }) { Text("Expiry date: ${expires?.let { dateText(it) } ?: "choose"}") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(km, { km = it.filter(Char::isDigit).take(6) }, label = { Text("Every km") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                        OutlinedTextField(months, { months = it.filter(Char::isDigit).take(3) }, label = { Text("or months") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    }
                    Text("Last done", style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { picking = "last" }) { Text("Date: ${lastMs?.let { dateText(it) } ?: "choose"}") }
                    OutlinedTextField(lastKm, { lastKm = it.filter(Char::isDigit).take(7) }, label = { Text(if (imperial) "At odometer (km, as in the service book)" else "At odometer (km)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                }
                if (item.id != 0L) AppButton("Delete", onDelete, kind = ButtonKind.Danger, compact = true)
            }
        },
        confirmButton = {
            TextButton(
                enabled = item.kind != "CUSTOM" || title.isNotBlank(),
                onClick = {
                    onSave(
                        item.copy(
                            title = if (item.kind == "CUSTOM") title.trim() else item.title,
                            intervalKm = if (document) null else km.toIntOrNull()?.takeIf { it > 0 },
                            intervalMonths = if (document) null else months.toIntOrNull()?.takeIf { it > 0 },
                            expiresMs = if (document) expires else null,
                            lastDoneMs = if (document) item.lastDoneMs else lastMs,
                            lastDoneKm = if (document) item.lastDoneKm else lastKm.toDoubleOrNull(),
                            enabled = enabled,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    picking?.let { which ->
        val state = rememberDatePickerState(initialSelectedDateMillis = (if (which == "expires") expires else lastMs) ?: System.currentTimeMillis())
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val local = keepTimeOfDay(ms, if (which == "expires") endOfDay() else noon())
                        if (which == "expires") expires = local else lastMs = local
                    }
                    picking = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

/** A document is valid through its expiry day. */
private fun endOfDay(): Long = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 59) }.timeInMillis
private fun noon(): Long = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 12); set(java.util.Calendar.MINUTE, 0) }.timeInMillis

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DoneDialog(item: ServiceItemEntity, odoKm: Double?, imperial: Boolean, onSave: (Long, Double?) -> Unit, onDismiss: () -> Unit) {
    var km by remember { mutableStateOf(odoKm?.let { ReportUnits.number(it, 0) } ?: "") }
    var ms by remember { mutableStateOf(System.currentTimeMillis()) }
    var picking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${item.title} done") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { picking = true }) { Text("Date: ${dateText(ms)}") }
                OutlinedTextField(km, { km = it.filter(Char::isDigit).take(7) }, label = { Text("Odometer (km)") }, singleLine = true,
                    supportingText = { Text("From the service bill or the dashboard. This also updates the app's odometer.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(ms, km.toDoubleOrNull()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = ms)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { ms = keepTimeOfDay(it, ms) }; picking = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

@Composable
private fun OdometerDialog(current: Double?, imperial: Boolean, onSave: (Double) -> Unit, onDismiss: () -> Unit) {
    val perUnit = if (imperial) 1.609344 else 1.0
    var text by remember { mutableStateOf(current?.let { ReportUnits.number(it / perUnit, 0) } ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Odometer now") },
        text = {
            OutlinedTextField(text, { text = it.filter(Char::isDigit).take(7) }, label = { Text(if (imperial) "Reading (mi)" else "Reading (km)") }, singleLine = true,
                supportingText = { Text("As shown on the dashboard now.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton(enabled = (text.toDoubleOrNull() ?: 0.0) > 0, onClick = { onSave(text.toDouble() * perUnit) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
