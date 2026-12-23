package com.autopilot.obd.ui.screens.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.TwoColumnGrid
import com.autopilot.obd.ui.navigation.Routes
import com.autopilot.obd.ui.theme.AutoPilotColors

private data class Entry(val title: String, val subtitle: String, val icon: ImageVector, val tint: Color, val route: String)

/** Everything that is not a daily tab: saved data, per-system dashboards, adapter and preferences. */
@Composable
fun MoreScreen(vm: AutoPilotViewModel, onNavigate: (String) -> Unit) {
    val recordings by vm.recordings.collectAsState()
    val scans by vm.scanHistory.collectAsState()
    val connection by vm.connectionState.collectAsState()
    val session by vm.sessionState.collectAsState()

    val trips by vm.trips.collectAsState()
    val specs by vm.specs.collectAsState()
    val fuel by vm.fuelSummary.collectAsState()
    val service by vm.serviceRows.collectAsState()
    val dueCount = service.count { it.item.enabled && (it.status.level == com.autopilot.obd.ownership.ServiceSchedule.Level.DUE || it.status.level == com.autopilot.obd.ownership.ServiceSchedule.Level.SOON) }
    val car = listOf(
        Entry("My car", specs?.title?.takeIf { specs?.make != null } ?: "Identify your car", AppIcons.Car, AutoPilotColors.Brand, Routes.MY_CAR),
        Entry(
            "Fuel log",
            fuel?.average?.let { "Real mileage %.1f %s".format(it, if (fuel?.unit == "kg") "km/kg" else "km/L") } ?: "Fill-ups and real mileage",
            AppIcons.Fuel, AutoPilotColors.Amber, Routes.FUEL_LOG,
        ),
        Entry(
            "Service and papers",
            if (dueCount > 0) "$dueCount item${if (dueCount == 1) "" else "s"} due or due soon" else "Oil, PUC, insurance reminders",
            AppIcons.Clock, if (dueCount > 0) AutoPilotColors.Red else AutoPilotColors.Blue, Routes.SERVICE,
        ),
        Entry("Trips", if (trips.isEmpty()) "Logged automatically" else "${trips.size} trip${if (trips.size == 1) "" else "s"} with report cards", AppIcons.Leaf, AutoPilotColors.Green, Routes.TRIPS),
    )
    val tools = listOf(
        Entry("New vehicle check", "Inspect it before you accept it", AppIcons.Check, AutoPilotColors.Green, Routes.NEW_CHECK),
        Entry("Used-car check", "Score, checklist and PDF before you buy", AppIcons.Shield, AutoPilotColors.Purple, Routes.INSPECTION),
        Entry("Maker codes", "Your own codes for any make", AppIcons.Sliders, AutoPilotColors.Green, Routes.MAKER_CODES),
        Entry("Windshield HUD", "Mirrored speed and shift light", AppIcons.Gauge, AutoPilotColors.Amber, Routes.HUD),
        Entry("Adapter check", "Speed test and clone detection", AppIcons.Cpu, AutoPilotColors.Blue, Routes.ADAPTER_CHECK),
    )
    val saved = listOf(
        Entry("Recordings", if (recordings.size == 1) "1 saved session" else "${recordings.size} saved sessions", AppIcons.Record, AutoPilotColors.Red, Routes.RECORDINGS),
        Entry("Scan history", if (scans.size == 1) "1 saved scan" else "${scans.size} saved scans and PDF reports", AppIcons.Clock, AutoPilotColors.Purple, Routes.HISTORY),
    )
    val dashboards = listOf(
        Entry("Engine", "Gauges and fuel trims", AppIcons.Engine, AutoPilotColors.Brand, Routes.ENGINE),
        Entry("Fuel", "Level and consumption", AppIcons.Fuel, AutoPilotColors.Amber, Routes.FUEL),
        Entry("Electrical", "Voltage history", AppIcons.Battery, AutoPilotColors.Green, Routes.ELECTRICAL),
        Entry("Emissions", "Monitors and O2", AppIcons.Leaf, AutoPilotColors.Purple, Routes.EMISSIONS),
        Entry("Vehicle", "Speed and distance", AppIcons.Car, AutoPilotColors.Blue, Routes.VEHICLE),
    )
    val setup = listOf(
        Entry(
            "Adapter",
            if (connection == ConnectionState.CONNECTED) session.adapterInfo?.displayName ?: "Connected" else "Not connected",
            AppIcons.Plug,
            if (connection == ConnectionState.CONNECTED) AutoPilotColors.Green else AutoPilotColors.TextTertiary,
            Routes.CONNECT,
        ),
        Entry("Settings", "Units, theme, vehicle, data", AppIcons.Sliders, AutoPilotColors.Brand, Routes.SETTINGS),
        Entry("How to use the app", "Adapter, demo car and your data", AppIcons.Doc, AutoPilotColors.Brand, Routes.GUIDE),
    )

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("More", subtitle = "Saved data, dashboards and setup") }
        item { SectionHeading("Your car") }
        item { Rows(car, onNavigate) }
        item { SectionHeading("Tools") }
        item { Rows(tools, onNavigate) }
        item { SectionHeading("Saved data") }
        item { Rows(saved, onNavigate) }
        item { SectionHeading("Dashboards") }
        item {
            TwoColumnGrid(dashboards) { e, modifier ->
                InstrumentCard(modifier, onClick = { onNavigate(e.route) }, contentPadding = 14.dp) {
                    IconTile(e.icon, tint = e.tint, size = 38.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(com.autopilot.obd.ui.i18n.tr(e.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(com.autopilot.obd.ui.i18n.tr(e.subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        item { SectionHeading("Setup") }
        item { Rows(setup, onNavigate) }
    }
}

@Composable
private fun Rows(entries: List<Entry>, onNavigate: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        entries.forEach { e ->
            InstrumentCard(onClick = { onNavigate(e.route) }, contentPadding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(e.icon, tint = e.tint, size = 38.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(com.autopilot.obd.ui.i18n.tr(e.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(com.autopilot.obd.ui.i18n.tr(e.subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(AppIcons.Chevron, null, tint = AutoPilotColors.TextTertiary, modifier = Modifier.size(18.dp).padding(start = 2.dp))
                }
            }
        }
    }
}
