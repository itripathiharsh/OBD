package com.autopilot.obd.ui.screens.garage

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.vehicle.specs.CatalogEntry
import com.autopilot.obd.vehicle.specs.SpecCatalog
import com.autopilot.obd.vehicle.specs.SpecSource
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import com.autopilot.obd.vehicle.vin.Vin
import java.util.Calendar
import kotlin.math.roundToInt

/** "My Car": identity, how it was identified, editable specs with their sources, and the garage. */
@Composable
fun MyCarScreen(vm: AutoPilotViewModel, onBack: () -> Unit) {
    val specs by vm.specs.collectAsState()
    val session by vm.sessionState.collectAsState()
    val vehicles by vm.vehicles.collectAsState()
    val message by vm.specMessage.collectAsState()
    val settings by vm.settings.collectAsState()
    val s = specs ?: VehicleSpecs()
    var picking by remember { mutableStateOf(false) }

    LaunchedEffect(message) { if (message != null) { kotlinx.coroutines.delay(6_000); vm.clearSpecMessage() } }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("My car", subtitle = "Identity and specs used for every calculation", onBack = onBack) }

        item {
            InstrumentCard(accent = if (s.isComplete) AutoPilotColors.Green else AutoPilotColors.Amber) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(AppIcons.Car, tint = AutoPilotColors.Brand, size = 44.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        s.variant?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary) }
                    }
                    StatusBadge(if (s.isComplete) "Identified" else "Incomplete", if (s.isComplete) AutoPilotColors.Green else AutoPilotColors.Amber)
                }
                Spacer(Modifier.height(12.dp))
                val vin = s.vin ?: session.vin
                Text(
                    vin ?: "No VIN yet",
                    style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace,
                    color = if (vin != null) MaterialTheme.colorScheme.onSurface else AutoPilotColors.TextTertiary,
                )
                val how = when (session.vinSource) {
                    "MODE_09" -> "Read from the engine ECU (OBD service 09)"
                    "UDS_F190" -> "Read from the ECU's UDS data (DID F190)"
                    "MANUAL" -> "Entered by you"
                    else -> if (vin != null) "Stored with this profile" else "This car did not report a VIN. Enter it below or choose the model."
                }
                Text(how, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                session.identificationNote?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Amber)
                }
            }
        }

        message?.let { m -> item { Text(m, style = MaterialTheme.typography.bodyMedium, color = AutoPilotColors.Brand) } }

        item { SectionHeading("Identify") }
        item { VinEntryCard(initial = s.vin ?: session.vin ?: "", onSubmit = vm::applyManualVin) }
        item {
            if (!picking) {
                AppButton(
                    if (s.make != null && s.sourceOf("model") == SpecSource.CATALOG) "Change model" else "Choose make and model",
                    onClick = { picking = true }, kind = ButtonKind.Secondary, icon = AppIcons.Search, modifier = Modifier.fillMaxWidth(),
                )
            } else {
                CatalogPicker(
                    suggestedMake = SpecCatalog.makeForWmiMaker(s.make) ?: s.make,
                    onPick = { entry, year -> vm.applyCatalog(entry, year); picking = false },
                    onCancel = { picking = false },
                )
            }
        }

        item { SectionHeading("Specs") }
        item { SpecsCard(s, vm) }

        item { SectionHeading("Your costs") }
        item {
            InstrumentCard {
                EditableRow("Fuel price", s.fuelPricePerUnit?.let { "₹%.2f / %s".format(it, s.fuelUnit) }, s.sourceOf("fuelPricePerUnit"), "Price per ${s.fuelUnit}") { v ->
                    v.toDoubleOrNull()?.takeIf { it in 1.0..1000.0 }?.let { p -> vm.updateSpecs("fuelPricePerUnit") { copy(fuelPricePerUnit = p) } }
                }
                if (s.fuel == com.autopilot.obd.analysis.FuelKind.PETROL || s.fuel == com.autopilot.obd.analysis.FuelKind.HYBRID) {
                    EditableRow(
                        "Ethanol in petrol",
                        s.ethanolPct?.let { "${it.roundToInt()}%" } ?: "${VehicleSpecs.ASSUMED_ETHANOL_PCT.roundToInt()}% (assumed, E20)",
                        s.sourceOf("ethanolPct"), "Percent: 0 for pure petrol, 10 for E10, 20 for E20",
                    ) { v ->
                        v.toDoubleOrNull()?.takeIf { it in 0.0..85.0 }?.let { e -> vm.updateSpecs("ethanolPct") { copy(ethanolPct = e) } }
                    }
                }
                EditableRow("Fuel tank", s.tankLitres?.let { "${it.roundToInt()} L" }, s.sourceOf("tankLitres"), "Litres") { v ->
                    v.toDoubleOrNull()?.takeIf { it in 5.0..200.0 }?.let { t -> vm.updateSpecs("tankLitres") { copy(tankLitres = t) } }
                }
                EditableRow("Tyre size", s.tyreSize, s.sourceOf("tyreSize"), "e.g. 185/65 R15", numeric = false) { v ->
                    v.trim().takeIf { it.isNotEmpty() }?.let { t -> vm.updateSpecs("tyreSize") { copy(tyreSize = t.uppercase()) } }
                }
            }
        }

        if (vehicles.isNotEmpty()) {
            item { SectionHeading("Garage") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vehicles.filter { !it.isDemo }.ifEmpty { vehicles }.forEach { v ->
                        val active = session.vehicle?.id == v.id
                        InstrumentCard(onClick = { if (!active) vm.switchVehicle(v) }, contentPadding = 12.dp, accent = if (active) AutoPilotColors.Brand else null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(v.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(v.vin ?: "No VIN", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary, fontFamily = FontFamily.Monospace)
                                }
                                if (active) StatusBadge("Active", AutoPilotColors.Brand)
                            }
                        }
                    }
                    Text(
                        "When a car reports its VIN, CarReadout switches to its profile automatically.",
                        style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary,
                    )
                }
            }
        }

        item {
            Text(
                if (settings.onlineSpecLookup) "Online lookup is on: only the VIN is sent to the free US NHTSA database, once per car. Indian-market VINs are usually not listed there, so the bundled catalog fills the gap."
                else "Online lookup is off. Specs come from the car, the bundled catalog and your edits.",
                style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary,
            )
        }
    }
}

