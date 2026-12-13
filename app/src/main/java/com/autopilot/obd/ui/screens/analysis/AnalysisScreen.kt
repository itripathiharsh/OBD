package com.autopilot.obd.ui.screens.analysis

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionPager
import com.autopilot.obd.analysis.SystemArea
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.format.UnitDisplay
import com.autopilot.obd.ui.theme.AutoPilotColors
import com.autopilot.obd.ui.theme.DataMedium
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Advanced statistics and rule-based analysis, split into swipeable sections. Kept off the home
 * dashboard on purpose: home shows the headline, this tab shows the detail.
 */
@Composable
fun AnalysisScreen(vm: AutoPilotViewModel, onOpenConnect: () -> Unit, onOpenRecordings: () -> Unit) {
    val live by vm.analysis.collectAsState()
    val session by vm.sessionState.collectAsState()
    val analysis = live.copy(systems = com.autopilot.obd.analysis.CodeAreas.apply(live.systems, session.lastScan))
    val connection by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val specs by vm.specs.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val pager = rememberPagerState { analysisSections.size }
    val scope = rememberCoroutineScope()

    if (connection != ConnectionState.CONNECTED && analysis.sampleCount == 0L) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            ScreenHeader(title = "Analysis", subtitle = "Advanced statistics for every system")
            Spacer(Modifier.height(12.dp))
            StatePanel(
                title = "Connect to analyse",
                message = "Analysis runs on live data from the vehicle. You can also open past recordings.",
                accent = AutoPilotColors.Amber,
                icon = AppIcons.Chart,
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton("Connect", onOpenConnect, icon = AppIcons.Bolt, compact = true)
                        AppButton("Recordings", onOpenRecordings, kind = ButtonKind.Secondary, compact = true)
                    }
                },
            )
        }
        return
    }

    SectionPager(
        titles = analysisSections,
        state = pager,
        header = {
            ScreenHeader(
                title = "Analysis",
                subtitle = if (connection == ConnectionState.CONNECTED) "Live · updates as data arrives" else "Last session · disconnected",
                modifier = Modifier.padding(horizontal = 20.dp),
                trailing = { RecordButton(vm, compact = true) },
            )
        },
    ) { page ->
        AnalysisPage(
            page = page,
            a = analysis,
            imperial = imperial,
            specs = specs,
            onOpenSection = { scope.launch { pager.animateScrollToPage(it) } },
            top = { item { RecordingCard(vm, onOpenRecordings) } },
        )
    }
}

private fun elapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

@Composable
private fun rememberNow(active: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        while (active) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    return now
}

/** Asks for notification permission (Android 13+) once, then starts recording either way. */
@Composable
private fun rememberStartRecording(vm: AutoPilotViewModel): () -> Unit {
    val haptics = LocalHapticFeedback.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.startRecording() }
    val context = androidx.compose.ui.platform.LocalContext.current
    return {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val needsAsk = Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (needsAsk) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.startRecording()
    }
}

/** Small pill: "● Rec" when idle, a running timer with stop when recording. */
@Composable
fun RecordButton(vm: AutoPilotViewModel, compact: Boolean = false) {
    val state by vm.recording.collectAsState()
    val connection by vm.connectionState.collectAsState()
    val start = rememberStartRecording(vm)
    val haptics = LocalHapticFeedback.current
    val now = rememberNow(state.active)
    val pulse = rememberInfiniteTransition(label = "rec")
    val dot by pulse.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot")
    val enabled = state.active || connection == ConnectionState.CONNECTED
    val bg = if (state.active) AutoPilotColors.Red else MaterialTheme.colorScheme.surface
    val fg = if (state.active) Color.White else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .then(if (state.active) Modifier else Modifier.background(Color.Transparent))
            .clickable(enabled = enabled) {
                if (state.active) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.stopRecording()
                } else {
                    start()
                }
            }
            .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 7.dp else 10.dp)
            .alpha(if (enabled) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(9.dp)
                .alpha(if (state.active) dot else 1f)
                .clip(if (state.active) RoundedCornerShape(2.dp) else CircleShape)
                .background(if (state.active) Color.White else AutoPilotColors.Red),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            if (state.active) elapsed(now - state.startedAtMs) else "Rec",
            style = MaterialTheme.typography.labelLarge,
            color = fg,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun RecordingCard(vm: AutoPilotViewModel, onOpenRecordings: () -> Unit) {
    val state by vm.recording.collectAsState()
    val recordings by vm.recordings.collectAsState()
    val connection by vm.connectionState.collectAsState()
    val start = rememberStartRecording(vm)
    val now = rememberNow(state.active)
    InstrumentCard(accent = if (state.active) AutoPilotColors.Red else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(AppIcons.Record, tint = if (state.active) AutoPilotColors.Red else AutoPilotColors.Brand)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (state.active) {
                    Text("Recording", style = MaterialTheme.typography.labelLarge, color = AutoPilotColors.Red)
                    Text(elapsed(now - state.startedAtMs), style = DataMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text("${state.samples} samples saved · keeps running with the screen off", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                } else {
                    Text("Record a session", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Saves every live parameter until you stop, for analysis and CSV export. Also on the home-screen widget.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.active) {
                AppButton("Stop and save", { vm.stopRecording() }, Modifier.weight(1f), kind = ButtonKind.Danger, icon = AppIcons.Stop, compact = true)
            } else {
                AppButton("Start recording", start, Modifier.weight(1f), icon = AppIcons.Record, compact = true, enabled = connection == ConnectionState.CONNECTED)
            }
            AppButton("Saved (${recordings.size})", onOpenRecordings, kind = ButtonKind.Secondary, compact = true)
        }
    }
}

/**
 * One system's analysis, opened straight from its Home card: that system's status, findings and
 * explained boxes, without the section strip. "All analysis" goes to the full tab.
 */
@Composable
fun AnalysisAreaScreen(vm: AutoPilotViewModel, area: SystemArea, onBack: () -> Unit, onOpenAll: () -> Unit, onOpenConnect: () -> Unit) {
    val live by vm.analysis.collectAsState()
    val session by vm.sessionState.collectAsState()
    val analysis = live.copy(systems = com.autopilot.obd.analysis.CodeAreas.apply(live.systems, session.lastScan))
    val connection by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val specs by vm.specs.collectAsState()
    val imperial = UnitDisplay.isImperial(settings.unitSystem)
    val page = areaPage(area)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = area.label,
            subtitle = when {
                connection == ConnectionState.CONNECTED -> "Live · hold any box for details"
                analysis.sampleCount > 0 -> "Last session · disconnected"
                else -> "Not connected"
            },
            onBack = onBack,
            modifier = Modifier.padding(horizontal = 20.dp),
            trailing = { AppButton("All analysis", onOpenAll, kind = ButtonKind.Secondary, compact = true) },
        )
        if (connection != ConnectionState.CONNECTED && analysis.sampleCount == 0L) {
            Spacer(Modifier.height(12.dp))
            StatePanel(
                title = "Connect to analyse",
                message = "${area.label} analysis runs on live data from the vehicle.",
                accent = AutoPilotColors.Amber,
                icon = AppIcons.Chart,
                modifier = Modifier.padding(horizontal = 20.dp),
                action = { AppButton("Connect", onOpenConnect, icon = AppIcons.Bolt, compact = true) },
            )
        } else {
            AnalysisPage(page = page, a = analysis, imperial = imperial, specs = specs, focus = area)
        }
    }
}
