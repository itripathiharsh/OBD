package com.autopilot.obd.ui.opening

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import com.autopilot.obd.R
import com.autopilot.obd.ui.i18n.tr
import java.time.LocalTime

private const val FADE_SECONDS = .28f

/** A slow frame while the app loads must not swallow part of the animation. */
private const val LONGEST_STEP = .05f

/** False when the user switched animations off in the phone's settings. */
fun openingAllowed(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

/** Plays once over the app, which loads underneath. A tap skips it. [onDone] is called when it has faded out. */
@Composable
fun OpeningAnimation(onDone: () -> Unit) {
    val scene = remember { OpeningScene() }
    val sky = remember { SkyTime.at(LocalTime.now().hour) }
    val done by rememberUpdatedState(onDone)
    var time by remember { mutableFloatStateOf(0f) }
    var fade by remember { mutableFloatStateOf(0f) }
    var skip by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (fade < 1f) withFrameNanos { now ->
            val step = ((now - last) / 1e9f).coerceIn(0f, LONGEST_STEP)
            last = now
            if (time < OpeningScene.END) time = (time + step).coerceAtMost(OpeningScene.END)
            if (skip || time >= OpeningScene.END) fade = (fade + step / FADE_SECONDS).coerceAtMost(1f)
        }
        done()
    }

    val greeting = tr("Have a safe\njourney")
    val brand = stringResource(R.string.app_name)
    Canvas(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = 1f - fade }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = tr("Skip")) { skip = true },
    ) {
        drawIntoCanvas { scene.draw(it.nativeCanvas, size.width, size.height, time, sky, greeting, brand) }
    }
}
