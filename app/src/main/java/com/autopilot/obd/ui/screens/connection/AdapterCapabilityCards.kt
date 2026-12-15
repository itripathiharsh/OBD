package com.autopilot.obd.ui.screens.connection

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.obd.services.AdapterCapability
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.theme.AutoPilotColors

private fun color(l: AdapterCapability.Level): Color = when (l) {
    AdapterCapability.Level.ON -> AutoPilotColors.Green
    AdapterCapability.Level.LIMITED -> AutoPilotColors.Amber
    AdapterCapability.Level.OFF -> AutoPilotColors.Red
}

private fun word(l: AdapterCapability.Level) = when (l) {
    AdapterCapability.Level.ON -> "On"
    AdapterCapability.Level.LIMITED -> "Limited"
    AdapterCapability.Level.OFF -> "Off"
}

/** "What your adapter can do": tier, reason, and each feature's state with why. */
@Composable
fun AdapterCapabilityCard(vm: AutoPilotViewModel) {
    val report by vm.capability.collectAsState()
    val r = report ?: return
    InstrumentCard {
        Text("What your adapter can do", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(r.tier.label, style = MaterialTheme.typography.labelLarge, color = AutoPilotColors.Brand)
        Spacer(Modifier.height(4.dp))
        Text(r.summary, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
        r.features.forEach { f ->
            Spacer(Modifier.height(8.dp))
            Row {
                Text(f.feature.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(word(f.level), style = MaterialTheme.typography.labelLarge, color = color(f.level))
            }
            Text(f.why, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Measured from this connection. Run the adapter check in Tools for a firmware and clone test.",
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** A one-feature note for the screen that uses it; nothing when the feature is fully on. */
@Composable
fun AdapterFeatureNote(vm: AutoPilotViewModel, feature: AdapterCapability.Feature) {
    val report by vm.capability.collectAsState()
    val s = report?.state(feature) ?: return
    if (s.level == AdapterCapability.Level.ON) return
    InstrumentCard(accent = color(s.level)) {
        Text("${feature.title}: ${word(s.level).lowercase()} with this adapter", style = MaterialTheme.typography.titleSmall, color = color(s.level))
        Text(s.why, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextSecondary)
    }
}
