package com.autopilot.obd.ui.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * App language. English text is the key; a translation is looked up and anything not translated yet stays in
 * English, so a screen is never blank or wrong, only partly translated.
 *
 * Kept in Compose state, so changing the language redraws the app at once without restarting it.
 */
object Lang {
    /** "" follows the phone's language, otherwise a tag such as "hi" or "en". */
    var choice by mutableStateOf("")
        private set

    fun set(tag: String) { choice = tag }

    val code: String get() = choice.ifBlank { Locale.getDefault().language }

    val isHindi: Boolean get() = code == "hi"

    fun tr(english: String): String = if (isHindi) Hindi.words[english] ?: HindiNewVehicle.words[english] ?: english else english

    /** Choices for the Settings picker: tag to name written in that language. */
    val options = listOf("" to "Phone language", "en" to "English", "hi" to "हिन्दी (Hindi)")
}

/** Shorthand for [Lang.tr]. */
fun tr(english: String): String = Lang.tr(english)
