package com.autopilot.obd.ui.screens.live_data

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import com.autopilot.obd.analysis.PidKnowledge
import com.autopilot.obd.analysis.VehicleContext
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.telemetry.pid.PidCategory
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.telemetry.pid.PollPriority
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ArcGauge
import com.autopilot.obd.ui.components.DataSourceBadge
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.LiveTile
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.SectionPager
import com.autopilot.obd.ui.components.Sparkline
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.TwoColumnGrid
import com.autopilot.obd.ui.components.levelValueColor
import com.autopilot.obd.ui.components.rememberPidInfo
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.screens.analysis.RecordButton
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataSmall

private data class LiveSection(val title: String, val categories: Set<PidCategory>)

private val sections = listOf(
    LiveSection("Overview", emptySet()),
    LiveSection("Engine", setOf(PidCategory.ENGINE, PidCategory.TRANSMISSION)),
    LiveSection("Fuel", setOf(PidCategory.FUEL)),
    LiveSection("Air", setOf(PidCategory.AIR)),
    LiveSection("Electrical", setOf(PidCategory.ELECTRICAL)),
    LiveSection("Emissions", setOf(PidCategory.EMISSIONS)),
    LiveSection("Vehicle", setOf(PidCategory.VEHICLE, PidCategory.OTHER)),
    LiveSection("All PIDs", emptySet()),
)

/** Key parameters for the overview, in order of usefulness. Only the supported ones are shown. */
private val overviewPids = listOf(0x05, 0x04, 0x42, 0x11, 0x0B, 0x0F, 0x06, 0x07, 0x10, 0x0E, 0x2F, 0x5C, 0x5E, 0x33)

/**
 * Live data, split into swipeable sections so no page is a wall of numbers. Every tile is colour-coded
 * against its typical range for the current engine state; long-press explains it.
 */
@Composable
fun LiveDataScreen(vm: AutoPilotViewModel, onOpenConnect: () -> Unit) {
    val readings by vm.readings.collectAsState()
    val session by vm.sessionState.collectAsState()
    val connection by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val analysis by vm.analysis.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val isConnected = connection == ConnectionState.CONNECTED

    if (!isConnected) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            ScreenHeader(title = "Live data", subtitle = "Real-time vehicle parameters")
            Spacer(Modifier.height(12.dp))
            StatePanel(
                title = "Nothing connected",
                message = "Connect an adapter or start demo mode to stream live parameters.",
                accent = AutoPilotColors.Amber,
                icon = AppIcons.Plug,
                action = { AppButton("Open connection", onOpenConnect, icon = AppIcons.Bolt, compact = true) },
            )
        }
        return
    }

    val supported = session.supportedPids
    val ctx = analysis.context
    SectionPager(
        titles = sections.map { it.title },
        header = {
            ScreenHeader(
                title = "Live data",
                subtitle = if (session.discovering) session.discoveryProgress ?: "Discovering…" else "${supported.size} parameters · hold any value for details",
                modifier = Modifier.padding(horizontal = 20.dp),
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecordButton(vm, compact = true)
                        DataSourceBadge(if (session.isDemo) DataSource.DEMO else DataSource.LIVE)
                    }
                },
            )
        },
    ) { page ->
        val section = sections[page]
        when {
            page == 0 -> OverviewPage(vm, readings, supported, ctx, imperial)
            page == sections.lastIndex -> ExplorerPage(vm, readings, supported, ctx, imperial)
            else -> CategoryPage(section, readings, supported, ctx, imperial)
        }
    }
}