@Composable
fun SourceBadge(source: SpecSource?) {
    val (text, color) = when (source) {
        SpecSource.ECU -> "Car" to AutoPilotColors.Green
        SpecSource.NHTSA -> "NHTSA" to AutoPilotColors.Blue
        SpecSource.CATALOG -> "Catalog" to AutoPilotColors.Purple
        SpecSource.USER -> "You" to AutoPilotColors.Brand
        SpecSource.ESTIMATED, null -> "Estimate" to AutoPilotColors.TextTertiary
    }
    StatusBadge(text, color, filled = false)
}

@Composable
private fun VinEntryCard(initial: String, onSubmit: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    val normalised = Vin.normalise(text)
    val check = remember(normalised) { if (normalised.isEmpty()) null else Vin.check(normalised) }
    InstrumentCard {
        Text("VIN", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text("17 characters, on the windscreen corner, door pillar or RC. Letters I, O and Q are never used.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(20) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
            supportingText = {
                when {
                    check == null -> Text("${normalised.length}/17")
                    check.valid -> Text(listOfNotNull(check.maker, check.country, check.modelYear?.takeIf { check.country != "India" }?.let { "model year $it" }).joinToString(" · ").ifEmpty { "Valid format" }, color = AutoPilotColors.Green)
                    else -> Text("${normalised.length}/17 · ${check.problems.first()}", color = if (normalised.length < 17) AutoPilotColors.TextTertiary else AutoPilotColors.Red)
                }
            },
        )
        AppButton("Save VIN", onClick = { onSubmit(normalised) }, enabled = check?.valid == true, compact = true)
    }
}

@Composable
private fun CatalogPicker(suggestedMake: String?, onPick: (CatalogEntry, Int?) -> Unit, onCancel: () -> Unit) {
    var make by remember { mutableStateOf(suggestedMake?.takeIf { it in SpecCatalog.makes() }) }
    var model by remember { mutableStateOf<String?>(null) }
    val thisYear = Calendar.getInstance().get(Calendar.YEAR)
    var year by remember { mutableStateOf<Int?>(null) }
    var query by remember { mutableStateOf("") }

    InstrumentCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Choose your car", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search, e.g. \"creta diesel\"") },
        )
        Spacer(Modifier.height(10.dp))
        if (query.isNotBlank()) {
            val hits = SpecCatalog.search(query).take(12)
            if (hits.isEmpty()) Text("No match in the catalog. Enter the VIN or edit the specs by hand.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
            hits.forEach { e -> VariantRow(e) { onPick(e, null) } }
            return@InstrumentCard
        }
        Label("Make")
        ChipRow(SpecCatalog.makes(), make) { make = it; model = null; year = null }
        make?.let { mk ->
            Label("Model")
            ChipRow(SpecCatalog.models(mk), model) { model = it; year = null }
        }
        if (model != null) {
            Label("Year")
            ChipRow((thisYear downTo thisYear - 12).map { it.toString() }, year?.toString()) { year = it.toInt() }
        }
        if (make != null && model != null && year != null) {
            Label("Variant")
            val variants = SpecCatalog.variants(make!!, model!!, year)
            if (variants.isEmpty()) Text("No catalog variant for $year. Try a nearby year, or set specs by hand.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
            variants.forEach { e -> VariantRow(e) { onPick(e, year) } }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
private fun ChipRow(options: List<String>, selected: String?, onSelect: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o -> FilterChip(o, selected = o == selected, onClick = { onSelect(o) }) }
    }
}

@Composable
private fun VariantRow(e: CatalogEntry, onClick: () -> Unit) {
    InstrumentCard(onClick = onClick, contentPadding = 12.dp, modifier = Modifier.padding(vertical = 3.dp)) {
        Text("${e.make} ${e.model} · ${e.variant}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        val s = e.specs
        Text(
            listOfNotNull(
                e.years,
                s.displacementCc?.let { "$it cc" },
                s.fuel.takeIf { it != FuelKind.UNKNOWN }?.label,
                s.maxPowerHp?.let { "${it.roundToInt()} hp" },
                s.ratedCombinedKmpl?.let { "%.1f %s".format(it, s.economyUnit) },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary,
        )
    }
}

@Composable
private fun SpecsCard(s: VehicleSpecs, vm: AutoPilotViewModel) {
    InstrumentCard {
        ChoiceRow("Fuel", s.fuel.takeIf { it != FuelKind.UNKNOWN }?.label, s.sourceOf("fuel"), FuelKind.entries.filter { it != FuelKind.UNKNOWN }.map { it.label }) { i ->
            val f = FuelKind.entries.filter { it != FuelKind.UNKNOWN }[i]
            vm.updateSpecs("fuel") { copy(fuel = f) }
        }
        EditableRow("Engine size", s.displacementCc?.let { "$it cc" }, s.sourceOf("displacementCc"), "cc") { v ->
            v.toIntOrNull()?.takeIf { it in 500..8000 }?.let { cc -> vm.updateSpecs("displacementCc") { copy(displacementCc = cc) } }
        }
        StaticRow("Aspiration", s.aspiration.name.lowercase().replaceFirstChar { it.uppercase() }.takeIf { s.aspiration.name != "UNKNOWN" }, s.sourceOf("aspiration"))
        ChoiceRow("Gearbox", s.transmission.label.takeIf { s.transmission.name != "UNKNOWN" }, s.sourceOf("transmission"), GEARBOXES.map { it.label }) { i ->
            val t = GEARBOXES[i]
            vm.updateSpecs("transmission") { copy(transmission = t) }
        }
        StaticRow("Max power", s.maxPowerHp?.let { "${it.roundToInt()} hp" + (s.maxPowerRpm?.let { r -> " @ $r rpm" } ?: "") }, s.sourceOf("maxPowerHp"))
        StaticRow("Max torque", s.maxTorqueNm?.let { "${it.roundToInt()} Nm" + (s.torqueRpmLow?.let { lo -> " @ $lo–${s.torqueRpmHigh ?: lo} rpm" } ?: "") }, s.sourceOf("maxTorqueNm"))
        EditableRow("Redline", "${s.effectiveRedline} rpm", s.sourceOf("redlineRpm"), "rpm") { v ->
            v.toIntOrNull()?.takeIf { it in 3000..12000 }?.let { r -> vm.updateSpecs("redlineRpm") { copy(redlineRpm = r) } }
        }
        EditableRow("Kerb weight", s.curbWeightKg?.let { "$it kg" } ?: "~${(s.effectiveMassKg - 75).roundToInt()} kg", s.sourceOf("curbWeightKg"), "kg") { v ->
            v.toIntOrNull()?.takeIf { it in 500..4000 }?.let { w -> vm.updateSpecs("curbWeightKg") { copy(curbWeightKg = w) } }
        }
        EditableRow("Rated economy", s.ratedKmpl?.let { "%.1f %s".format(it, s.economyUnit) }, s.sourceOf("ratedCombinedKmpl"), s.economyUnit) { v ->
            v.toDoubleOrNull()?.takeIf { it in 3.0..60.0 }?.let { k -> vm.updateSpecs("ratedCombinedKmpl") { copy(ratedCombinedKmpl = k) } }
        }
        Spacer(Modifier.height(6.dp))
        Text("Tap a value to correct it. Values you set are never overwritten by lookups.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
    }
}

private val GEARBOXES = com.autopilot.obd.vehicle.specs.Transmission.entries.filter { it != com.autopilot.obd.vehicle.specs.Transmission.UNKNOWN }

/** A spec with a fixed set of answers: tap to pick one. */
@Composable
private fun ChoiceRow(label: String, value: String?, source: SpecSource?, options: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    InstrumentCard(onClick = { open = true }, contentPadding = 0.dp, modifier = Modifier.padding(vertical = 1.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = AutoPilotColors.TextSecondary, modifier = Modifier.weight(1f))
            Text(value ?: "Tap to set", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = if (value == null) AutoPilotColors.Brand else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(8.dp))
            SourceBadge(if (value == null) null else source)
        }
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                Column {
                    options.forEachIndexed { i, o ->
                        Text(
                            o, style = MaterialTheme.typography.bodyLarge,
                            color = if (o == value) AutoPilotColors.Brand else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(i); open = false }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StaticRow(label: String, value: String?, source: SpecSource?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = AutoPilotColors.TextSecondary, modifier = Modifier.weight(1f))
        Text(value ?: "Unknown", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
            color = if (value == null) AutoPilotColors.TextTertiary else MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(8.dp))
        SourceBadge(if (value == null) null else source)
    }
}

@Composable
private fun EditableRow(label: String, value: String?, source: SpecSource?, hint: String, numeric: Boolean = true, onSave: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    InstrumentCard(onClick = { editing = true }, contentPadding = 0.dp, modifier = Modifier.padding(vertical = 1.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = AutoPilotColors.TextSecondary, modifier = Modifier.weight(1f))
            Text(value ?: "Tap to set", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = if (value == null) AutoPilotColors.Brand else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(8.dp))
            SourceBadge(if (value == null) null else source)
        }
    }
    if (editing) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, placeholder = { Text(hint) },
                    keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
                )
            },
            confirmButton = { TextButton(onClick = { onSave(text); editing = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
}
