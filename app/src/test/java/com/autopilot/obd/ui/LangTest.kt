package com.autopilot.obd.ui

import com.autopilot.obd.ui.i18n.Lang
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LangTest {
    @After fun reset() = Lang.set("")

    @Test fun hindiTranslatesKnownLabelsAndKeepsTheRestInEnglish() {
        Lang.set("hi")
        assertEquals("होम", Lang.tr("Home"))
        assertEquals("Freeze frame at 10:42", Lang.tr("Freeze frame at 10:42"))
    }

    @Test fun englishIsUnchanged() {
        Lang.set("en")
        assertEquals("Home", Lang.tr("Home"))
    }
}
