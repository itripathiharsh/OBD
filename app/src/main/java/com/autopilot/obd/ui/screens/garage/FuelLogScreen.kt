package com.autopilot.obd.ui.screens.garage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autopilot.obd.database.entities.FuelFillEntity
import com.autopilot.obd.ownership.FuelEconomy
import com.autopilot.obd.reports.ReportUnits
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.SegmentedControl
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.format.LocalImperial
import com.autopilot.obd.ui.theme.AutoPilotColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fill-ups and the true mileage they give. */
@Composable
fun FuelLogScreen(vm: AutoPilotViewModel, onBack: () -> Unit) {
    val vehicle by vm.ownerVehicle.collectAsState()
    val fills by vm.fuelFills.collectAsState()
    val summary by vm.fuelSummary.collectAsState()
    val odometer by vm.odometer.collectAsState()
    val imperial = LocalImperial.current
    var editing by remember { mutableStateOf<FuelFillEntity?>(null) }
    var adding by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Fuel log", subtitle = vehicle?.name ?: "Real mileage from your fill-ups", onBack = onBack) }
        val v = vehicle
        if (v == null) {
            item { StatePanel("No car yet", "Connect to your car once (or try the demo) so the app knows which car the fill-ups belong to.") }
            return@LazyColumn
        }
        item { MileageCard(summary, imperial) }
        item { AppButton("Add fill-up", { adding = true }, icon = AppIcons.Fuel, modifier = Modifier.fillMaxWidth()) }
        val byEnd = summary?.intervals.orEmpty().associateBy { it.toFillId }
        if (fills.isNotEmpty()) {
            item { SectionHeading("Fill-ups") }
            items(fills.sortedByDescending { it.timeMs }, key = { it.id }) { f -> FillRow(f, byEnd[f.id], imperial) { editing = f } }
        }
        item { HowItWorks() }
    }

    val v = vehicle
    if (v != null && (adding || editing != null)) {
        FillEditor(
            vm = vm,
            vehicleId = v.id,
            vehicle = v,
            existing = editing,
            others = fills,
            estimateKm = odometer?.km,
            onDismiss = { adding = false; editing = null },
        )
    }
}

@Composable
private fun MileageCard(summary: FuelEconomy.Summary?, imperial: Boolean) {
    InstrumentCard {
        Text("Real mileage", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val avg = summary?.average
        val unit = summary?.unit ?: "L"
        Text(
            avg?.let { ReportUnits.economy(it, unit, imperial) } ?: "Not measured yet",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            if (avg != null) "Average over ${summary.intervals.count { it.unit == unit && !it.suspect }} full tank${if (summary.intervals.size == 1) "" else "s"}, measured at the pump."
            else "Measured from two full tanks: the distance between them divided by the fuel put in.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (summary != null && summary.intervals.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Row {
                StatBlock("Last tank", summary.last?.let { ReportUnits.economy(it.economy, it.unit, imperial).substringBefore(" ") } ?: "–", Modifier.weight(1f))
                StatBlock(
                    if (imperial) "Cost per mile" else "Cost per km",
                    summary.costPerKm?.let { "₹" + ReportUnits.number(if (imperial) it / 0.621371 else it, 2) } ?: "–",
                    Modifier.weight(1f),
                )
                StatBlock("Fuel bought", "₹" + ReportUnits.number(summary.totalCost, 0), Modifier.weight(1f))
            }
        }
        summary?.sensorBias?.let { bias ->
            val pct = (bias - 1) * 100
            Spacer(Modifier.height(12.dp))
            Text(
                when {
                    kotlin.math.abs(pct) < 3 -> "The app's sensor estimate matches the pump within 3 % on this car."
                    pct > 0 -> "The app's sensor estimate reads ${ReportUnits.number(pct, 0)} % better than the pump on this car. Trust the pump figure."
                    else -> "The app's sensor estimate reads ${ReportUnits.number(-pct, 0)} % worse than the pump on this car. Trust the pump figure."
                },
                style = MaterialTheme.typography.bodySmall,
                color = AutoPilotColors.TextSecondary,
            )
        }
        summary?.note?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Amber)
        }
    }
}

@Composable
private fun FillRow(f: FuelFillEntity, closes: FuelEconomy.Interval?, imperial: Boolean, onClick: () -> Unit) {
    InstrumentCard(onClick = onClick, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dateText(f.timeMs), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        ReportUnits.distance(f.odometerKm, imperial, 0),
                        ReportUnits.fuel(f.quantity, f.unit, imperial),
                        (f.totalCost ?: f.pricePerUnit?.let { it * f.quantity })?.let { "₹" + ReportUnits.number(it, 0) },
                    ).joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (f.missedBefore) Text("A fill before this one was not logged", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Amber)
            }
            Column(horizontalAlignment = Alignment.End) {
                StatusBadge(if (f.fullTank) "Full" else "Top-up", if (f.fullTank) AutoPilotColors.Green else AutoPilotColors.TextTertiary)
                closes?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        ReportUnits.economy(it.economy, it.unit, imperial),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (it.suspect) AutoPilotColors.Amber else MaterialTheme.colorScheme.onSurface,
                    )
                    if (it.suspect) Text("Check entries", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Amber)
                }
            }
        }
    }
}