@Composable
private fun OverviewPage(
    vm: AutoPilotViewModel,
    readings: Map<Int, SensorReading>,
    supported: Set<Int>,
    ctx: VehicleContext,
    imperial: Boolean,
) {
    val open = rememberPidInfo()
    val rpm = readings[0x0C]
    val speed = readings[0x0D]
    val speedDef = PidRegistry.find(0x0D)
    val keys = overviewPids.filter { it in supported || readings[it]?.value != null }.mapNotNull { PidRegistry.find(it) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            InstrumentCard(contentPadding = 12.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val rpmRange = PidKnowledge.range(0x0C, ctx)
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .combinedClickable(onClick = { open(0x0C) }, onLongClick = { open(0x0C) }),
                    ) {
                        ArcGauge(
                            value = rpm?.value,
                            min = 0.0,
                            max = if (ctx.diesel) 5000.0 else 7000.0,
                            unit = "rpm",
                            label = "Engine speed",
                            warnFrom = rpmRange?.idealHigh?.takeIf { !ctx.idling } ?: if (ctx.diesel) 3500.0 else 4500.0,
                            dangerFrom = if (ctx.diesel) 4500.0 else 6300.0,
                            stale = rpm?.status == DataStatus.STALE,
                            size = 150.dp,
                        )
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .combinedClickable(onClick = { open(0x0D) }, onLongClick = { open(0x0D) }),
                    ) {
                        ArcGauge(
                            value = speed?.value?.let { v -> speedDef?.let { UnitDisplay.convert(it, v, imperial).value } ?: v },
                            min = 0.0,
                            max = if (imperial) 140.0 else 220.0,
                            unit = speedDef?.let { UnitDisplay.unitLabel(it, imperial) } ?: "km/h",
                            label = "Road speed",
                            stale = speed?.status == DataStatus.STALE,
                            size = 150.dp,
                        )
                    }
                }
            }
        }
        item {
            TwoColumnGrid(keys) { definition, modifier ->
                LiveTile(definition, readings[definition.pid], ctx, imperial, modifier)
            }
        }
        item { LegendNote(ctx) }
    }
}

@Composable
private fun LegendNote(ctx: VehicleContext) {
    Column(Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Dot(AutoPilotColors.Green, "Typical")
            Dot(AutoPilotColors.Amber, "Watch")
            Dot(AutoPilotColors.Red, "Out of range")
            Dot(AutoPilotColors.Blue, "Warming up")
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Judged for: ${ctx.label}. Set the fuel type in Settings › Vehicles for exact ranges.",
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
        )
    }
}

@Composable
private fun Dot(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CategoryPage(
    section: LiveSection,
    readings: Map<Int, SensorReading>,
    supported: Set<Int>,
    ctx: VehicleContext,
    imperial: Boolean,
) {
    val definitions = PidRegistry.all()
        .filter { it.category in section.categories && ((it.supportedIn(supported) && readings[it.pid]?.status != com.autopilot.obd.core.common.DataStatus.UNSUPPORTED) || readings[it.pid]?.value != null) }
        .sortedWith(compareBy({ it.priority.weight }, { it.pid }))
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (definitions.isEmpty()) {
            item {
                StatePanel(
                    "Nothing reported here",
                    "This vehicle does not report any ${section.title.lowercase()} parameters over standard OBD-II.",
                    accent = AutoPilotColors.TextTertiary,
                    icon = AppIcons.Info,
                )
            }
        } else {
            item {
                TwoColumnGrid(definitions) { definition, modifier ->
                    LiveTile(definition, readings[definition.pid], ctx, imperial, modifier)
                }
            }
            item { LegendNote(ctx) }
        }
    }
}

