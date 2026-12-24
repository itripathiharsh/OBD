package com.autopilot.obd.newvehicle

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.Answer
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.EngineRun
import com.autopilot.obd.inspection.GuidedTests
import com.autopilot.obd.reports.pdf.NewVehiclePdfWriter
import com.autopilot.obd.ui.i18n.Lang
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Needs a phone or emulator: the PC test environment cannot create PDF files. */
@RunWith(AndroidJUnit4::class)
class NewVehiclePdfTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun reset() = Lang.set("")

    private fun photo(name: String, w: Int, h: Int) = File(context.cacheDir, "pdftest/$name").apply {
        parentFile!!.mkdirs()
        outputStream().use { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120, 40, 40)) }.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    /** Draws every page to a picture next to the PDF, so a person can look at them, and returns how many there are. */
    private fun pages(file: File, name: String): Int = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { pdf ->
            repeat(pdf.pageCount) { i ->
                pdf.openPage(i).use { p ->
                    val b = Bitmap.createBitmap(p.width * 3 / 2, p.height * 3 / 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    File(context.cacheDir, "pdftest/$name-$i.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            pdf.pageCount
        }
    }

    @Test fun everyKindOfReportOpensInBothLanguages() {
        val answers = NewChecklist.items.filter { it.zone.visit == Visit.FIRST }.associate { it.id to Answer(CheckStatus.GOOD) }.toMutableMap()
        answers["vin"] = Answer(CheckStatus.PROBLEM, "Last digit is different. ".repeat(8), listOf("vin-1766500000000.jpg"))
        answers["r.paint"] = Answer(CheckStatus.PROBLEM, "", listOf("r.paint-1766500100000.jpg", "r.paint-1766500200000.jpg", "gone-1.jpg"))
        answers.remove("wipers")
        val v = NewVehicleEntity(
            id = 1, createdAtMs = 1, updatedAtMs = 1_766_500_300_000, title = "Red Nexon", vin = "MA3FJEB1S00123456", dashKm = 42.0, dealer = "City Motors", answers = NewJson.write(answers),
            scan = ScanValues(1, vin = "MA3FJEB1S00123456", codesRead = true, kmSinceClear = 40.0, volts = 14.1, rpm = 800.0).toJson(),
            tests = TestValues(
                1, EngineRun(24.0, 22.0, 12.6, 9.1, false, 14.1, 14.3, 24.0, 92.0, true, 500, 780.0, 9.0, 24.0, 84, 3),
                GuidedTests.PedalValues(true, 90, 98.0, 4.0, 0), GuidedTests.SensorValues(100, 0.7, 20, 100, 0.1, 1, 0.65),
            ).toJson(),
        )
        val stamped = { names: List<String> ->
            names.filter { it != "gone-1.jpg" }.mapNotNull { n ->
                val tall = n.startsWith("vin")
                PhotoStamp.stamp(photo(n, if (tall) 600 else 1200, if (tall) 1000 else 800), File(context.cacheDir, "pdftest/out/$n"), PhotoStamp.lines(n, v.vin, "-"))?.let { n to it }
            }.toMap()
        }
        val writer = NewVehiclePdfWriter(context)
        for (lang in listOf("en", "hi")) {
            Lang.set(lang)
            mapOf(
                "full" to v, "empty" to v.copy(answers = "{}", scan = "{}", tests = "{}", vin = null, dashKm = null, dealer = null), "quick" to v.copy(quick = true),
                "bike" to v.with(NewSetup(VehicleKind.BIKE, NewFuel.ELECTRIC)), "delivery" to v.copy(visit = "DELIVERY", scanRefused = true, rechecks = NewJson.writeRechecks(mapOf("vin" to true))),
            ).forEach { (name, entity) ->
                val file = writer.export(entity, stamped).file
                assertTrue("$lang $name", pages(file, "$lang-$name") in 1..20)
            }
        }
    }
}
