package com.autopilot.obd.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import com.autopilot.obd.ui.i18n.Lang
import com.autopilot.obd.ui.opening.OpeningScene
import com.autopilot.obd.ui.opening.SkyTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpeningTest {
    @After fun reset() = Lang.set("")

    @Test fun skyFollowsTheClock() {
        val expected = mapOf(
            0 to SkyTime.NIGHT, 4 to SkyTime.NIGHT, 5 to SkyTime.MORNING, 8 to SkyTime.MORNING, 9 to SkyTime.DAY,
            16 to SkyTime.DAY, 17 to SkyTime.EVENING, 18 to SkyTime.EVENING, 19 to SkyTime.NIGHT, 23 to SkyTime.NIGHT,
        )
        expected.forEach { (hour, sky) -> assertEquals("hour $hour", sky, SkyTime.at(hour)) }
    }

    @Test fun greetingIsTranslated() {
        Lang.set("hi")
        assertEquals("आपकी यात्रा\nशुभ हो", Lang.tr("Have a safe\njourney"))
    }

    private fun frame(t: Float, sky: SkyTime, w: Int = 390, h: Int = 844): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            OpeningScene().draw(Canvas(it), w.toFloat(), h.toFloat(), t, sky, "Have a safe\njourney", "CarReadout")
        }

    @Test fun eachTimeOfDayHasItsOwnSkyAndAllEndOnTheSameLogo() {
        val skies = SkyTime.entries.map { frame(2f, it).getPixel(20, 420) }
        assertEquals(skies.size, skies.toSet().size)
        val ends = SkyTime.entries.map { frame(OpeningScene.END, it) }
        ends.forEach { assertEquals(true, it.sameAs(ends[0])) }
        assertNotEquals(ends[0].getPixel(5, 5), ends[0].getPixel(145, 404)) // the C of the logo is there
    }

    @Test fun fillsWideAndTallScreensToTheEdge() {
        for ((w, h) in listOf(1280 to 800, 360 to 900)) {
            val b = frame(2f, SkyTime.DAY, w, h)
            for ((x, y) in listOf(0 to 0, w - 1 to 0, 0 to h / 2, w - 1 to h / 2)) {
                assertNotEquals("$w x $h at $x,$y", 0xFF03060F.toInt(), b.getPixel(x, y))
            }
        }
    }

    /** Writes sample frames to build/opening-frames for looking at. */
    @Test fun writesFramesForReview() {
        val dir = File("build/opening-frames").apply { mkdirs() }
        fun save(name: String, b: Bitmap) = File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        SkyTime.entries.forEach { save("sky-${it.name.lowercase()}", frame(2f, it)) }
        listOf(.4f, .75f, 1.1f, 2.6f, 2.8f, 2.95f, 3.1f, 3.8f).forEach { save("t-%.2f".format(java.util.Locale.US, it), frame(it, SkyTime.EVENING)) }
        save("wide", frame(2f, SkyTime.MORNING, 1280, 800))
    }
}
