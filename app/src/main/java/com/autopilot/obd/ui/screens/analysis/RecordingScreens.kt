package com.autopilot.obd.ui.screens.analysis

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.database.entities.RecordingSessionEntity
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionPager
import com.autopilot.obd.ui.components.Sparkline
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.screens.diagnostics.formatDateTime
import com.autopilot.obd.ui.theme.AutoPilotColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun RecordingsScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val recordings by vm.recordings.collectAsState()
    val state by vm.recording.collectAsState()
    val settings by vm.settings.collectAsState()
    val f = Fmt(UnitDisplay.isImperial(settings.unitSystem))
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader("Recordings", subtitle = "${recordings.size} saved · stored on this phone", onBack = onBack, trailing = { RecordButton(vm, compact = true) })
        }
        if (recordings.isEmpty()) {
            item {
                StatePanel(
                    "No recordings yet",
                    "Start a recording from Analysis, the Live screen or the home-screen widget. Every parameter is saved until you stop.",
                    icon = AppIcons.Record,
                )
            }
        }
        items(recordings, key = { it.id }) { r ->
            val live = state.active && state.sessionId == r.id
            InstrumentCard(onClick = { if (!live) onOpen(r.id) }, accent = if (live) AutoPilotColors.Red else null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(AppIcons.Chart, tint = if (live) AutoPilotColors.Red else AutoPilotColors.Brand)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(formatDateTime(r.startedAtMs), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            buildString {
                                append(r.vehicleName)
                                if (r.source == "DEMO") append(" · demo")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = AutoPilotColors.TextTertiary,
                        )
                    }
                    if (live) Text("Recording", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.Red)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Mini("Duration", r.endedAtMs?.let { f.duration(it - r.startedAtMs) } ?: "—")
                    Mini("Distance", r.distanceKm?.let { "${f.dist(it)} ${f.distUnit}" } ?: "—")
                    Mini("Samples", if (live) "${state.samples}" else "${r.sampleCount}")
                    Mini("Findings", "${r.findingCount}")
                }
            }
        }
    }
}

@Composable
private fun Mini(label: String, value: String) {
    Column {
        Text(value, style = MaterialTheme.typography.labelLarge)
        Text(label, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
    }
}

@Composable
fun RecordingDetailScreen(vm: AutoPilotViewModel, id: Long, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val reportFile by vm.reportFile.collectAsState()
    val context = LocalContext.current
    var session by remember { mutableStateOf<RecordingSessionEntity?>(null) }
    var result by remember { mutableStateOf<Pair<AnalysisSnapshot, Map<Int, List<Pair<Long, Double>>>>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }
    var awaitingShare by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        session = vm.recordingSession(id)
        result = withContext(Dispatchers.Default) { vm.analyseRecording(id) }
        loading = false
    }
    LaunchedEffect(reportFile) {
        val file = reportFile
        if (awaitingShare && file != null && file.displayName.contains("recording-$id-")) {
            awaitingShare = false
            vm.shareReport(file, context, "Share recording")
        }
    }

    val titles = listOf("Summary", "Charts") + analysisSections.drop(1)
    val s = session
    Column(Modifier.fillMaxSize()) {
        if (loading || result == null) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                ScreenHeader("Recording", onBack = onBack)
                Spacer(Modifier.height(24.dp))
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Replaying samples through the analyser…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    StatePanel("Recording not found", "It may have been deleted.", accent = AutoPilotColors.TextTertiary)
                }
            }
            return@Column
        }
        val (snapshot, series) = result!!
        com.autopilot.obd.ui.screens.insight.PidInfoHost(vm, remember(result) { com.autopilot.obd.ui.screens.insight.RecordedData(snapshot, series) }) {
        SectionPager(
            titles = titles,
            header = {
                ScreenHeader(
                    title = s?.let { formatDateTime(it.startedAtMs) } ?: "Recording",
                    subtitle = s?.let { "${it.vehicleName} · ${it.sampleCount} samples" + if (it.source == "DEMO") " · demo data" else "" },
                    onBack = onBack,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppButton("Export CSV", { awaitingShare = true; vm.exportRecording(id) }, Modifier.weight(1f), kind = ButtonKind.Secondary, icon = AppIcons.Share, compact = true)
                    AppButton("Delete", { confirmDelete = true }, kind = ButtonKind.Ghost, icon = AppIcons.Trash, compact = true)
                }
            },
        ) { page ->
            when (page) {
                0 -> AnalysisPage(0, snapshot, imperial)
                1 -> ChartsPage(series, imperial)
                else -> AnalysisPage(page - 1, snapshot, imperial)
            }
        }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this recording?") },
            text = { Text("All ${s?.sampleCount ?: ""} samples are removed from this phone. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteRecording(id, onBack)
                }) { Text("Delete", color = AutoPilotColors.Red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ChartsPage(series: Map<Int, List<Pair<Long, Double>>>, imperial: Boolean) {
    val available = series.keys.mapNotNull { PidRegistry.find(it) }.sortedWith(compareBy({ it.priority.weight }, { it.pid }))
    var selected by remember {
        mutableStateOf(listOf(0x0C, 0x0D, 0x05, 0x42, 0x04).filter { it in series.keys }.toSet().ifEmpty { available.take(3).map { it.pid }.toSet() })
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                available.forEach { d ->
                    FilterChip(d.shortName, d.pid in selected, {
                        selected = if (d.pid in selected) selected - d.pid else selected + d.pid
                    })
                }
            }
        }
        val shown = available.filter { it.pid in selected }
        if (shown.isEmpty()) {
            item { StatePanel("Pick parameters", "Choose one or more parameters above to chart them over the whole recording.", icon = AppIcons.Chart) }
        }
        items(shown, key = { it.pid }) { d ->
            val raw = series[d.pid].orEmpty()
            val points = remember(raw, imperial) {
                com.autopilot.obd.ui.format.ChartSeries.downsample(raw).map { it.first to UnitDisplay.convert(d, it.second, imperial).value }
            }
            val values = points.map { it.second }
            InstrumentCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("${raw.size} samples", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                    }
                    val unit = UnitDisplay.unitLabel(d, imperial)
                    if (values.isNotEmpty()) {
                        Text(
                            "%.${d.decimals}f – %.${d.decimals}f %s".format(values.min(), values.max(), unit),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Sparkline(points, accent = AutoPilotColors.Brand, height = 110.dp)
            }
        }
    }
}