@Composable
private fun HowItWorks() {
    InstrumentCard {
        Text("How to get an exact figure", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        listOf(
            "Fill until the pump clicks off, and note the odometer.",
            "Log every fill, full or not. Top-ups are added to the next full tank.",
            "If you forget one, tick \"missed the fill before\" on the next one so it does not spoil the result.",
            "Mileage appears at the second full tank. The more tanks, the steadier the average.",
        ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FillEditor(
    vm: AutoPilotViewModel,
    vehicleId: Long,
    vehicle: com.autopilot.obd.database.entities.VehicleEntity,
    existing: FuelFillEntity?,
    others: List<FuelFillEntity>,
    estimateKm: Double?,
    onDismiss: () -> Unit,
) {
    // The odometer is typed in the car's own unit; it is stored in km.
    val miles = LocalImperial.current
    val perUnit = if (miles) 1.609344 else 1.0
    var timeMs by remember { mutableStateOf(existing?.timeMs ?: System.currentTimeMillis()) }
    var odo by remember { mutableStateOf(existing?.odometerKm?.let { ReportUnits.number(it / perUnit, 0) } ?: "") }
    var qty by remember { mutableStateOf(existing?.quantity?.let { ReportUnits.number(it, 2) } ?: "") }
    var price by remember { mutableStateOf(existing?.pricePerUnit?.let { ReportUnits.number(it, 2) } ?: "") }
    var total by remember { mutableStateOf(existing?.totalCost?.let { ReportUnits.number(it, 2) } ?: "") }
    var full by remember { mutableStateOf(existing?.fullTank ?: true) }
    var missed by remember { mutableStateOf(existing?.missedBefore ?: false) }
    var unit by remember { mutableStateOf(existing?.unit ?: "L") }
    var problems by remember { mutableStateOf<List<String>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }

    LaunchedEffect(vehicleId) {
        if (existing == null) {
            val (u, p, _) = vm.fuelDefaults(vehicle)
            unit = u
            if (price.isBlank() && p != null) price = ReportUnits.number(p, 2)
        }
    }

    fun num(s: String) = s.replace(',', '.').trim().toDoubleOrNull()
    val amounts = FuelEconomy.completeAmounts(num(qty), num(price), num(total))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add fill-up" else "Edit fill-up") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { picking = true }) { Text("Date: ${dateText(timeMs)}") }
                OutlinedTextField(
                    odo, { odo = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text(if (miles) "Odometer (mi)" else "Odometer (km)") },
                    supportingText = estimateKm?.takeIf { existing == null }?.let { { Text("About ${ReportUnits.distance(it, miles, 0)} by the app's count") } },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                SegmentedControl(listOf("Litres", "kg (CNG)"), if (unit == "kg") 1 else 0, { unit = if (it == 1) "kg" else "L" })
                OutlinedTextField(
                    qty, { qty = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                    label = { Text(if (unit == "kg") "Quantity (kg)" else "Quantity (litres)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        price, { price = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                        label = { Text("₹ per ${if (unit == "kg") "kg" else "litre"}") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        total, { total = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                        label = { Text("Total ₹") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                }
                if (amounts.quantity != null && num(qty) == null) Text("Quantity from total ÷ price: ${ReportUnits.number(amounts.quantity, 2)}", style = MaterialTheme.typography.bodySmall)
                if (amounts.total != null && num(total) == null && num(qty) != null && num(price) != null) Text("Total: ₹${ReportUnits.number(amounts.total, 0)}", style = MaterialTheme.typography.bodySmall)
                amounts.warning?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Amber) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Full tank", style = MaterialTheme.typography.titleSmall)
                        Text("Filled until the pump clicked off", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                    }
                    Switch(full, { full = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(missed, { missed = it })
                    Text("I missed logging the fill before this one", style = MaterialTheme.typography.bodySmall)
                }
                problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Red) }
                if (existing != null) {
                    AppButton("Delete this fill-up", { vm.deleteFill(existing.id); onDismiss() }, kind = ButtonKind.Danger, compact = true)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val fill = FuelFillEntity(
                    id = existing?.id ?: 0,
                    vehicleId = vehicleId,
                    timeMs = timeMs,
                    odometerKm = (num(odo) ?: 0.0) * perUnit,
                    quantity = amounts.quantity ?: 0.0,
                    unit = unit,
                    pricePerUnit = amounts.price,
                    totalCost = amounts.total,
                    fullTank = full,
                    missedBefore = missed,
                )
                vm.saveFill(fill) { result -> if (result.isEmpty()) onDismiss() else problems = result }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = timeMs)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    // The picker returns midnight UTC; keep the time of day so fills on one day stay in order.
                    state.selectedDateMillis?.let { timeMs = keepTimeOfDay(it, timeMs) }
                    picking = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

/** A date from the picker (midnight UTC of the chosen day) with the time of day of [timeOf], in local time. */
internal fun keepTimeOfDay(pickedUtcMidnight: Long, timeOf: Long): Long {
    val utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = pickedUtcMidnight }
    val local = java.util.Calendar.getInstance().apply { timeInMillis = timeOf }
    local.set(utc.get(java.util.Calendar.YEAR), utc.get(java.util.Calendar.MONTH), utc.get(java.util.Calendar.DAY_OF_MONTH))
    return local.timeInMillis
}

internal fun dateText(ms: Long): String = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(ms))
