package com.autopilot.obd.coaching

import android.content.Context
import android.speech.tts.TextToSpeech
import com.autopilot.obd.core.logging.DiagnosticLog
import java.util.Locale

/**
 * Speaks coach events. Off by default. Uses the phone's own text-to-speech engine (offline on
 * most devices), keeps at least [minGapMs] between phrases so it never chatters, and never queues
 * a backlog: a new phrase replaces whatever was waiting.
 */
class VoiceCoach(context: Context, private val minGapMs: Long = 20_000) {
    private var ready = false
    private var lastSpokenMs = 0L
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            val locale = Locale.getDefault()
            if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) tts.language = locale else tts.language = Locale.ENGLISH
        } else {
            DiagnosticLog.w("Voice", "Text-to-speech unavailable (status $status)")
        }
    }

    var enabled: Boolean = false
    var imperial: Boolean = false
    /** Kinds of tip not to speak. */
    var muted: Set<String> = emptySet()

    fun speak(event: CoachEvent) {
        if (!enabled || !ready || event.type.category.name in muted) return
        val now = System.currentTimeMillis()
        if (now - lastSpokenMs < minGapMs) return
        lastSpokenMs = now
        tts.speak(com.autopilot.obd.ui.format.UnitText.localize(event.spoken, imperial), TextToSpeech.QUEUE_FLUSH, null, "coach-${event.atMs}")
    }

    fun shutdown() {
        runCatching { tts.stop(); tts.shutdown() }
    }
}
