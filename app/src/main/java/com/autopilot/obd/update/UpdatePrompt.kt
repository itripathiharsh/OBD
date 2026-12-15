package com.autopilot.obd.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** How often an open app looks whether the next check is due. */
private const val RECHECK_MS = 10 * 60_000L

/**
 * Checks GitHub when the app comes to the front and while it stays open, and shows the update dialog whenever there
 * is something to say. While [busy] (a real car is connected) no new check starts, so nothing pops up while driving.
 */
@Composable
fun UpdatePrompt(busy: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by AppUpdater.state.collectAsState()

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(busy, lifecycle) {
        if (!busy) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { AppUpdater.checkAutomatically(context.applicationContext); delay(RECHECK_MS) }
        }
    }

    fun size(info: UpdateInfo) = if (info.apkSizeBytes > 0) " (%.1f MB)".format(Locale.US, info.apkSizeBytes / 1_048_576.0) else ""

    when (val s = state) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = { AppUpdater.dismiss() },
            title = { Text("Update available") },
            text = {
                Column {
                    Text("Version ${s.info.version} is ready. You have ${AppUpdater.currentVersion}.", style = MaterialTheme.typography.bodyMedium)
                    if (s.info.notes.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text("What's new", style = MaterialTheme.typography.titleSmall)
                        Text(
                            s.info.notes.replace("**", "").replace(Regex("(?m)^#+ *"), "").replace(Regex("(?m)^- "), "• "),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    Button({ scope.launch { AppUpdater.download(context.applicationContext, s.info) } }) { Text("Update now" + size(s.info)) }
                    Row {
                        TextButton({ AppUpdater.skip(context, s.info) }) { Text("Skip version") }
                        TextButton({ AppUpdater.dismiss() }) { Text("Later") }
                    }
                }
            },
        )
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading ${s.info.version}") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("${(s.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {},
        )
        is UpdateState.ReadyToInstall -> AlertDialog(
            onDismissRequest = { AppUpdater.dismiss() },
            title = { Text("Ready to install ${s.info.version}") },
            text = {
                Text(
                    "Tap Install and confirm in Android's installer. If Android asks, allow CarReadout to install apps, then come back here. " +
                        "Your data, vehicles and recordings are kept.",
                )
            },
            confirmButton = { TextButton({ AppUpdater.install(context, s.info, s.file) }) { Text("Install") } },
            dismissButton = { TextButton({ AppUpdater.dismiss() }) { Text("Later") } },
        )
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = { AppUpdater.dismiss() },
            title = { Text("Update problem") },
            text = { Text(s.message) },
            confirmButton = {
                s.info?.let { info -> TextButton({ scope.launch { AppUpdater.download(context.applicationContext, info) } }) { Text("Retry") } }
                    ?: TextButton({ AppUpdater.dismiss() }) { Text("OK") }
            },
            dismissButton = { if (s.info != null) TextButton({ AppUpdater.dismiss() }) { Text("Cancel") } },
        )
        UpdateState.UpToDate -> AlertDialog(
            onDismissRequest = { AppUpdater.dismiss() },
            title = { Text("You're up to date") },
            text = { Text("CarReadout ${AppUpdater.currentVersion} is the newest version.") },
            confirmButton = { TextButton({ AppUpdater.dismiss() }) { Text("OK") } },
        )
        else -> Unit
    }
}
