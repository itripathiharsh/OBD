package com.autopilot.obd.ui.screens.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.diagnostics.dtc.DiagnosticCode
import com.autopilot.obd.diagnostics.dtc.GenericDtcLibrary
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.diagnostics.dtc.Severity
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.Divider
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataDisplay

/** Diagnostic trouble code centre: scan, inspect, explain and safely clear. */
@Composable
fun DiagnosticsScreen(
    vm: AutoPilotViewModel,
    onOpenConnect: () -> Unit,
    onOpenDtc: (String) -> Unit,
    onOpenScan: (Long) -> Unit,
) {
    val state by vm.diagnostics.collectAsState()
    val session by vm.sessionState.collectAsState()
    val connection by vm.connectionState.collectAsState()
    val context = LocalContext.current

    var filter by remember { mutableStateOf(CodeFilter.ALL) }
    var showClearDialog by remember { mutableStateOf(false) }

    val scan = state.lastScan
    val codes = buildList {
        session.lastScan?.stored?.forEach { add(it to "Stored") }
        session.lastScan?.pending?.forEach { add(it to "Pending") }
        session.lastScan?.permanent?.forEach { add(it to "Permanent") }
    }

    val visible = codes.filter { (code, kind) ->
        when (filter) {
            CodeFilter.ALL -> true
            CodeFilter.STORED -> kind == "Stored"
            CodeFilter.PENDING -> kind == "Pending"
            CodeFilter.PERMANENT -> kind == "Permanent"
            CodeFilter.DEFINED -> GenericDtcLibrary.hasGenericDefinition(code.code)
            CodeFilter.MANUFACTURER -> !GenericDtcLibrary.hasGenericDefinition(code.code)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Diagnostics", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Service 03 · 07 · 0A · 02 · 04",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusBadge(
                    text = if (connection == ConnectionState.CONNECTED) (if (session.isDemo) "DEMO" else "LIVE") else "OFFLINE",
                    color = when {
                        connection != ConnectionState.CONNECTED -> AutoPilotColors.TextTertiary
                        session.isDemo -> AutoPilotColors.Amber
                        else -> AutoPilotColors.Green
                    },
                    filled = true,
                )
            }
        }

        if (connection != ConnectionState.CONNECTED) {
            item {
                StatePanel(
                    title = "Connect to read codes",
                    message = "Diagnostic services need an active adapter connection. You can still review past scans in History.",
                    accent = AutoPilotColors.Amber,
                    action = { Button(onClick = onOpenConnect) { Text("Connect adapter") } },
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.runDiagnostics() },
                    enabled = connection == ConnectionState.CONNECTED && !state.scanning,
                    modifier = Modifier.weight(1f),
                ) {
                    if (state.scanning) {
                        CircularProgressIndicator(Modifier.height(14.dp).width(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (state.scanning) "Scanning…" else "Run scan")
                }
                OutlinedButton(
                    onClick = { showClearDialog = true },
                    enabled = connection == ConnectionState.CONNECTED && !state.clearing &&
                        ((scan?.stored?.isNotEmpty() == true) || (scan?.pending?.isNotEmpty() == true)),
                ) {
                    Text(if (state.clearing) "Clearing…" else "Clear codes")
                }
            }
        }

        state.error?.let { error ->
            item { StatePanel("Scan failed", error, accent = AutoPilotColors.Red) }
        }
        state.clearMessage?.let { message ->
            item {
                StatePanel(
                    title = "Clear operation",
                    message = message,
                    accent = if (message.contains("accepted")) AutoPilotColors.Amber else AutoPilotColors.Red,
                )
            }
        }

        item {
            InstrumentCard(
                accent = when {
                    scan == null -> null
                    scan.milOn -> AutoPilotColors.Red
                    (scan.stored.size + scan.pending.size + scan.permanent.size) > 0 -> AutoPilotColors.Amber
                    else -> AutoPilotColors.Green
                },
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("MIL status", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                        Text(
                            when {
                                scan == null -> "Not scanned"
                                scan.milOn -> "Malfunction lamp ON"
                                else -> "Malfunction lamp OFF"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = when {
                                scan == null -> MaterialTheme.colorScheme.onSurface
                                scan.milOn -> AutoPilotColors.Red
                                else -> AutoPilotColors.Green
                            },
                        )
                    }
                    if (scan != null) {
                        StatusBadge(
                            text = if (scan.milOn) "MIL ON" else "MIL OFF",
                            color = if (scan.milOn) AutoPilotColors.Red else AutoPilotColors.Green,
                            filled = true,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    CountBlock("Stored", scan?.stored?.size ?: 0, AutoPilotColors.Amber)
                    CountBlock("Pending", scan?.pending?.size ?: 0, AutoPilotColors.Blue)
                    CountBlock("Permanent", scan?.permanent?.size ?: 0, AutoPilotColors.Red)
                    CountBlock("Readiness units", session.readiness.incompleteCount, AutoPilotColors.Teal, suffix = " open")
                }
                if (scan?.notes?.isNotEmpty() == true) {
                    Spacer(Modifier.height(8.dp))
                    scan.notes.forEach { note ->
                        Text("• $note", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                    }
                }
            }
        }

        if (scan != null) {
            item {
                Text("Filters", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CodeFilter.entries.take(4).forEach { f ->
                        FilterChip(f.label, filter == f, { filter = f })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CodeFilter.entries.drop(4).forEach { f ->
                        FilterChip(f.label, filter == f, { filter = f })
                    }
                }
            }

            if (visible.isEmpty()) {
                item {
                    StatePanel(
                        "No codes in this category",
                        when (filter) {
                            CodeFilter.ALL -> "The ECU reported no stored, pending or permanent codes."
                            CodeFilter.PERMANENT -> "Permanent codes are not cleared by Service 04 and may persist after repair until the ECU self-verifies."
                            else -> "Nothing matches the selected filter."
                        },
                        accent = AutoPilotColors.Green,
                    )
                }
            }

            items(visible, key = { it.first.code + it.second }) { (code, kind) ->
                CodeCard(code = code, kind = kind, onClick = { onOpenDtc(code.code) })
            }

            item {
                InstrumentCard {
                    SectionHeading("Readiness monitors")
                    Spacer(Modifier.height(8.dp))
                    if (!session.readiness.available) {
                        Text("Not reported by this vehicle.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                    } else {
                        session.readiness.monitors.filter { it.available }.forEach { monitor ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(monitor.key.label, style = MaterialTheme.typography.bodyMedium)
                                StatusBadge(
                                    monitor.state.label,
                                    when (monitor.state) {
                                        MonitorState.COMPLETE -> AutoPilotColors.Green
                                        MonitorState.INCOMPLETE -> AutoPilotColors.Amber
                                        MonitorState.UNSUPPORTED -> AutoPilotColors.TextTertiary
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            InstrumentCard {
                SectionHeading("About generic diagnostics")
                Spacer(Modifier.height(6.dp))
                Text(
                    "AutoPilot uses standard OBD-II services only. Stored codes live in the engine ECU; pending " +
                        "codes are single-cycle detections; permanent codes were set on two consecutive drive " +
                        "cycles and are cleared only by the ECU itself once it confirms the fault is gone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "A code names a detected condition, not a failed part. Read the description, inspect the " +
                        "circuit and confirm with live data before replacing anything.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        session.lastScanId?.let { scanId ->
            item {
                TextButton(onClick = { vm.exportPdf(scanId) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Export PDF report for this scan")
                }
            }
        }
    }

    if (showClearDialog) {
        ClearCodesDialog(
            codes = codes.map { it.first },
            onDismiss = { showClearDialog = false },
            onConfirm = {
                showClearDialog = false
                vm.clearCodes(true)
            },
        )
    }
}

@Composable
private fun CountBlock(label: String, count: Int, color: androidx.compose.ui.graphics.Color, suffix: String = "") {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        Text(count.toString() + suffix, style = DataDisplay.copy(fontSize = 22.sp), color = color)
    }
}

enum class CodeFilter(val label: String) {
    ALL("All"),
    STORED("Stored"),
    PENDING("Pending"),
    PERMANENT("Permanent"),
    DEFINED("Generic"),
    MANUFACTURER("OEM"),
}

@Composable
fun CodeCard(code: DiagnosticCode, kind: String, onClick: () -> Unit) {
    val info = GenericDtcLibrary.lookup(code.code)
    val severity = info?.severity
    val accent = when (severity) {
        Severity.CRITICAL -> AutoPilotColors.Red
        Severity.HIGH -> AutoPilotColors.Red
        Severity.MEDIUM -> AutoPilotColors.Amber
        Severity.LOW -> AutoPilotColors.Blue
        else -> AutoPilotColors.TextTertiary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(code.code, style = DataDisplay.copy(fontSize = 20.sp), color = accent)
                Spacer(Modifier.width(8.dp))
                Text(
                    kind,
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                code.standardDescription ?: if (code.isGenericDefinition) "Generic code" else "No generic definition — manufacturer specific",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(code.system.label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                Text(code.type.label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
        }
        if (severity != null) {
            StatusBadge(severity.label, accent)
        } else {
            StatusBadge("OEM", AutoPilotColors.Purple)
        }
    }
}

@Composable
fun CodeCard(code: DiagnosticCodeEntity, onClick: () -> Unit) {
    val info = GenericDtcLibrary.lookup(code.code)
    val accent = when (info?.severity) {
        Severity.CRITICAL, Severity.HIGH -> AutoPilotColors.Red
        Severity.MEDIUM -> AutoPilotColors.Amber
        Severity.LOW -> AutoPilotColors.Blue
        else -> AutoPilotColors.TextTertiary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(code.code, style = DataDisplay.copy(fontSize = 20.sp), color = accent)
                Spacer(Modifier.width(8.dp))
                Text(code.kind, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
            Spacer(Modifier.height(3.dp))
            Text(
                info?.summary ?: code.description ?: "No generic definition",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Last seen ${formatDateTime(code.lastSeenMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
            )
        }
        if (info != null) StatusBadge(info.severity.label, accent) else StatusBadge("OEM", AutoPilotColors.Purple)
    }
}

@Composable
private fun ClearCodesDialog(
    codes: List<DiagnosticCode>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear diagnostic codes?") },
        text = {
            Column {
                Text(
                    "This sends Service 04 to the engine ECU. It will erase stored and pending codes and reset " +
                        "readiness monitors.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (codes.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Codes currently present:", style = MaterialTheme.typography.labelMedium)
                    codes.take(12).forEach { code ->
                        Text("• ${code.code}  ${code.standardDescription ?: ""}", style = MaterialTheme.typography.labelSmall)
                    }
                    if (codes.size > 12) {
                        Text("and ${codes.size - 12} more…", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AutoPilotColors.Amber.copy(alpha = 0.12f))
                        .padding(10.dp),
                ) {
                    Column {
                        Text("Before you continue", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.Amber)
                        Text(
                            "Clearing codes does not repair a fault. It may hide an active problem, reset readiness " +
                                "for an emissions test, and permanent codes will remain until the ECU confirms the " +
                                "fault is gone. An emissions inspection will fail while monitors are incomplete.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Clear codes", color = AutoPilotColors.Red, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

internal fun formatDateTime(epochMs: Long): String =
    java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US).format(java.util.Date(epochMs))
