package com.autopilot.obd.ui.screens.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.AutoPilotViewModel
import com.autopilot.obd.ui.theme.AutoPilotColors

/** Choose, order and remove the tiles under the two big gauges. */
@Composable
fun DashboardEditor(vm: AutoPilotViewModel, current: List<Int>, onDone: () -> Unit) {
    var list by remember { mutableStateOf(current) }
    var adding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val session by vm.sessionState.collectAsState()
    val choices = remember { vm.dashboardChoices() }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (adding) "Add a tile" else "Dashboard tiles") },
        text = {
            if (adding) {
                Column {
                    OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(
                        if (session.supportedPids.isEmpty()) "Not connected: showing every sensor. Ones your car does not report will stay empty."
                        else "Only sensors your car reports are listed.",
                        style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary, modifier = Modifier.padding(vertical = 6.dp),
                    )
                    val shown = choices.filter { it.pid !in list && (query.isBlank() || it.name.contains(query, true) || it.shortName.contains(query, true)) }
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(shown, key = { it.pid }) { d ->
                            Text(
                                d.name + if (d.unit.isNotBlank()) "  (${d.unit})" else "",
                                modifier = Modifier.fillMaxWidth().clickable { list = list + d.pid; adding = false; query = "" }.padding(vertical = 10.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Shown in this order, two per row. Engine speed and road speed always stay as the big gauges.", style = MaterialTheme.typography.bodySmall, color = AutoPilotColors.TextTertiary)
                    list.forEachIndexed { i, pid ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(PidRegistry.find(pid)?.name ?: "PID %02X".format(pid), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(enabled = i > 0, onClick = { list = list.toMutableList().apply { add(i - 1, removeAt(i)) } }) { Text("↑") }
                            TextButton(enabled = i < list.lastIndex, onClick = { list = list.toMutableList().apply { add(i + 1, removeAt(i)) } }) { Text("↓") }
                            TextButton(enabled = list.size > 1, onClick = { list = list - pid }) { Text("✕") }
                        }
                    }
                    Row {
                        TextButton(enabled = list.size < AutoPilotViewModel.MAX_DASHBOARD, onClick = { adding = true }) { Text("Add a tile") }
                        TextButton(onClick = { list = AutoPilotViewModel.DEFAULT_DASHBOARD }) { Text("Reset") }
                    }
                }
            }
        },
        confirmButton = { if (!adding) TextButton(onClick = { vm.setDashboard(list); onDone() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { if (adding) adding = false else onDone() }) { Text(if (adding) "Back" else "Cancel") } },
    )
}
