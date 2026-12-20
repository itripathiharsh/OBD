package com.autopilot.obd.ui.screens.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autopilot.obd.ui.components.AppButton
import com.autopilot.obd.ui.components.AppIcons
import com.autopilot.obd.ui.components.ButtonKind
import com.autopilot.obd.ui.components.IconTile
import com.autopilot.obd.ui.theme.AutoPilotColors

private data class Page(val icon: ImageVector, val title: String, val points: List<String>)

private val pages = listOf(
    Page(
        AppIcons.Car,
        "What you need",
        listOf(
            "An ELM327 adapter: Bluetooth, Wi-Fi or USB.",
            "Plug it into the car's OBD port. It is usually under the dashboard, near the driver's knees.",
            "Turn the ignition on. The engine can be off for reading codes; it must run for live engine data.",
            "All BS-VI cars (sold from April 2020) have the port. Many older petrol cars do too; some older diesels do not answer.",
        ),
    ),
    Page(
        AppIcons.Pulse,
        "Cheap adapters are fine for the basics",
        listOf(
            "Any ELM327 reads and clears fault codes and shows live data.",
            "Many cheap ones are copies that answer slowly or miss some commands. The app tests yours when it connects.",
            "Features a weak adapter cannot do well are switched off, and the app says why, instead of showing wrong numbers.",
        ),
    ),
    Page(
        AppIcons.Doc,
        "Useful even without the adapter",
        listOf(
            "Fuel log: your real mileage from full-tank fills.",
            "Service and papers: oil change, insurance and PUC reminders.",
        ),
    ),
    Page(
        AppIcons.Play,
        "The demo car is for practice",
        listOf(
            "Tap Try demo to see how the app works before you buy or connect an adapter.",
            "The app makes up these values. They are not from your car.",
            "A bar at the top says Demo car the whole time. Tap Exit demo to leave it.",
            "With a real car it goes like this: car, adapter, phone. The same screens then show your own car.",
        ),
    ),
    Page(
        AppIcons.Shield,
        "Your data stays on this phone",
        listOf(
            "No account and no cloud. Trips, codes and reports are kept on the phone.",
            "Back it up to a file from Settings when you change phones.",
            "Notifications tell you about service due dates and new fault codes found while driving.",
        ),
    ),
)

/** First-time guide, also opened from More: short pages, then asks for notifications. Skippable. */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    var index by remember { mutableIntStateOf(0) }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onDone() }
    val page = pages[index]
    val last = index == pages.lastIndex
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1} / ${pages.size}", style = MaterialTheme.typography.labelMedium, color = AutoPilotColors.TextTertiary, modifier = Modifier.weight(1f))
                if (!last) AppButton("Skip", onDone, kind = ButtonKind.Ghost, compact = true)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                IconTile(page.icon, tint = AutoPilotColors.Brand, size = 56.dp)
                Spacer(Modifier.height(20.dp))
                Text(com.autopilot.obd.ui.i18n.tr(page.title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(16.dp))
                page.points.forEach {
                    Row(Modifier.padding(vertical = 6.dp)) {
                        Text("•", color = AutoPilotColors.Brand, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.width(10.dp))
                        Text(com.autopilot.obd.ui.i18n.tr(it), style = MaterialTheme.typography.bodyLarge, color = AutoPilotColors.TextSecondary)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (index > 0) AppButton("Back", { index-- }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                AppButton(
                    if (last) "Start" else "Next",
                    {
                        if (!last) index++
                        else if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else onDone()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
