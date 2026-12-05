package com.autopilot.obd.ui.screens.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.autopilot.obd.database.entities.DiagnosticScanEntity
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay

/** Scan history across all vehicles, with quick filters and export. */
@Composable
fun HistoryScreen(vm: AutoPilotViewModel, onOpenScan: (Long) -> Unit) {
    val scans by vm.scanHistory.collectAsState()
    val vehicles by vm.vehicles.collectAsState()
    val reportMessage by vm.reportMessage.collectAsState()
    val reportFile by vm.reportFile.collectAsState()
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("History", style = MaterialTheme.typography.headlineSmall)
            Text(
                "${scans.size} saved scans · ${vehicles.size} vehicle profiles",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (scans.isEmpty()) {
            item {
                StatePanel(
                    title = "No saved scans yet",
                    message = "Run a diagnostic scan while connected. Every scan is stored locally so faults remain " +
                        "visible even after the ECU codes are cleared.",
                    accent = AutoPilotColors.TextTertiary,
                )
            }
        }

        items(scans, key = { it.id }) { scan ->
            ScanRow(scan = scan, onClick = { onOpenScan(scan.id) }, onExport = { vm.exportPdf(scan.id) })
        }

        reportMessage?.let { message ->
            item {
                InstrumentCard(accent = AutoPilotColors.Teal) {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                    reportFile?.let {
                        Text(
                            "${it.displayName} · ${it.sizeBytes / 1024} KB · ${it.file.absolutePath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AutoPilotColors.TextTertiary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { vm.shareReport(it, context) }) { Text("Share file") }
                    }
                    TextButton(onClick = { vm.clearReportMessage() }) { Text("Dismiss") }
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("Retention")
                Spacer(Modifier.height(6.dp))
                Text(
                    "Diagnostic scans are kept for 12 months. Raw telemetry samples are kept for 30 days by " +
                        "default (configurable in Settings). Clearing the app's storage removes everything.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ScanRow(scan: DiagnosticScanEntity, onClick: () -> Unit, onExport: () -> Unit) {
    val codeCount = scan.storedCount + scan.pendingCount + scan.permanentCount
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    formatDateTime(scan.timestampMs),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    scan.adapterName ?: "Unknown adapter",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusBadge(
                text = when {
                    scan.milOn -> "MIL ON"
                    codeCount > 0 -> "$codeCount CODES"
                    else -> "CLEAN"
                },
                color = when {
                    scan.milOn -> AutoPilotColors.Red
                    codeCount > 0 -> AutoPilotColors.Amber
                    else -> AutoPilotColors.Green
                },
                filled = true,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SmallStat("S", scan.storedCount, AutoPilotColors.Amber)
            SmallStat("P", scan.pendingCount, AutoPilotColors.Blue)
            SmallStat("Per", scan.permanentCount, AutoPilotColors.Red)
            if (scan.source == "DEMO") {
                StatusBadge("DEMO", AutoPilotColors.Amber)
            }
            if (scan.source == "CLEAR_EVENT") {
                StatusBadge("CLEAR EVENT", AutoPilotColors.Purple)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Protocol: ${scan.protocol ?: "—"}", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        TextButton(onClick = onExport, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)) {
            Text("Export PDF", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun SmallStat(label: String, value: Int, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value.toString(), style = DataDisplay.copy(fontSize = 15.sp), color = color)
        Spacer(Modifier.width(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}