@Composable
private fun ExplorerPage(
    vm: AutoPilotViewModel,
    readings: Map<Int, SensorReading>,
    supported: Set<Int>,
    ctx: VehicleContext,
    imperial: Boolean,
) {
    val explorer by vm.liveExplorer.collectAsState()
    val pinned by vm.pinned.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val open = rememberPidInfo()
    var expandedChart by remember { mutableStateOf<Int?>(null) }
    val allDefinitions = PidRegistry.all()
    val filtered = remember(readings, supported, explorer, pinned) {
        allDefinitions
            .filter { definition ->
                val reading = readings[definition.pid]
                if (!explorer.showUnsupported && !definition.supportedIn(supported)) return@filter false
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
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            OutlinedTextField(
                value = explorer.query,
                onValueChange = vm::setExplorerQuery,
                placeholder = { Text("Search parameters") },
                leadingIcon = { Icon(AppIcons.Search, contentDescription = null, Modifier.size(20.dp), tint = AutoPilotColors.TextTertiary) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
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
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Sort", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                AutoPilotViewModel.ExplorerSort.entries.forEach { sort ->
                    FilterChip(sort.label, explorer.sort == sort, { vm.setExplorerSort(sort) })
                }
                FilterChip(
                    label = if (explorer.showUnsupported) "Hide unsupported" else "Show unsupported",
                    selected = explorer.showUnsupported,
                    onClick = { vm.setExplorerShowUnsupported(!explorer.showUnsupported) },
                    accent = AutoPilotColors.TextSecondary,
                )
            }
        }

        pinned.forEach { pid ->
            val definition = PidRegistry.find(pid) ?: return@forEach
            item(key = "pinned-$pid") {
                PinnedRow(
                    definition = definition,
                    reading = readings[pid],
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
                    "Adjust the search. If nothing is supported, the vehicle bitmap may not have been read — try re-discovering PIDs.",
                    accent = AutoPilotColors.TextTertiary,
                    icon = AppIcons.Search,
                    action = { AppButton("Re-discover PIDs", { vm.rediscoverPids() }, compact = true) },
                )
            }
        }

        items(filtered, key = { it.pid }) { definition ->
            val reading = readings[definition.pid]
            val value = reading?.value?.takeIf { reading.status.isUsable }
            val shown = value?.let { UnitDisplay.convert(definition, it, imperial) }
            val level = PidKnowledge.evaluate(definition.pid, value, ctx)
            Column {
                ExplorerRow(
                    hex = definition.hex,
                    name = definition.name,
                    detail = "${definition.shortName} · ${definition.formula}",
                    value = shown?.let { "%.${definition.decimals}f".format(it.value) } ?: when (reading?.status) {
                        DataStatus.UNSUPPORTED -> "Not supported"
                        else -> "—"
                    },
                    unit = UnitDisplay.unitLabel(definition, imperial),
                    supported = definition.supportedIn(supported),
                    stale = reading?.status == DataStatus.STALE,
                    pinned = definition.pid in pinned,
                    accent = when (definition.priority) {
                        PollPriority.HIGH -> AutoPilotColors.Brand
                        PollPriority.MEDIUM -> AutoPilotColors.Blue
                        PollPriority.LOW -> AutoPilotColors.TextTertiary
                    },
                    onPin = { vm.togglePin(definition.pid) },
                    onClick = { expandedChart = if (expandedChart == definition.pid) null else definition.pid },
                    onLongClick = { open(definition.pid) },
                    valueColor = if (shown != null) levelValueColor(level) else null,
                )
                if (expandedChart == definition.pid) {
                    Spacer(Modifier.height(8.dp))
                    InstrumentCard {
                        SectionHeading("${definition.shortName} history")
                        Spacer(Modifier.height(8.dp))
                        Sparkline(points = vm.telemetryBuffer.series(definition.pid), accent = AutoPilotColors.Brand)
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
    onLongClick: () -> Unit = {},
    valueColor: androidx.compose.ui.graphics.Color? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (supported) accent else AutoPilotColors.BorderStrong),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("PID $hex · $detail", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    value,
                    style = DataSmall.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = when {
                        valueColor != null -> valueColor
                        stale -> AutoPilotColors.Blue
                        !supported -> AutoPilotColors.TextTertiary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                if (unit.isNotBlank()) {
                    Spacer(Modifier.width(3.dp))
                    Text(unit, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(bottom = 1.dp))
                }
            }
            if (stale || !supported) {
                Text(
                    if (stale) "Stale" else "Not supported",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (stale) AutoPilotColors.Blue else AutoPilotColors.TextTertiary,
                )
            }
        }
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onPin),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.Pin,
                contentDescription = if (pinned) "Unpin" else "Pin",
                tint = if (pinned) AutoPilotColors.Amber else AutoPilotColors.BorderStrong,
                modifier = Modifier.size(18.dp),
            )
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
    InstrumentCard(accent = AutoPilotColors.Amber, onClick = onToggleChart) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconTile(AppIcons.Pin, tint = AutoPilotColors.Amber)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(definition.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Pinned · PID ${definition.hex}", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        shown?.let { "%.${definition.decimals}f".format(it.value) } ?: "—",
                        style = DataSmall.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(UnitDisplay.unitLabel(definition, imperial), style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(bottom = 3.dp))
                }
                Text(
                    "Unpin",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onUnpin).padding(vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (expanded) {
            Sparkline(points = points, accent = AutoPilotColors.Amber)
        } else {
            Sparkline(points = points, accent = AutoPilotColors.Amber, height = 44.dp, showFill = false)
        }
    }
}

@Composable
private fun InfoPill(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
        Text(value, style = MaterialTheme.typography.labelLarge)
    }
}
