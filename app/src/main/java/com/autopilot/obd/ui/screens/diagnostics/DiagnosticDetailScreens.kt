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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.autopilot.obd.diagnostics.dtc.GenericDtcLibrary
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.diagnostics.dtc.Severity
import com.autopilot.obd.database.entities.codesConfirmed
import com.autopilot.obd.database.entities.milState
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.Divider
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors

/** Reference explanation for one code: meaning, typical causes and inspection ideas. */
@Composable
fun DtcDetailScreen(code: String, onBack: () -> Unit, freezeFrame: com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService.Frame? = null, diesel: Boolean? = null) {
    val info = GenericDtcLibrary.lookup(code)
    val verdict = androidx.compose.runtime.remember(code, freezeFrame, diesel) { com.autopilot.obd.diagnostics.dtc.DtcInterpreter.explain(code, info?.summary, freezeFrame, diesel) }
    val systemName = when (code.firstOrNull()?.uppercaseChar()) {
        'P' -> "Powertrain"
        'C' -> "Chassis"
        'B' -> "Body"
        'U' -> "Network"
        else -> "Unknown"
    }
    val manufacturerSpecific = verdict.manufacturerSpecific

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = code,
                subtitle = info?.summary ?: verdict.title,
                onBack = onBack,
                trailing = { StatusBadge(systemName, AutoPilotColors.Brand) },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "$systemName code · ${if (manufacturerSpecific) "manufacturer specific" else "standard (SAE J2012)"}",
                style = MaterialTheme.typography.bodySmall,
                color = AutoPilotColors.TextTertiary,
            )
        }

        item { DtcVerdictCard(verdict) }

        if (info == null) {
            item {
                if (!manufacturerSpecific) StatePanel(
                    title = "Standard code, no description here",
                    message = "This code has an official meaning, but it is not in this app's offline list yet. " +
                        "Search for the code number or ask a mechanic.",
                    accent = AutoPilotColors.Purple,
                    icon = AppIcons.Info,
                ) else StatePanel(
                    title = "Manufacturer-specific code",
                    message = "The generic OBD-II standard does not define this code, so its meaning depends on the " +
                        "manufacturer. CarReadout will not guess a description. Consult service information for " +
                        "this model or a dealer-level tool.",
                    accent = AutoPilotColors.Purple,
                    icon = AppIcons.Info,
                )
            }
        } else {
            item {
                InstrumentCard(accent = severityColor(info.severity)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Typical urgency", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(info.severity.label, style = MaterialTheme.typography.headlineSmall, color = severityColor(info.severity))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Category", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(info.category, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    SeverityScale(active = info.severity)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "General guidance for this code family. Your vehicle's own symptoms and service data decide the real urgency.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("What this means")
                    Spacer(Modifier.height(8.dp))
                    info.symptoms.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    info.notes?.let {
                        Spacer(Modifier.height(12.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AutoPilotColors.BrandSoft)
                                .padding(12.dp),
                        ) {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
                        }
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Commonly associated causes")
                    Spacer(Modifier.height(8.dp))
                    info.causes.forEachIndexed { index, cause ->
                        NumberedLine(index + 1, cause)
                    }
                }
            }
            item {
                InstrumentCard {
                    SectionHeading("Ways to investigate")
                    Spacer(Modifier.height(8.dp))
                    info.inspection.forEachIndexed { index, step -> NumberedLine(index + 1, step) }
                }
            }
            item {
                Text(
                    "This is a generic reference, not a diagnosis of your vehicle. Causes are listed because they " +
                        "commonly accompany this code, not because they are present. Confirm with live data and " +
                        "the vehicle's service information before replacing parts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }
    }
}

@Composable
private fun NumberedLine(number: Int, text: String) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SeverityScale(active: Severity) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Severity.entries.filter { it != Severity.INFO }.forEach { severity ->
            val selected = severity.order <= active.order
            Box(
                Modifier
                    .weight(1f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (selected) severityColor(severity) else MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}

private fun severityColor(severity: Severity): Color = when (severity) {
    Severity.CRITICAL, Severity.HIGH -> AutoPilotColors.Red
    Severity.MEDIUM -> AutoPilotColors.Amber
    Severity.LOW -> AutoPilotColors.Blue
    Severity.INFO -> AutoPilotColors.Brand
}

/** Detail for a saved scan: codes, monitors, freeze frame and export. */
@Composable
fun ScanDetailScreen(vm: AutoPilotViewModel, scanId: Long, onBack: () -> Unit) {
    val diagnostics by vm.diagnostics.collectAsState()
    val reportMessage by vm.reportMessage.collectAsState()
    val reportFile by vm.reportFile.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(scanId) { vm.loadScanDetails(scanId) }

    val scan = diagnostics.selectedScan
    val codes = diagnostics.selectedCodes

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Scan detail",
                subtitle = scan?.let { formatDateTime(it.timestampMs) } ?: "Loading…",
                onBack = onBack,
            )
        }

        if (scan == null) {
            item { StatePanel("Loading", "Fetching the stored scan…", accent = AutoPilotColors.TextTertiary) }
            return@LazyColumn
        }

        item {
            val isClear = scan.source == "CLEAR_EVENT"
            val mil = scan.milState()
            InstrumentCard(accent = if (scan.milOn) AutoPilotColors.Red else null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusBadge(
                        if (isClear) "Codes cleared" else when (mil) { true -> "MIL on"; false -> "MIL off"; null -> "MIL not read" },
                        if (isClear) AutoPilotColors.Purple else when (mil) { true -> AutoPilotColors.Red; false -> AutoPilotColors.Green; null -> AutoPilotColors.TextTertiary },
                    )
                    StatusBadge(
                        if (scan.isDemo) "Demo data" else "Live",
                        if (scan.isDemo) AutoPilotColors.Amber else AutoPilotColors.Green,
                    )
                }
                Spacer(Modifier.height(16.dp))
                if (!isClear) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatBlock("Stored", savedCount(scan.storedCount, scan.storedRead), color = if (scan.storedCount > 0) AutoPilotColors.Amber else AutoPilotColors.TextPrimary)
                    StatBlock("Pending", savedCount(scan.pendingCount, scan.pendingRead), color = if (scan.pendingCount > 0) AutoPilotColors.Amber else AutoPilotColors.TextPrimary)
                    StatBlock("Permanent", savedCount(scan.permanentCount, scan.permanentRead), color = if (scan.permanentCount > 0) AutoPilotColors.Red else AutoPilotColors.TextPrimary)
                }
                Divider()
                Text("Protocol  ${scan.protocol ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Adapter  ${scan.adapterName ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                scan.readinessSummary?.let {
                    Text("Readiness  $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                scan.notes?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                }
            }
        }

        item { SectionHeading("Codes (${codes.size})") }

        if (codes.isEmpty()) {
            item {
                val clean = scan.codesConfirmed() && scan.source != "CLEAR_EVENT"
                StatePanel(
                    if (scan.source == "CLEAR_EVENT") "No codes were listed" else if (clean) "No codes in this scan" else "Codes were not fully read",
                    com.autopilot.obd.reports.pdf.PdfReportWriter.noCodesText(scan),
                    accent = if (clean) AutoPilotColors.Green else AutoPilotColors.Amber,
                    icon = if (clean) AppIcons.Check else AppIcons.Alert,
                )
            }
        }

        items(codes, key = { it.id }) { code ->
            CodeCard(code = code, onClick = {})
        }

        if (diagnostics.selectedMonitors.isNotEmpty()) {
            item {
                InstrumentCard {
                    SectionHeading("Readiness at scan time")
                    Spacer(Modifier.height(8.dp))
                    diagnostics.selectedMonitors.filter { it.state != MonitorState.UNSUPPORTED.name }.forEach { monitor ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(monitor.label, style = MaterialTheme.typography.bodyMedium)
                            val complete = monitor.state == MonitorState.COMPLETE.name
                            StatusBadge(
                                if (complete) "Complete" else "Incomplete",
                                if (complete) AutoPilotColors.Green else AutoPilotColors.Amber,
                            )
                        }
                    }
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Export")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton("PDF report", { vm.exportPdf(scanId) }, icon = AppIcons.Doc, modifier = Modifier.weight(1f))
                    AppButton(
                        "CSV data",
                        { vm.exportCsvStored(scan.vehicleId, scan.timestampMs - 3_600_000, scan.timestampMs + 3_600_000) },
                        kind = ButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                reportMessage?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Brand)
                }
                reportFile?.let { file ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${file.displayName} · ${file.sizeBytes / 1024} KB",
                        style = MaterialTheme.typography.bodySmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                    Spacer(Modifier.height(8.dp))
                    AppButton("Share file", { vm.shareReport(file, context) }, kind = ButtonKind.Secondary, icon = AppIcons.Share, compact = true)
                }
            }
        }
    }
}

private fun savedCount(count: Int, read: String) = if (count == 0 && read != "OK") "—" else count.toString()

/** Driver-facing verdict: urgency badge, what it means, likely parts, and when it was set. */
@Composable
private fun DtcVerdictCard(v: com.autopilot.obd.diagnostics.dtc.DtcExplanation) {
    val color = when (v.urgency) {
        com.autopilot.obd.diagnostics.dtc.Urgency.SAFE -> AutoPilotColors.Green
        com.autopilot.obd.diagnostics.dtc.Urgency.SERVICE_SOON -> AutoPilotColors.Amber
        com.autopilot.obd.diagnostics.dtc.Urgency.STOP -> AutoPilotColors.Red
    }
    InstrumentCard(accent = color) {
        StatusBadge(v.urgency.label, color)
        Spacer(Modifier.height(8.dp))
        Text(v.meaning, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(6.dp))
        Text(v.urgencyReason + " " + v.urgency.advice, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
        Spacer(Modifier.height(10.dp))
        Text("Most likely parts", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
        v.likelyParts.forEachIndexed { i, p -> Text("${i + 1}. $p", style = MaterialTheme.typography.bodyMedium) }
        v.context?.let {
            Spacer(Modifier.height(10.dp))
            Text("Freeze frame: " + com.autopilot.obd.ui.format.UnitText.localize(it, com.autopilot.obd.ui.format.LocalImperial.current), style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
        }
        v.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Brand) }
    }
}
