package com.autopilot.obd.ui.screens.connection

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.permissions.PermissionHelper
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.FilterChip
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.components.InstrumentCard
import com.autopilot.obd.ui.components.MetricRow
import com.autopilot.obd.ui.components.ScreenHeader
import com.autopilot.obd.ui.components.SectionHeading
import com.autopilot.obd.ui.components.StatePanel
import com.autopilot.obd.ui.components.StatusBadge
import com.autopilot.obd.ui.theme.AutoPilotColors

/**
 * Adapter discovery and connection.
 *
 * Each transport explains its requirement up front (pairing, joining the adapter's Wi-Fi, or the
 * fact that USB serial drivers are not bundled) instead of failing silently.
 */
@Composable
fun ConnectionScreen(
    vm: AutoPilotViewModel,
    initialMode: String? = null,
    onBack: () -> Unit,
    onConnected: () -> Unit,
) {
    val connection by vm.connection.collectAsState()
    val session by vm.sessionState.collectAsState()
    val state by vm.connectionState.collectAsState()
    val settings by vm.settings.collectAsState()
    val accessPoint by vm.accessPoint.collectAsState()
    val saved by vm.savedAdapter.collectAsState()

    var tab by remember {
        mutableStateOf(
            initialMode?.takeIf { it.isNotBlank() }
                ?.let { runCatching { ConnectionMode.valueOf(it) }.getOrNull() }
                ?: ConnectionMode.BLUETOOTH_CLASSIC,
        )
    }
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
    // and the user opens "Manage", closing immediately would make the tapped control appear dead.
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
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Connect",
                subtitle = "ELM327-compatible adapters",
                onBack = onBack,
                trailing = {
                    StatusBadge(
                        text = session.connectionState.label,
                        color = when (session.connectionState) {
                            ConnectionState.CONNECTED -> AutoPilotColors.Green
                            ConnectionState.ERROR -> AutoPilotColors.Red
                            ConnectionState.CONNECTING, ConnectionState.INITIALISING, ConnectionState.HANDSHAKING -> AutoPilotColors.Amber
                            else -> AutoPilotColors.TextTertiary
                        },
                        pulsing = connection.connecting,
                    )
                },
            )
        }

        if (connection.connecting) {
            item {
                InstrumentCard(accent = AutoPilotColors.Amber) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = AutoPilotColors.Amber)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(state.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                connection.connectingTo ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Initialising the adapter, negotiating the protocol and verifying the vehicle link " +
                            "before reporting success.",
                        style = MaterialTheme.typography.bodySmall,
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
                    icon = AppIcons.Alert,
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton("Dismiss", { vm.dismissError() }, kind = ButtonKind.Secondary, compact = true)
                            AppButton("Reset", { vm.disconnect() }, kind = ButtonKind.Ghost, compact = true)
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
                    icon = AppIcons.Alert,
                    action = { AppButton("OK", { vm.clearPermissionMessage() }, kind = ButtonKind.Secondary, compact = true) },
                )
            }
        }

        val idle = state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR
        saved?.let { last ->
            if (idle && !connection.connecting) item {
                InstrumentCard(accent = AutoPilotColors.Brand) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Last used", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary)
                            Text(last.name, style = MaterialTheme.typography.titleMedium)
                        }
                        AppButton("Connect", { vm.connectSaved() }, icon = AppIcons.Bolt, compact = true)
                    }
                    connection.savedNote?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Amber)
                    }
                }
            }
        }

        item { TransportTabs(selected = tab, onSelect = { tab = it }) }

        when (tab) {
            ConnectionMode.BLUETOOTH_CLASSIC -> {
                item {
                    TransportCard(
                        icon = AppIcons.Bluetooth,
                        title = "Bluetooth Classic",
                        body = "Most affordable ELM327 adapters use Bluetooth Classic (SPP). Pair the adapter once in " +
                            "Android Bluetooth settings, plug it into the OBD-II port, switch the ignition on, then " +
                            "select it here.",
                    ) {
                        AppButton(
                            label = if (connection.scanning) "Searching…" else "Find paired adapters",
                            onClick = { ensurePermissions(tab) { vm.refreshClassicDevices() } },
                            enabled = !connection.scanning,
                            icon = AppIcons.Search,
                        )
                    }
                }
                connection.scanError?.let { message ->
                    item { StatePanel("No adapters found", message, accent = AutoPilotColors.Amber, icon = AppIcons.Alert) }
                }
                if (connection.classicDevices.isNotEmpty()) {
                    item { SectionHeading("Paired devices (${connection.classicDevices.size})") }
                    items(connection.classicDevices, key = { it.id }) { device ->
                        DeviceRow(
                            icon = AppIcons.Bluetooth,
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
                    TransportCard(
                        icon = AppIcons.Bluetooth,
                        title = "Bluetooth Low Energy",
                        body = "BLE adapters expose different GATT layouts per vendor, so CarReadout looks for a " +
                            "writable and notifying characteristic and falls back to known profiles. A scan takes " +
                            "about 15 seconds and only finds adapters that are advertising.",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton(
                                label = if (connection.scanning) "Scanning…" else "Scan for adapters",
                                onClick = { ensurePermissions(tab) { vm.startBleScan() } },
                                enabled = !connection.scanning,
                                icon = AppIcons.Search,
                            )
                            if (connection.scanning) {
                                AppButton("Stop", { vm.stopBleScan() }, kind = ButtonKind.Secondary)
                            }
                        }
                    }
                }
                if (connection.bleDevices.isNotEmpty()) {
                    item { SectionHeading("Discovered (${connection.bleDevices.size})") }
                    items(connection.bleDevices, key = { it.id }) { device ->
                        DeviceRow(
                            icon = AppIcons.Bluetooth,
                            name = device.name,
                            detail = device.detail,
                            badge = device.profile?.displayName,
                            onConnect = { ensurePermissions(tab) { vm.connectBle(device) } },
                        )
                    }
                } else if (!connection.scanning) {
                    item {
                        StatePanel(
                            "No scan yet",
                            "Start a scan while the adapter is powered and within a few metres.",
                            accent = AutoPilotColors.TextTertiary,
                        )
                    }
                }
            }

            ConnectionMode.WIFI -> {
                item {
                    TransportCard(
                        icon = AppIcons.Wifi,
                        title = "Wi-Fi (TCP)",
                        body = "Wi-Fi ELM327 adapters create their own network. Join it in Android Wi-Fi settings, then " +
                            "use the address from the adapter's manual (commonly 192.168.0.10, port 35000).",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = wifiHost,
                                onValueChange = { wifiHost = it.trim() },
                                label = { Text("Host") },
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = wifiPort,
                                onValueChange = { value -> wifiPort = value.filter { it.isDigit() }.take(5) },
                                label = { Text("Port") },
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(112.dp),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton(
                                "Connect",
                                { ensurePermissions(tab) { vm.connectWifi(wifiHost, wifiPort.toIntOrNull() ?: 35000) } },
                                icon = AppIcons.Bolt,
                            )
                            AppButton(
                                label = if (connection.wifiTesting) "Testing…" else "Test port",
                                onClick = {
                                    vm.setWifiTarget(wifiHost, wifiPort.toIntOrNull() ?: 35000)
                                    vm.testWifi(wifiHost, wifiPort.toIntOrNull() ?: 35000)
                                },
                                kind = ButtonKind.Secondary,
                                enabled = !connection.wifiTesting,
                            )
                        }
                        connection.wifiTestResult?.let {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (it.startsWith("Port")) AutoPilotColors.Green else AutoPilotColors.Amber,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        MetricRow(
                            "Current Wi-Fi network",
                            accessPoint?.connectedSsid ?: "Not on Wi-Fi",
                            valueColor = if (accessPoint?.looksLikeAdapterAp == true) AutoPilotColors.Green else MaterialTheme.colorScheme.onSurface,
                        )
                        AppButton("Refresh network", { vm.refreshAccessPoint() }, kind = ButtonKind.Ghost, compact = true)
                    }
                }
                item { SectionHeading("Common defaults") }
                items(com.autopilot.obd.communication.wifi.WifiStateInspector.commonDefaults) { (host, port) ->
                    InstrumentCard(Modifier.fillMaxWidth(), onClick = { wifiHost = host; wifiPort = port.toString() }, contentPadding = 14.dp) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("$host:$port", style = MaterialTheme.typography.bodyMedium)
                            Text("Use", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            ConnectionMode.USB -> {
                item {
                    TransportCard(
                        icon = AppIcons.Usb,
                        title = "USB OTG",
                        accent = AutoPilotColors.Amber,
                        body = "USB serial adapters need a chip driver (FTDI, CH340, CP210x). This release lists USB " +
                            "devices and their interfaces but does not bundle drivers, so a USB connection is not " +
                            "available. Bluetooth and Wi-Fi adapters are fully supported.",
                    ) {
                        AppButton("Scan USB bus", { vm.refreshUsbDevices() }, kind = ButtonKind.Secondary, icon = AppIcons.Search)
                    }
                }
                if (connection.usbDevices.isNotEmpty()) {
                    item { SectionHeading("USB devices") }
                    items(connection.usbDevices, key = { it.id }) { device ->
                        DeviceRow(
                            icon = AppIcons.Usb,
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
                    TransportCard(
                        icon = AppIcons.Play,
                        title = "The demo car is for practice",
                        accent = AutoPilotColors.Amber,
                        body = "See how the app works without a car or an adapter. The app makes up these values. " +
                            "They are not from your car. Pick a healthy car or one with a fault, and leave any time with Exit demo.",
                    ) {}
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
            item { AdapterCapabilityCard(vm) }
        }

        item {
            Text(
                "Readings, trips and fault history stay in the app's private storage on this phone. Your VIN is sent " +
                    "to the US NHTSA database only if you turn on Online spec lookup in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = AutoPilotColors.TextTertiary,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun TransportTabs(selected: ConnectionMode, onSelect: (ConnectionMode) -> Unit) {
    val modes = listOf(
        ConnectionMode.BLUETOOTH_CLASSIC to "Bluetooth",
        ConnectionMode.BLE to "BLE",
        ConnectionMode.WIFI to "Wi-Fi",
        ConnectionMode.USB to "USB",
        ConnectionMode.DEMO to "Demo",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        modes.forEach { (mode, label) ->
            FilterChip(label = label, selected = selected == mode, onClick = { onSelect(mode) })
        }
    }
}

@Composable
private fun TransportCard(
    icon: ImageVector,
    title: String,
    body: String,
    accent: androidx.compose.ui.graphics.Color = AutoPilotColors.Brand,
    actions: @Composable () -> Unit,
) {
    InstrumentCard(accent = if (accent == AutoPilotColors.Brand) null else accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, tint = accent)
            Spacer(Modifier.width(12.dp))
            Text(com.autopilot.obd.ui.i18n.tr(title), style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(10.dp))
        Text(com.autopilot.obd.ui.i18n.tr(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        actions()
    }
}

@Composable
private fun DeviceRow(
    icon: ImageVector,
    name: String,
    detail: String,
    badge: String?,
    enabled: Boolean = true,
    onConnect: () -> Unit,
) {
    InstrumentCard(
        Modifier.fillMaxWidth(),
        onClick = if (enabled) onConnect else null,
        contentPadding = 14.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, tint = if (enabled) AutoPilotColors.Brand else AutoPilotColors.TextTertiary, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (badge != null) {
                    Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) MaterialTheme.colorScheme.primary else AutoPilotColors.Amber,
                        maxLines = 1,
                    )
                }
            }
            if (enabled) {
                Spacer(Modifier.width(8.dp))
                Icon(AppIcons.Chevron, contentDescription = "Connect", tint = AutoPilotColors.TextTertiary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun ScenarioRow(scenario: DemoScenario, selected: Boolean, onClick: () -> Unit, onStart: () -> Unit) {
    InstrumentCard(
        Modifier.fillMaxWidth(),
        accent = if (selected) MaterialTheme.colorScheme.primary else null,
        onClick = onClick,
        contentPadding = 14.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(AppIcons.Check, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(12.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(scenario.label, style = MaterialTheme.typography.titleSmall)
                Text(scenario.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (selected) {
            Spacer(Modifier.height(12.dp))
            AppButton("Start this scenario", onStart, modifier = Modifier.fillMaxWidth(), icon = AppIcons.Play)
        }
    }
}

@Composable
private fun ConnectedPanel(vm: AutoPilotViewModel, onDisconnect: () -> Unit) {
    val session by vm.sessionState.collectAsState()
    InstrumentCard(accent = AutoPilotColors.Green) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(AppIcons.Check, tint = AutoPilotColors.Green)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Connected", style = MaterialTheme.typography.titleMedium, color = AutoPilotColors.Green)
                Text(
                    session.adapterInfo?.displayName ?: "Adapter",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        MetricRow("Firmware", session.adapterInfo?.firmware ?: "Not reported")
        MetricRow("Protocol", session.protocol?.name ?: "—")
        MetricRow("Protocol detail", session.protocolDescription ?: "—")
        MetricRow("Adapter voltage", session.adapterInfo?.voltage?.let { "%.1f V".format(it) } ?: "—")
        MetricRow("Supported PIDs", session.supportedPids.size.toString())
        MetricRow("Initialisation", "${session.initialisationMs} ms")
        MetricRow("VIN", session.vin ?: "Not reported")
        session.warnings.forEach { warning ->
            Spacer(Modifier.height(6.dp))
            Text(warning, style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.Amber)
        }
        Spacer(Modifier.height(14.dp))
        AppButton("Disconnect", onDisconnect, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth())
    }
}
