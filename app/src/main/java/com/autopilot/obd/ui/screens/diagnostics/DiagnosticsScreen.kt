package com.autopilot.obd.ui.screens.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.CodeType
import com.autopilot.obd.diagnostics.dtc.DiagnosticCode
import com.autopilot.obd.diagnostics.dtc.GenericDtcLibrary
import com.autopilot.obd.diagnostics.dtc.MonitorState
import com.autopilot.obd.diagnostics.dtc.Severity
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionPager
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatBlock
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors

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
    val settings by vm.settings.collectAsState()
    val haptics = LocalHapticFeedback.current

    var filter by remember { mutableStateOf(CodeFilter.ALL) }
    var showClearDialog by remember { mutableStateOf(false) }

    val connected = connection == ConnectionState.CONNECTED
    val scan = session.lastScan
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
            CodeFilter.STANDARD -> code.type == CodeType.GENERIC
            CodeFilter.MANUFACTURER -> code.type == CodeType.MANUFACTURER
        }
    }

    SectionPager(
        titles = diagnosticSections,
        header = {
            ScreenHeader(
                title = "Diagnostics",
                subtitle = "SAE J1979 services 01-0A over ELM327",
                modifier = Modifier.padding(horizontal = 20.dp),
                trailing = {
                    StatusBadge(
                        text = if (connected) (if (session.isDemo) "Demo" else "Live") else "Offline",
                        color = when {
                            !connected -> AutoPilotColors.TextTertiary
                            session.isDemo -> AutoPilotColors.Amber
                            else -> AutoPilotColors.Green
                        },
                        pulsing = connected && session.isDemo,
                    )
                },
            )
        },
    ) { page ->
        when (page) {
            1 -> ReadinessPage(vm)
            2 -> MonitorTestsPage(vm)
            3 -> MisfirePage(vm)
            4 -> FreezeFramePage(vm)
            5 -> VehicleInfoPage(vm)
            else -> CodesList(vm, connected, onOpenConnect, onOpenDtc, filter, { filter = it }, { showClearDialog = true })
        }
    }

    if (showClearDialog) {
        ClearCodesDialog(
            codes = codes.map { it.first },
            onDismiss = { showClearDialog = false },
            onConfirm = {
                showClearDialog = false
                if (settings.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                vm.clearCodes(true)
            },
        )
    }
}

enum class CodeFilter(val label: String) {
    ALL("All"),
    STORED("Stored"),
    PENDING("Pending"),
    PERMANENT("Permanent"),
    STANDARD("Standard"),
    MANUFACTURER("Manufacturer"),
}

private fun severityColor(severity: Severity?): Color = when (severity) {
    Severity.CRITICAL, Severity.HIGH -> AutoPilotColors.Red
    Severity.MEDIUM -> AutoPilotColors.Amber
    Severity.LOW -> AutoPilotColors.Blue
    Severity.INFO -> AutoPilotColors.TextTertiary
    null -> AutoPilotColors.Purple
}

@Composable
fun CodeCard(code: DiagnosticCode, kind: String, onClick: () -> Unit) {
    val info = GenericDtcLibrary.lookup(code.code)
    CodeRow(
        code = code.code,
        kind = kind,
        description = code.standardDescription ?: noDescription(code.type),
        meta = "${code.system.label} · ${code.type.label}",
        severity = info?.severity,
        manufacturer = code.type == CodeType.MANUFACTURER,
        onClick = onClick,
    )
}

private fun noDescription(type: CodeType) =
    if (type == CodeType.MANUFACTURER) "Manufacturer-specific code" else "Standard code, no description in this app"

@Composable
fun CodeCard(code: DiagnosticCodeEntity, onClick: () -> Unit) {
    val info = GenericDtcLibrary.lookup(code.code)
    CodeRow(
        code = code.code,
        kind = code.kind.lowercase().replaceFirstChar { it.uppercase() },
        description = info?.summary ?: code.description ?: noDescription(CodeType.of(code.code)),
        meta = "Last seen ${formatDateTime(code.lastSeenMs)}",
        severity = info?.severity,
        manufacturer = CodeType.of(code.code) == CodeType.MANUFACTURER,
        onClick = onClick,
    )
}

