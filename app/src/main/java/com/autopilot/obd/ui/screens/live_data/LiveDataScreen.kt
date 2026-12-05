package com.autopilot.obd.ui.screens.live_data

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.telemetry.pid.PidCategory
import com.autopilot.obd.telemetry.pid.PollPriority
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.components.DataSourceBadge
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.Sparkline
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataSmall

/**
 * Live data explorer: every PID the vehicle reports, with search, category filter, sorting, pinning
 * and chart selection. Unsupported PIDs are hidden by default but can be revealed.
 */
@Composable
fun LiveDataScreen(vm: AutoPilotViewModel, onOpenConnect: () -> Unit) {
    val readings by vm.readings.collectAsState()
    val session by vm.sessionState.collectAsState()
    val explorer by vm.liveExplorer.collectAsState()
    val pinned by vm.pinned.collectAsState()
    val connection by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val keyboard = LocalSoftwareKeyboardController.current
    var expandedChart by remember { mutableStateOf<Int?>(null) }

    val allDefinitions = PidRegistry.all()
    val filtered = remember(readings, session.supportedPids, explorer, pinned) {
        allDefinitions
            .filter { definition ->
                val reading = readings[definition.pid]
                val supported = definition.pid in session.supportedPids
                if (!explorer.showUnsupported && !supported) return@filter false
                if (explorer.category != null && definition.category.label != explorer.category) return@filter false
                if (explorer.query.isNotBlank()) {
                    val q = explorer.query.trim()
                    definition.name.contains(q, ignoreCase = true) ||
                        definition.shortName.contains(q, ignoreCase = true) ||
                        definition.hex.equals(q, ignoreCase = true) ||
                        definition.description.contains(q, ignoreCase = true) ||
                        (reading?.value != null && reading.displayValue.contains(q))
                } else {
                    true
                }
            }
            .sortedWith(
                when (explorer.sort) {
                    AutoPilotViewModel.ExplorerSort.PID -> compareBy { it.pid }
                    AutoPilotViewModel.ExplorerSort.NAME -> compareBy { it.name }
                    AutoPilotViewModel.ExplorerSort.PRIORITY -> compareBy({ it.priority.weight }, { it.pid })
                    AutoPilotViewModel.ExplorerSort.VALUE -> compareBy { readings[it.pid]?.value ?: Double.MAX_VALUE }
                },
            )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Live data", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${session.supportedPids.size} supported · ${filtered.size} shown",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DataSourceBadge(if (session.isDemo) DataSource.DEMO else DataSource.LIVE)
            }
        }

        if (connection != com.autopilot.obd.core.common.ConnectionState.CONNECTED) {
            item {
                StatePanel(
                    title = "Nothing connected",
                    message = "Connect an adapter or start demo mode to stream live parameters.",
                    accent = AutoPilotColors.Amber,
                    action = { Button(onClick = onOpenConnect) { Text("Open connection screen") } },
                )
            }
            return@LazyColumn
        }

        if (session.discovering) {
            item {
                InstrumentCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(session.discoveryProgress ?: "Discovering…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = explorer.query,
                onValueChange = vm::setExplorerQuery,
                label = { Text("Search parameters") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                trailingIcon = {
                    if (explorer.query.isNotEmpty()) {
                        TextButton(onClick = { vm.setExplorerQuery("") }) { Text("Clear") }
                    }
                },
            )
        }

        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PidCategory.entries.forEach { category ->
                    if (category in listOf(PidCategory.ENGINE, PidCategory.FUEL, PidCategory.AIR, PidCategory.EMISSIONS, PidCategory.ELECTRICAL, PidCategory.VEHICLE)) {
                        FilterChip(
                            label = category.label.substringBefore(' '),
                            selected = explorer.category == category.label,
                            onClick = {
                                vm.setExplorerCategory(if (explorer.category == category.label) null else category.label)
                            },
                        )
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutoPilotViewModel.ExplorerSort.entries.forEach { sort ->
                        FilterChip(sort.label, explorer.sort == sort, { vm.setExplorerSort(sort) })
                    }
                }
                TextButton(onClick = { vm.setExplorerShowUnsupported(!explorer.showUnsupported) }) {
                    Text(if (explorer.showUnsupported) "Hide unsupported" else "Show all", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        pinned.forEach { pid ->
            val definition = PidRegistry.find(pid) ?: return@forEach
            val reading = readings[pid]
            item(key = "pinned-$pid") {
                PinnedRow(
                    definition = definition,
                    reading = reading,
                    imperial = imperial,
                    points = vm.telemetryBuffer.series(pid),
                    expanded = expandedChart == pid,
                    onToggleChart = { expandedChart = if (expandedChart == pid) null else pid },
                    onUnpin = { vm.togglePin(pid) },
                )
            }
        }

        if (filtered.isEmpty()) {
            item {
                StatePanel(
                    "No parameters match",
                    "Adjust the search or category filters. If nothing is supported, the vehicle bitmap may not " +
                        "have been read — try re-discovering PIDs.",
                    accent = AutoPilotColors.TextTertiary,
                    action = { TextButton(onClick = { vm.rediscoverPids() }) { Text("Re-discover PIDs") } },
                )
            }
        }

        items(filtered, key = { it.pid }) { definition ->
            val reading = readings[definition.pid]
            val shown = reading?.value?.let { UnitDisplay.convert(definition, it, imperial) }
            Column {
                ExplorerRow(
                    hex = definition.hex,
                    name = definition.name,
                    detail = "${definition.shortName} · ${definition.formula}",
                    value = shown?.let { "%.${definition.decimals}f".format(it.value) } ?: when (reading?.status) {
                        DataStatus.UNSUPPORTED -> "Not supported"
                        null -> "—"
                        else -> "—"
                    },
                    unit = UnitDisplay.unitLabel(definition, imperial),
                    supported = definition.pid in session.supportedPids,
                    stale = reading?.status == DataStatus.STALE,
                    pinned = definition.pid in pinned,
                    accent = when (definition.priority) {
                        PollPriority.HIGH -> AutoPilotColors.Teal
                        PollPriority.MEDIUM -> AutoPilotColors.Blue
                        PollPriority.LOW -> AutoPilotColors.TextTertiary
                    },
                    onPin = { vm.togglePin(definition.pid) },
                    onClick = { expandedChart = if (expandedChart == definition.pid) null else definition.pid },
                )
                if (expandedChart == definition.pid) {
                    InstrumentCard {
                        SectionHeading("${definition.shortName} history")
                        Spacer(Modifier.height(8.dp))
                        Sparkline(points = vm.telemetryBuffer.series(definition.pid), accent = AutoPilotColors.Teal)
                        Spacer(Modifier.height(8.dp))
                        Text(definition.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            InfoPill("Unit", definition.unit.ifBlank { "—" })
                            InfoPill("Range", "${definition.min ?: "—"}…${definition.max ?: "—"}")
                            InfoPill("Poll", "${definition.intervalMs} ms")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExplorerRow(
    hex: String,
    name: String,
    detail: String,
    value: String,
    unit: String,
    supported: Boolean,
    stale: Boolean,
    pinned: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onPin: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (supported) accent else AutoPilotColors.TextTertiary),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    hex,
                    style = MaterialTheme.typography.labelSmall,
                    color = AutoPilotColors.TextTertiary,
                )
                Spacer(Modifier.width(8.dp))
                Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(detail, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    value,
                    style = DataSmall.copy(fontSize = 15.sp),
                    color = when {
                        stale -> AutoPilotColors.Blue
                        !supported -> AutoPilotColors.TextTertiary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                if (unit.isNotBlank()) {
                    Spacer(Modifier.width(3.dp))
                    Text(unit, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                }
            }
            Text(
                if (stale) "stale" else if (supported) "supported" else "unsupported",
                style = MaterialTheme.typography.labelSmall,
                color = if (stale) AutoPilotColors.Blue else AutoPilotColors.TextTertiary,
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(Modifier.clickable(onClick = onPin).padding(4.dp)) {
            Text(if (pinned) "★" else "☆", style = MaterialTheme.typography.titleMedium, color = if (pinned) AutoPilotColors.Amber else AutoPilotColors.TextTertiary)
        }
    }
}

@Composable
private fun PinnedRow(
    definition: com.autopilot.obd.telemetry.pid.PidDefinition,
    reading: SensorReading?,
    imperial: Boolean,
    points: List<Pair<Long, Double>>,
    expanded: Boolean,
    onToggleChart: () -> Unit,
    onUnpin: () -> Unit,
) {
    val shown = reading?.value?.let { UnitDisplay.convert(definition, it, imperial) }
    InstrumentCard(accent = AutoPilotColors.Amber) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggleChart), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(definition.name, style = MaterialTheme.typography.titleSmall)
                Text("Pinned · PID ${definition.hex}", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
            Text(
                shown?.let { "%.${definition.decimals}f".format(it.value) } ?: "—",
                style = DataSmall.copy(fontSize = 18.sp),
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(4.dp))
            Text(UnitDisplay.unitLabel(definition, imperial), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            TextButton(onClick = onUnpin) { Text("Unpin", style = MaterialTheme.typography.labelSmall) }
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Sparkline(points = points, accent = AutoPilotColors.Amber)
        } else {
            Spacer(Modifier.height(6.dp))
            Sparkline(points = points, accent = AutoPilotColors.Amber, height = 44.dp, showFill = false)
        }
    }
}

@Composable
private fun InfoPill(label: String, value: String) {
    Column {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
}
