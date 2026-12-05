package com.autopilot.obd.ui.screens.connection

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.permissions.AppPermission
import com.autopilot.obd.core.permissions.PermissionHelper
import com.autopilot.obd.diagnostics.dtc.Readiness
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors

/**
 * Adapter discovery and connection.
 *
 * Tabs map to transports. Every transport explains its requirement up front (pairing, joining the
 * adapter's Wi-Fi, or the fact that USB serial drivers are not bundled) instead of failing silently.
 */
@Composable
fun ConnectionScreen(vm: AutoPilotViewModel, onBack: () -> Unit, onConnected: () -> Unit) {
    val connection by vm.connection.collectAsState()
    val session by vm.sessionState.collectAsState()
    val state by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val accessPoint by vm.accessPoint.collectAsState()
    val context = LocalContext.current

    var tab by remember { mutableStateOf(ConnectionMode.BLUETOOTH_CLASSIC) }
    var demoScenario by remember { mutableStateOf(DemoScenario.PETROL_NORMAL) }
    var wifiHost by remember(settings.wifiHost) { mutableStateOf(settings.wifiHost) }
    var wifiPort by remember(settings.wifiPort) { mutableStateOf(settings.wifiPort.toString()) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val missing = result.filterValues { !it }.keys.toList()
        if (missing.isEmpty()) {
            when (tab) {
                ConnectionMode.BLUETOOTH_CLASSIC -> vm.refreshClassicDevices()
                ConnectionMode.BLE -> vm.startBleScan()
                else -> Unit
            }
        } else {
            vm.notePermissionsMissing(tab, PermissionHelper.requiredFor(tab).filter { it.manifestName in missing })
        }
    }

    // Only auto-dismiss after a connection started from this screen. If the app is already connected
    // and the user opens "Manage" (or starts another scenario), closing immediately would make the
    // tapped control appear to do nothing.
    var connectionRequested by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (connectionRequested && state == ConnectionState.CONNECTED) onConnected()
    }

    fun ensurePermissions(mode: ConnectionMode, then: () -> Unit) {
        val missing = vm.missingPermissions(mode)
        if (missing.isEmpty()) {
            connectionRequested = true
            then()
        } else {
            vm.notePermissionsMissing(mode, missing)
            permissionLauncher.launch(missing.map { it.manifestName }.toTypedArray())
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
                    Text("Connection", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Generic OBD-II · ELM327 compatible",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusBadge(
                    text = session.connectionState.label,
                    color = when (session.connectionState) {
                        ConnectionState.CONNECTED -> AutoPilotColors.Green
                        ConnectionState.ERROR -> AutoPilotColors.Red
                        ConnectionState.CONNECTING, ConnectionState.INITIALISING, ConnectionState.HANDSHAKING -> AutoPilotColors.Amber
                        else -> AutoPilotColors.TextTertiary
                    },
                    filled = true,
                    pulsing = connection.connecting,
                )
            }
        }

        if (connection.connecting) {
            item {
                InstrumentCard(accent = AutoPilotColors.Amber) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AutoPilotColors.Amber)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = state.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = AutoPilotColors.Amber,
                            )
                            Text(
                                text = connection.connectingTo ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Initialising adapter, negotiating protocol and verifying the vehicle link before " +
                            "reporting success.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AutoPilotColors.TextTertiary,
                    )
                }
            }
        }

        connection.lastError?.let { error ->
            item {
                StatePanel(
                    title = "Connection problem",
                    message = error,
                    accent = AutoPilotColors.Red,
                    action = {
                        Row {
                            OutlinedButton(onClick = { vm.dismissError() }) { Text("Dismiss") }
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { vm.disconnect() }) { Text("Reset connection") }
                        }
                    },
                )
            }
        }

        connection.permissionMessage?.let { message ->
            item {
                StatePanel(
                    title = "Permission required",
                    message = message + " Each permission is requested only for the transport you selected.",
                    accent = AutoPilotColors.Amber,
                    action = { TextButton(onClick = { vm.clearPermissionMessage() }) { Text("OK") } },
                )
            }
        }

        item { TransportTabs(selected = tab, onSelect = { tab = it }) }

        when (tab) {
            ConnectionMode.BLUETOOTH_CLASSIC -> {
                item {
                    InstrumentCard {
                        Text("Bluetooth Classic (SPP)", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Most inexpensive ELM327 adapters are Bluetooth Classic devices. Pair the adapter " +
                                "once in Android Bluetooth settings, plug it into the OBD-II port, switch the " +
                                "ignition on, then select it here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { ensurePermissions(tab) { vm.refreshClassicDevices() } },
                            enabled = !connection.scanning,
                        ) {
                            if (connection.scanning) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text("Find paired adapters")
                        }
                    }
                }
                connection.scanError?.let { message ->
                    item { StatePanel("No adapters", message, accent = AutoPilotColors.Amber) }
                }
                if (connection.classicDevices.isNotEmpty()) {
                    item { SectionHeading("Paired devices (${connection.classicDevices.size})") }
                    items(connection.classicDevices, key = { it.id }) { device ->
                        DeviceRow(
                            name = device.name,
                            detail = device.detail,
                            badge = if (device.profile != null) "ELM327 profile" else null,
                            onConnect = { ensurePermissions(tab) { vm.connectClassic(device) } },
                        )
                    }
                }
            }

            ConnectionMode.BLE -> {
                item {
                    InstrumentCard {
                        Text("Bluetooth Low Energy", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "BLE adapters expose different GATT layouts per vendor, so AutoPilot auto-discovers a " +
                                "writable/notify characteristic and falls back to known profiles. Scanning takes 15 " +
                                "seconds and only finds devices that are advertising.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row {
                            Button(onClick = { ensurePermissions(tab) { vm.startBleScan() } }, enabled = !connection.scanning) {
                                Text(if (connection.scanning) "Scanning…" else "Scan for BLE adapters")
                            }
                            if (connection.scanning) {
                                Spacer(Modifier.width(10.dp))
                                TextButton(onClick = { vm.stopBleScan() }) { Text("Stop") }
                            }
                        }
                    }
                }
                if (connection.bleDevices.isNotEmpty()) {
                    item { SectionHeading("Discovered (${connection.bleDevices.size})") }
                    items(connection.bleDevices, key = { it.id }) { device ->
                        DeviceRow(
                            name = device.name,
                            detail = device.detail,
                            badge = device.profile?.displayName,
                            onConnect = { ensurePermissions(tab) { vm.connectBle(device) } },
                        )
                    }
                } else if (!connection.scanning) {
                    item {
                        StatePanel(
                            "Scanning not started",
                            "Start a scan while the adapter is powered and within a few metres.",
                            accent = AutoPilotColors.TextTertiary,
                        )
                    }
                }
            }

            ConnectionMode.WIFI -> {
                item {
                    InstrumentCard {
                        Text("Wi-Fi (TCP)", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Wi-Fi ELM327 adapters create their own network. Join it in Android Wi-Fi settings, then " +
                                "use the IP shown in the adapter's manual (commonly 192.168.0.10 on port 35000).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = wifiHost,
                                onValueChange = { wifiHost = it.trim() },
                                label = { Text("Host") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = wifiPort,
                                onValueChange = { value -> wifiPort = value.filter { it.isDigit() }.take(5) },
                                label = { Text("Port") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(110.dp),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row {
                            Button(
                                onClick = { ensurePermissions(tab) { vm.connectWifi(wifiHost, wifiPort.toIntOrNull() ?: 35000) } },
                            ) { Text("Connect") }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = {
                                    vm.setWifiTarget(wifiHost, wifiPort.toIntOrNull() ?: 35000)
                                    vm.testWifi(wifiHost, wifiPort.toIntOrNull() ?: 35000)
                                },
                                enabled = !connection.wifiTesting,
                            ) {
                                Text(if (connection.wifiTesting) "Testing…" else "Test port")
                            }
                        }
                        connection.wifiTestResult?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (it.startsWith("Port")) AutoPilotColors.Green else AutoPilotColors.Amber,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Detected access point", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary)
                        Text(
                            accessPoint?.connectedSsid ?: "Not on Wi-Fi",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (accessPoint?.looksLikeAdapterAp == true) AutoPilotColors.Green else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { vm.refreshAccessPoint() }) { Text("Refresh network") }
                    }
                }
                item {
                    Text("Common defaults", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                }
                items(
                    com.autopilot.obd.communication.wifi.WifiStateInspector.commonDefaults,
                ) { (host, port) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .clickable { wifiHost = host; wifiPort = port.toString() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("$host:$port", style = MaterialTheme.typography.bodyMedium)
                        Text("Use", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            ConnectionMode.USB -> {
                item {
                    InstrumentCard(accent = AutoPilotColors.Amber) {
                        Text("USB OTG", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "USB serial adapters need a chip driver (FTDI, CH340, CP210x). This release enumerates USB " +
                                "devices and reports their interfaces, but does not bundle proprietary drivers, so " +
                                "USB connection is not available. Bluetooth and Wi-Fi adapters are fully supported.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { vm.refreshUsbDevices() }) { Text("Scan USB bus") }
                    }
                }
                if (connection.usbDevices.isNotEmpty()) {
                    item { SectionHeading("USB devices") }
                    items(connection.usbDevices, key = { it.id }) { device ->
                        DeviceRow(
                            name = device.name,
                            detail = device.detail,
                            badge = "Driver not bundled",
                            enabled = false,
                            onConnect = { vm.connectUsb(device) },
                        )
                    }
                }
            }

            ConnectionMode.DEMO -> {
                item {
                    InstrumentCard(accent = AutoPilotColors.Amber) {
                        Text("Demo mode", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "A complete simulated vehicle runs through the same parser, decoders, scheduler and " +
                                "database as real hardware. Every value is marked DEMO. Nothing here claims to be a " +
                                "real measurement.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item { SectionHeading("Scenarios") }
                items(vm.demoScenarios()) { scenario ->
                    ScenarioRow(
                        scenario = scenario,
                        selected = demoScenario == scenario,
                        onClick = { demoScenario = scenario },
                        onStart = {
                            connectionRequested = true
                            vm.connectDemo(scenario)
                        },
                    )
                }
            }
        }

        if (state == ConnectionState.CONNECTED) {
            item { ConnectedPanel(vm = vm, onDisconnect = { vm.disconnect() }) }
        }

        item {
            Text(
                "AutoPilot never uploads VIN, telemetry or diagnostic history. All data stays in the app's " +
                    "private storage on this device.",
                style = MaterialTheme.typography.labelSmall,
                color = AutoPilotColors.TextTertiary,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun TransportTabs(selected: ConnectionMode, onSelect: (ConnectionMode) -> Unit) {
    val modes = listOf(
        ConnectionMode.BLUETOOTH_CLASSIC to "BT Classic",
        ConnectionMode.BLE to "BLE",
        ConnectionMode.WIFI to "Wi-Fi",
        ConnectionMode.USB to "USB",
        ConnectionMode.DEMO to "Demo",
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        modes.forEach { (mode, label) ->
            val isSelected = selected == mode
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface)
                    .clickable { onSelect(mode) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    name: String,
    detail: String,
    badge: String?,
    enabled: Boolean = true,
    onConnect: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(enabled = enabled, onClick = onConnect)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.TextTertiary, maxLines = 1)
        }
        if (badge != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                badge,
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) MaterialTheme.colorScheme.primary else AutoPilotColors.Amber,
                maxLines = 1,
            )
        }
        if (enabled) {
            Spacer(Modifier.width(8.dp))
            Text("Connect", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ScenarioRow(scenario: DemoScenario, selected: Boolean, onClick: () -> Unit, onStart: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
            )
            Spacer(Modifier.width(10.dp))
            Text(scenario.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (selected) {
                TextButton(onClick = onStart, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                    Text("Start", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            scenario.description,
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
            modifier = Modifier.padding(start = 24.dp),
        )
    }
}

@Composable
private fun ConnectedPanel(vm: AutoPilotViewModel, onDisconnect: () -> Unit) {
    val session by vm.sessionState.collectAsState()
    InstrumentCard(accent = AutoPilotColors.Green) {
        Text("Connected", style = MaterialTheme.typography.titleMedium, color = AutoPilotColors.Green)
        Spacer(Modifier.height(6.dp))
        Text(session.adapterInfo?.displayName ?: "Adapter", style = MaterialTheme.typography.bodyMedium)
        Text(
            session.adapterInfo?.firmware ?: "Firmware not reported",
            style = MaterialTheme.typography.labelSmall,
            color = AutoPilotColors.TextTertiary,
        )
        Spacer(Modifier.height(8.dp))
        InfoLine("Protocol", session.protocol?.name ?: "—")
        InfoLine("Protocol detail", session.protocolDescription ?: "—")
        InfoLine("Adapter voltage", session.adapterInfo?.voltage?.let { "%.1f V".format(it) } ?: "—")
        InfoLine("Supported PIDs", session.supportedPids.size.toString())
        InfoLine("Initialisation", "${session.initialisationMs} ms")
        InfoLine("VIN", session.vin ?: "Not reported")
        session.warnings.forEach { warning ->
            Spacer(Modifier.height(6.dp))
            Text("• $warning", style = MaterialTheme.typography.labelSmall, color = AutoPilotColors.Amber)
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