@Composable
private fun CodeRow(
    code: String,
    kind: String,
    description: String,
    meta: String,
    severity: Severity?,
    manufacturer: Boolean,
    onClick: () -> Unit,
) {
    val accent = severityColor(severity)
    InstrumentCard(Modifier.fillMaxWidth(), onClick = onClick, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(4.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(code, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(8.dp))
                    Text(kind, style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                }
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(meta, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
            Spacer(Modifier.width(8.dp))
            if (severity != null) StatusBadge(severity.label, accent) else StatusBadge(if (manufacturer) "OEM" else "Look up", AutoPilotColors.Purple)
        }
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
        shape = RoundedCornerShape(24.dp),
        title = { Text("Clear diagnostic codes?", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Text(
                    "This sends Service 04 to the engine ECU. It erases stored and pending codes and resets " +
                        "readiness monitors.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (codes.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("Codes currently present", style = MaterialTheme.typography.labelLarge)
                    codes.take(12).forEach { code ->
                        Text("${code.code}  ${code.standardDescription ?: ""}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (codes.size > 12) {
                        Text("and ${codes.size - 12} more", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AutoPilotColors.AmberSoft)
                        .padding(12.dp),
                ) {
                    Column {
                        Text("Before you continue", style = MaterialTheme.typography.labelLarge, color = AutoPilotColors.Amber)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Clearing codes does not repair a fault. It can hide an active problem and resets " +
                                "readiness, so the car's self-checks read incomplete until it has been driven. Permanent " +
                                "codes stay until the ECU confirms the fault is gone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AutoPilotColors.TextSecondary,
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

/** A dash when the list was not read, so "not read" never looks like zero codes. */
internal fun codeCountText(count: Int?, read: CodeRead?): String =
    if (count == null || (count == 0 && read != CodeRead.OK)) "—" else count.toString()

internal fun formatDateTime(epochMs: Long): String =
    java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US).format(java.util.Date(epochMs))

@Composable
private fun CodesList(
    vm: AutoPilotViewModel,
    connected: Boolean,
    onOpenConnect: () -> Unit,
    onOpenDtc: (String) -> Unit,
    filter: CodeFilter,
    onFilter: (CodeFilter) -> Unit,
    onClear: () -> Unit,
) {
    val state by vm.diagnostics.collectAsState()
    val session by vm.sessionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val reportMessage by vm.reportMessage.collectAsState()
    val haptics = LocalHapticFeedback.current
    val scan = session.lastScan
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
            CodeFilter.STANDARD -> code.type == CodeType.GENERIC
            CodeFilter.MANUFACTURER -> code.type == CodeType.MANUFACTURER
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {

        if (!connected) {
            item {
                StatePanel(
                    title = "Connect to read codes",
                    message = "Diagnostic services need an active adapter connection. You can still review past scans in History.",
                    accent = AutoPilotColors.Amber,
                    icon = AppIcons.Plug,
                    action = { AppButton("Connect adapter", onOpenConnect, icon = AppIcons.Bolt, compact = true) },
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppButton(
                    label = if (state.scanning) "Scanning…" else "Run scan",
                    onClick = {
                        if (settings.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.runDiagnostics()
                    },
                    enabled = connected && !state.scanning,
                    icon = if (state.scanning) null else AppIcons.Search,
                    modifier = Modifier.weight(1f),
                )
                AppButton(
                    label = if (state.clearing) "Clearing…" else "Clear codes",
                    onClick = onClear,
                    kind = ButtonKind.Secondary,
                    enabled = connected && !state.clearing &&
                        ((scan?.stored?.isNotEmpty() == true) || (scan?.pending?.isNotEmpty() == true)),
                    icon = AppIcons.Trash,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        state.error?.let { error ->
            item { StatePanel("Scan failed", error, accent = AutoPilotColors.Red, icon = AppIcons.Alert) }
        }
        state.clearMessage?.let { message ->
            item {
                StatePanel(
                    title = "Clear result",
                    message = message,
                    accent = if (message.contains("accepted")) AutoPilotColors.Amber else AutoPilotColors.Red,
                    icon = AppIcons.Info,
                )
            }
        }

        item {
            val total = (scan?.stored?.size ?: 0) + (scan?.pending?.size ?: 0) + (scan?.permanent?.size ?: 0)
            val accent = when {
                scan == null -> null
                scan.milOn == true -> AutoPilotColors.Red
                total > 0 -> AutoPilotColors.Amber
                scan.confirmedClean -> AutoPilotColors.Green
                else -> AutoPilotColors.TextTertiary
            }
            InstrumentCard(accent = accent) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Malfunction indicator lamp", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            when {
                                scan == null -> "Not scanned yet"
                                scan.milOn == null -> "Could not read"
                                scan.milOn -> "On"
                                else -> "Off"
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            color = when {
                                scan?.milOn == null -> MaterialTheme.colorScheme.onSurface
                                scan.milOn -> AutoPilotColors.Red
                                else -> AutoPilotColors.Green
                            },
                        )
                    }
                    IconTile(
                        if (scan?.confirmedClean == true) AppIcons.Check else AppIcons.Shield,
                        tint = accent ?: MaterialTheme.colorScheme.primary,
                        size = 48.dp,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatBlock("Stored", codeCountText(scan?.stored?.size, scan?.storedRead), color = if ((scan?.stored?.size ?: 0) > 0) AutoPilotColors.Amber else AutoPilotColors.TextPrimary)
                    StatBlock("Pending", codeCountText(scan?.pending?.size, scan?.pendingRead), color = if ((scan?.pending?.size ?: 0) > 0) AutoPilotColors.Amber else AutoPilotColors.TextPrimary)
                    StatBlock("Permanent", codeCountText(scan?.permanent?.size, scan?.permanentRead), color = if ((scan?.permanent?.size ?: 0) > 0) AutoPilotColors.Red else AutoPilotColors.TextPrimary)
                    StatBlock(
                        "Monitors open",
                        if (session.readiness.available) session.readiness.incompleteCount.toString() else "—",
                        color = if (session.readiness.incompleteCount > 0) AutoPilotColors.Amber else AutoPilotColors.TextPrimary,
                    )
                }
                if (scan?.notes?.isNotEmpty() == true) {
                    Spacer(Modifier.height(12.dp))
                    scan.notes.forEach { note ->
                        Text(note, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                    }
                }
            }
        }

        if (scan != null) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CodeFilter.entries.forEach { f ->
                        FilterChip(f.label, filter == f, { onFilter(f) })
                    }
                }
            }

            if (visible.isEmpty()) {
                item {
                    val read = when (filter) {
                        CodeFilter.STORED -> scan.storedRead
                        CodeFilter.PENDING -> scan.pendingRead
                        CodeFilter.PERMANENT -> scan.permanentRead
                        else -> if (scan.storedRead == CodeRead.OK && scan.pendingRead in setOf(CodeRead.OK, CodeRead.UNSUPPORTED)) CodeRead.OK else CodeRead.FAILED
                    }
                    when {
                        codes.isNotEmpty() && read == CodeRead.OK -> StatePanel(
                            "No codes here",
                            if (filter == CodeFilter.PERMANENT) "The car reported no permanent codes." else "Nothing matches the selected filter.",
                            accent = AutoPilotColors.TextTertiary, icon = AppIcons.Info,
                        )
                        read == CodeRead.OK -> StatePanel(
                            "No codes here",
                            if (scan.confirmedClean) "The car reported no fault codes." else "No codes in the lists that were read.",
                            accent = AutoPilotColors.Green, icon = AppIcons.Check,
                        )
                        read == CodeRead.UNSUPPORTED -> StatePanel("Not offered", "This car does not offer this code list.", accent = AutoPilotColors.TextTertiary, icon = AppIcons.Info)
                        else -> StatePanel(
                            "Could not read the codes",
                            "This is not a clean result. Check that the ignition is on and the adapter is seated, then scan again.",
                            accent = AutoPilotColors.Amber, icon = AppIcons.Alert,
                        )
                    }
                }
            }

            items(visible, key = { it.first.code + it.second }) { (code, kind) ->
                CodeCard(code = code, kind = kind, onClick = { onOpenDtc(code.code) })
            }

        }

        item {
            InstrumentCard {
                SectionHeading("About generic diagnostics")
                Spacer(Modifier.height(6.dp))
                Text(
                    "CarReadout uses standard OBD-II services only. Stored codes are confirmed faults, pending " +
                        "codes are detections not yet confirmed, and permanent codes can only be cleared by the " +
                        "ECU itself once it confirms the fault is gone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "A code names a detected condition, not a failed part. Inspect the circuit and confirm with " +
                        "live data before replacing anything.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AutoPilotColors.TextTertiary,
                )
            }
        }

        if (reportMessage != null) item { ReportResultCard(vm) }

        session.lastScanId?.let { scanId ->
            item {
                AppButton(
                    "Export PDF report",
                    { vm.exportPdf(scanId) },
                    kind = ButtonKind.Secondary,
                    icon = AppIcons.Doc,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
