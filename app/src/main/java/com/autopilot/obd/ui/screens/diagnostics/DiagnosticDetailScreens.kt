package com.autopilot.obd.ui.screens.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.diagnostics.dtc.GenericDtcLibrary
import com.autopilot.obd.diagnostics.dtc.Severity
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.Divider
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay

/** Full explanation for one code, including causes, inspection steps and limitations. */
@Composable
fun DtcDetailScreen(code: String, onBack: () -> Unit) {
    val info = GenericDtcLibrary.lookup(code)
    val system = code.firstOrNull()?.uppercase() ?: "P"
    val systemName = when (system) {
        "P" -> "Powertrain"
        "C" -> "Chassis"
        "B" -> "Body"
        "U" -> "Network"
        else -> "Unknown"
    }
    val manufacturerSpecific = code.length > 1 && code[1] != '0'

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) { Text("← Back") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(code, style = DataDisplay.copy(fontSize = 40.sp), color = if (info != null) AutoPilotColors.Teal else AutoPilotColors.Purple)
                Spacer(Modifier.width(12.dp))
                StatusBadge(systemName, AutoPilotColors.Teal)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                info?.summary ?: "No generic definition available for this code",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "$systemName code · ${if (manufacturerSpecific) "manufacturer specific" else "generic definition"}",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
            )
        }

        if (info == null) {
            item {
                StatePanel(
                    title = "Manufacturer-specific code",
                    message = "The generic OBD-II standard does not define this code. Its meaning depends on the " +
                        "vehicle manufacturer. AutoPilot will not guess a description: consult service information " +
                        "for this model, or a dealer-level tool.",
                    accent = AutoPilotColors.Purple,
                )
            }
        } else {
            item {
                InstrumentCard(accent = severityColor(info.severity)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Severity guidance", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                            Text(info.severity.label, style = MaterialTheme.typography.titleMedium, color = severityColor(info.severity))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Category", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                            Text(info.category, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    SeverityScale(active = info.severity)
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("What this means")
                    Spacer(Modifier.height(6.dp))
                    info.symptoms.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    info.notes?.let {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(AutoPilotColors.Blue.copy(alpha = 0.12f))
                                .padding(10.dp),
                        ) {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Ice)
                        }
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Possible causes")
                    Spacer(Modifier.height(6.dp))
                    info.causes.forEachIndexed { index, cause ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Text("${index + 1}.", style = MaterialTheme.typography.bodyMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.width(20.dp))
                            Text(cause, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Suggested inspection")
                    Spacer(Modifier.height(6.dp))
                    info.inspection.forEach { step ->
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                            Text("→", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(20.dp))
                            Text(step, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                Text(
                    "This is a generic reference description. Always confirm with live data and the vehicle's " +
                        "service information before replacing parts.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }
    }
}

@Composable
private fun SeverityScale(active: Severity) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Severity.entries.filter { it != Severity.INFO }.forEach { severity ->
            val selected = severity.order <= active.order
            Box(
                Modifier
                    .weight(1f)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (selected) severityColor(severity) else MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}

private fun severityColor(severity: Severity) = when (severity) {
    Severity.CRITICAL -> AutoPilotColors.Red
    Severity.HIGH -> AutoPilotColors.Red
    Severity.MEDIUM -> AutoPilotColors.Amber
    Severity.LOW -> AutoPilotColors.Blue
    Severity.INFO -> AutoPilotColors.Teal
}

/** Detail for a saved scan: codes, monitors, freeze frame and export. */
@Composable
fun ScanDetailScreen(vm: AutoPilotViewModel, scanId: Long, onBack: () -> Unit) {
    val diagnostics by vm.diagnostics.collectAsState()
    val reportMessage by vm.reportMessage.collectAsState()
    val reportFile by vm.reportFile.collectAsState()
    val context = LocalContext.current

    androidx.compose.runtime.LaunchedEffect(scanId) {
        vm.loadScanDetails(scanId)
    }

    val scan = diagnostics.selectedScan
    val codes = diagnostics.selectedCodes

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) { Text("← Back") }
            Text("Scan detail", style = MaterialTheme.typography.headlineSmall)
            Text(
                scan?.let { formatDateTime(it.timestampMs) } ?: "Loading…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (scan == null) {
            item { StatePanel("Loading", "Fetching the stored scan…", accent = AutoPilotColors.TextTertiary) }
            return@LazyColumn
        }

        item {
            InstrumentCard(accent = if (scan.milOn) AutoPilotColors.Red else null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusBadge(
                        if (scan.milOn) "MIL ON" else "MIL OFF",
                        if (scan.milOn) AutoPilotColors.Red else AutoPilotColors.Green,
                        filled = true,
                    )
                    StatusBadge(
                        if (scan.source == "DEMO") "DEMO DATA" else scan.source,
                        if (scan.source == "DEMO") AutoPilotColors.Amber else AutoPilotColors.Green,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MiniStat("Stored", scan.storedCount, AutoPilotColors.Amber)
                    MiniStat("Pending", scan.pendingCount, AutoPilotColors.Blue)
                    MiniStat("Permanent", scan.permanentCount, AutoPilotColors.Red)
                }
                Divider()
                Text("Protocol: ${scan.protocol ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Adapter: ${scan.adapterName ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                scan.notes?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
            }
        }

        item { SectionHeading("Codes (${codes.size})") }

        if (codes.isEmpty()) {
            item {
                StatePanel(
                    "No codes stored in this scan",
                    "The ECU reported no stored, pending or permanent codes at the time of the scan.",
                    accent = AutoPilotColors.Green,
                )
            }
        }

        items(codes, key = { it.id }) { code ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(code.code, style = DataDisplay.copy(fontSize = 19.sp), color = severityForEntity(code))
                        Spacer(Modifier.width(8.dp))
                        Text(code.kind, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                    }
                    Text(
                        code.description ?: "No generic description",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "First seen ${formatDateTime(code.firstSeenMs)} · last ${formatDateTime(code.lastSeenMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
        }

        if (diagnostics.selectedMonitors.isNotEmpty()) {
            item {
                InstrumentCard {
                    SectionHeading("Readiness at scan time")
                    Spacer(Modifier.height(6.dp))
                    diagnostics.selectedMonitors.forEach { monitor ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(monitor.label, style = MaterialTheme.typography.bodyMedium)
                            Text(monitor.state, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                        }
                    }
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Export")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.autopilot.obd.ui.components.FilterChip("PDF report", false, { vm.exportPdf(scanId) })
                    com.autopilot.obd.ui.components.FilterChip("CSV telemetry", false, { vm.exportCsvStored(scan.vehicleId, scan.timestampMs - 3600_000, scan.timestampMs + 3600_000) })
                }
                reportMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Teal)
                }
                reportFile?.let { file ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${file.displayName} · ${file.sizeBytes / 1024} KB",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                    TextButton(onClick = { vm.shareReport(file, context) }) { Text("Share file") }
                }
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: Int, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = DataDisplay.copy(fontSize = 22.sp), color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

private fun severityForEntity(code: DiagnosticCodeEntity) = when (GenericDtcLibrary.lookup(code.code)?.severity) {
    Severity.CRITICAL, Severity.HIGH -> AutoPilotColors.Red
    Severity.MEDIUM -> AutoPilotColors.Amber
    Severity.LOW -> AutoPilotColors.Blue
    else -> AutoPilotColors.TextTertiary
}
