package com.autopilot.obd.ui.screens.diagnostics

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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.autopilot.obd.database.entities.DiagnosticScanEntity
import com.autopilot.obd.database.entities.codesConfirmed
import com.autopilot.obd.database.entities.milState
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors

/** Scan history across all vehicles, with per-scan PDF export. */
@Composable
fun HistoryScreen(vm: AutoPilotViewModel, onOpenScan: (Long) -> Unit) {
    val scans by vm.scanHistory.collectAsState()
    val vehicles by vm.vehicles.collectAsState()
    val reportMessage by vm.reportMessage.collectAsState()
    val reportFile by vm.reportFile.collectAsState()
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = "History",
                subtitle = "${scans.size} saved ${if (scans.size == 1) "scan" else "scans"} · ${vehicles.size} vehicle ${if (vehicles.size == 1) "profile" else "profiles"}",
            )
        }

        if (scans.isEmpty()) {
            item {
                StatePanel(
                    title = "No saved scans yet",
                    message = "Run a diagnostic scan while connected. Every scan is stored on this device so a fault " +
                        "stays visible even after the ECU codes are cleared.",
                    accent = AutoPilotColors.Brand,
                    icon = AppIcons.Clock,
                )
            }
        }

        reportMessage?.let { message ->
            item {
                InstrumentCard(accent = AutoPilotColors.Brand) {
                    Text(message, style = MaterialTheme.typography.bodyMedium)
                    reportFile?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${it.displayName} · ${it.sizeBytes / 1024} KB",
                            style = MaterialTheme.typography.bodySmall,
                            color = AutoPilotColors.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton("Share", { vm.shareReport(it, context) }, icon = AppIcons.Share, compact = true)
                            AppButton("Dismiss", { vm.clearReportMessage() }, kind = ButtonKind.Ghost, compact = true)
                        }
                    } ?: run {
                        Spacer(Modifier.height(8.dp))
                        AppButton("Dismiss", { vm.clearReportMessage() }, kind = ButtonKind.Ghost, compact = true)
                    }
                }
            }
        }

        items(scans, key = { it.id }) { scan ->
            ScanRow(scan = scan, onClick = { onOpenScan(scan.id) }, onExport = { vm.exportPdf(scan.id) })
        }

        item {
            InstrumentCard {
                SectionHeading("Retention")
                Spacer(Modifier.height(6.dp))
                Text(
                    "Diagnostic scans are kept for 12 months. Raw telemetry samples are kept for the number of days " +
                        "set in Settings (30 by default). Clearing the app's storage removes everything.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ScanRow(scan: DiagnosticScanEntity, onClick: () -> Unit, onExport: () -> Unit) {
    val codeCount = scan.storedCount + scan.permanentCount + scan.pendingCount
    val isClear = scan.source == "CLEAR_EVENT"
    val clean = scan.codesConfirmed() && scan.milState() == false
    val accent = when {
        isClear -> AutoPilotColors.Purple
        scan.milOn -> AutoPilotColors.Red
        codeCount > 0 -> AutoPilotColors.Amber
        !clean -> AutoPilotColors.TextTertiary
        else -> AutoPilotColors.Green
    }
    InstrumentCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(if (isClear) AppIcons.Trash else if (codeCount == 0 && clean) AppIcons.Check else AppIcons.Shield, tint = accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(formatDateTime(scan.timestampMs), style = MaterialTheme.typography.titleSmall)
                Text(
                    scan.adapterName ?: "Unknown adapter",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusBadge(
                text = when {
                    isClear -> "Cleared"
                    scan.milOn -> "MIL on"
                    codeCount > 0 -> "$codeCount ${if (codeCount == 1) "code" else "codes"}"
                    !clean -> "Not fully read"
                    else -> "No codes"
                },
                color = accent,
            )
        }
        if (!isClear) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Count("Stored", scan.storedCount)
                Count("Pending", scan.pendingCount)
                Count("Permanent", scan.permanentCount)
                if (scan.isDemo) StatusBadge("Demo", AutoPilotColors.Amber)
            }
        } else {
            if (scan.isDemo) StatusBadge("Demo", AutoPilotColors.Amber)
            scan.notes?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!isClear) {
            Spacer(Modifier.height(8.dp))
            AppButton("Export PDF", onExport, kind = ButtonKind.Ghost, icon = AppIcons.Doc, compact = true)
        }
    }
}

@Composable
private fun Count(label: String, value: Int) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, color = if (value > 0) AutoPilotColors.TextPrimary else AutoPilotColors.TextTertiary)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
    }
}
