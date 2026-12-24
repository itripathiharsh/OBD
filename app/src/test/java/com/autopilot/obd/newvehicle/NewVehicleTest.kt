package com.autopilot.obd.newvehicle

import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.Answer
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.ui.i18n.Hindi
import com.autopilot.obd.ui.i18n.HindiNewVehicle
import com.autopilot.obd.ui.i18n.Lang
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The checklist, the rules behind the result, the judgement of a scan, and the Hindi wording. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class NewVehicleTest {
    @Before fun english() = Lang.set("en")
    @After fun reset() = Lang.set("")

    private val everySetup = VehicleKind.entries.flatMap { k -> NewFuel.forKind(k).flatMap { f -> listOf(false, true).flatMap { q -> listOf(emptySet(), Feature.forKind(k).toSet()).map { NewSetup(k, f, it, q) } } } }

    private fun check(setup: NewSetup = NewSetup(), visit: Visit = Visit.FIRST, answers: Map<String, CheckStatus> = emptyMap(), rest: CheckStatus? = CheckStatus.GOOD, fixed: Map<String, Boolean> = emptyMap()): NewVehicleEntity {
        val all = setup.items.mapNotNull { i -> (answers[i.id] ?: rest)?.let { i.id to Answer(it) } }.toMap()
        return NewVehicleEntity(createdAtMs = 1, updatedAtMs = 1, title = "Red Nexon", visit = visit.name, answers = NewJson.write(all), rechecks = NewJson.writeRechecks(fixed)).with(setup)
    }

    // ------------------------------------------------------------------ checklist

    @Test fun everyCheckIsUniqueAndComplete() {
        assertEquals(NewChecklist.items.size, NewChecklist.items.map { it.id }.toSet().size)
        NewChecklist.items.forEach { i ->
            val t = i.english
            listOf(t.title, t.how, t.good, t.problem, t.action).forEach { assertTrue(i.id, it.isNotBlank()) }
            assertFalse("a STOP check can not be waved away: ${i.id}", i.stop && (i.mayNotApply || i.optional))
            assertTrue("ids are used in file names: ${i.id}", i.id.matches(Regex("[A-Za-z0-9.]+")))
        }
    }

    @Test fun onlyFittingChecksAreShown() {
        fun ids(s: NewSetup) = s.items.map { it.id }.toSet()
        val petrol = ids(NewSetup())
        assertFalse("sunroof" in petrol); assertFalse("hud" in petrol); assertFalse("cngvalve" in petrol); assertFalse("soh" in petrol)
        assertTrue("sunroof" in ids(NewSetup(features = setOf(Feature.SUNROOF))))
        assertTrue(ids(NewSetup(fuel = NewFuel.CNG)).containsAll(listOf("cngvalve", "gassmell", "cngpapers")))
        val ev = ids(NewSetup(fuel = NewFuel.ELECTRIC))
        assertTrue(ev.containsAll(listOf("earthing", "v2l", "release", "soh")))
        assertFalse("an electric car has no engine oil", "oil" in ev)
        assertFalse("two-wheelers have no scan", NewSetup(VehicleKind.BIKE).hasScan)
        everySetup.forEach { s ->
            Zone.entries.filter { it.outside }.forEach { z -> if (!s.quick) assertTrue("$s $z", s.items.any { it.zone == z }) }
            assertTrue("$s", s.items.any { it.stop && it.zone.visit == Visit.FIRST })
            assertTrue("$s delivery", s.items.any { it.zone.visit == Visit.DELIVERY })
        }
    }

    @Test fun thePointsOfTheReviewAreAllThere() {
        val all = NewChecklist.byId.keys
        assertTrue(all.containsAll(listOf("pinch", "keyless", "immobiliser", "gauge", "earthing", "v2l", "release", "esim", "hud", "lender", "p.lender")))
        assertTrue(NewChecklist.items.any { it.zone == Zone.REAR && "heating line" in it.english.title.lowercase() })
        assertTrue("the paint gauge is optional", NewChecklist.byId["gauge"]!!.optional)
    }

    @Test fun theShortVersionStaysShort() {
        everySetup.filter { it.quick }.forEach { s ->
            val first = s.items.count { it.zone.visit == Visit.FIRST }
            assertTrue("$s has $first", first in 8..30)
        }
    }

    @Test fun switchingToATwoWheelerDropsCarEquipment() {
        val v = check().with(NewSetup(VehicleKind.BIKE, features = setOf(Feature.SUNROOF, Feature.CONNECTED)))
        assertEquals(setOf(Feature.CONNECTED), v.setup.features)
    }

    // ------------------------------------------------------------------ result

    @Test fun aGoodCheckIsAcceptedInEverySetup() = everySetup.forEach { s ->
        Visit.entries.forEach { assertEquals("$s $it", NewVerdict.ACCEPT, check(s, it).report().verdict) }
    }

    @Test fun everySingleStopProblemRejects() = everySetup.forEach { s ->
        s.items.filter { it.stop }.forEach { i ->
            assertEquals("$s ${i.id}", NewVerdict.REJECT, check(s, i.zone.visit, mapOf(i.id to CheckStatus.PROBLEM)).report().verdict)
            assertEquals("also in an unfinished check", NewVerdict.REJECT, check(s, i.zone.visit, mapOf(i.id to CheckStatus.PROBLEM), rest = null).report().verdict)
            assertEquals("not looked at", NewVerdict.NOT_FINISHED, check(s, i.zone.visit, mapOf(i.id to CheckStatus.NOT_CHECKED)).report().verdict)
        }
    }

    @Test fun nothingCheckedIsNeverPositive() {
        assertEquals(NewVerdict.NOT_FINISHED, check(rest = null).report().verdict)
        val one = NewChecklist.byId.values.first { !it.stop && !it.optional && it.zone == Zone.CABIN && it.kind != VehicleKind.BIKE && it.feature == null }
        assertEquals(NewVerdict.AFTER_REPAIRS, check(answers = mapOf(one.id to CheckStatus.PROBLEM)).report().verdict)
        assertEquals("one skipped small check does not block the result", NewVerdict.ACCEPT, check(answers = mapOf(one.id to CheckStatus.NOT_CHECKED)).report().verdict)
    }

    @Test fun homePreparationNeverChangesTheResult() {
        val before = NewSetup().items.filter { it.zone == Zone.BEFORE }.associate { it.id to CheckStatus.PROBLEM }
        val r = check(answers = before).report()
        assertEquals(NewVerdict.ACCEPT, r.verdict)
        assertTrue(r.issues.isEmpty())
    }

    @Test fun aRepairCountsOnlyWhenSeenOnDeliveryDay() {
        val bad = mapOf("vin" to CheckStatus.PROBLEM)
        assertEquals(NewVerdict.REJECT, check(visit = Visit.DELIVERY, answers = bad).report().verdict)
        assertEquals(NewVerdict.REJECT, check(visit = Visit.DELIVERY, answers = bad, fixed = mapOf("vin" to false)).report().verdict)
        val seen = check(visit = Visit.DELIVERY, answers = bad, fixed = mapOf("vin" to true)).report()
        assertEquals(NewVerdict.ACCEPT, seen.verdict)
        assertEquals("the point stays in the list as repaired", listOf("vin"), seen.carried.map { it.id })
        assertEquals("the first visit keeps its own result", NewVerdict.REJECT, check(answers = bad, fixed = mapOf("vin" to true)).report().verdict)
        // "Repaired" can not hide something found on delivery day itself.
        assertEquals(NewVerdict.REJECT, check(visit = Visit.DELIVERY, answers = mapOf("h.vin" to CheckStatus.PROBLEM), fixed = mapOf("h.vin" to true)).report().verdict)
    }

    @Test fun damagedDataIsReadAsNotChecked() {
        assertTrue(NewJson.answers("not json").isEmpty())
        assertTrue(NewJson.answers("""{"from.the.future":{"s":"GOOD"}}""").isEmpty())
        assertEquals(CheckStatus.NOT_CHECKED, NewJson.answers("""{"vin":{"s":"??"}}""")["vin"]!!.status)
        assertTrue(NewJson.rechecks("[]").isEmpty())
        assertNull(ScanValues.parse("{}"))
        val odd = NewVehicleEntity(createdAtMs = 1, updatedAtMs = 1, title = "x", kind = "BOAT", fuel = "?", features = "WINGS,HUD", visit = "?", answers = "", scan = "x", rechecks = "x")
        assertEquals(setOf(Feature.HUD), odd.setup.features)
        assertEquals(NewVerdict.NOT_FINISHED, odd.report().verdict)
    }

    // ------------------------------------------------------------------ scan

    private val vin = "MA3FJEB1S00123456"
    private val clean = ScanValues(1, vin = vin, codesRead = true, milOn = false, kmWithMil = 0.0, kmSinceClear = 22.0, odometerKm = 24.0, volts = 14.1, rpm = 800.0, monitorsOpen = 0, monitorsTotal = 5)
    private fun judge(s: ScanValues?, typed: String? = vin, km: Double? = 24.0, electric: Boolean = false) = NewScan.lines(s, typed, km, electric).associateBy { it.id }

    @Test fun aCleanScanIsGoodAndSurvivesSaving() {
        assertTrue(judge(clean).values.all { it.status == CheckStatus.GOOD })
        assertEquals(clean, ScanValues.parse(clean.toJson()))
        assertEquals("nothing reported stays nothing reported", ScanValues(5), ScanValues.parse(ScanValues(5).toJson()))
    }

    @Test fun aScanThatDidNotHappenOrDidNotAnswerIsNeverGood() {
        assertTrue(judge(null).values.none { it.status.judged })
        assertTrue(judge(ScanValues(1)).values.none { it.status.judged })
    }

    @Test fun scanFindings() {
        fun status(id: String, s: ScanValues, typed: String? = vin, km: Double? = 24.0, electric: Boolean = false) = judge(s, typed, km, electric)[id]!!.status
        assertTrue(judge(clean, typed = "MA3FJEB1S00999999")[NewScan.VIN]!!.stops)
        assertEquals("the last digits are enough", CheckStatus.GOOD, status(NewScan.VIN, clean, typed = "123456"))
        assertEquals(CheckStatus.NOT_CHECKED, status(NewScan.VIN, clean, typed = null))
        assertEquals(CheckStatus.PROBLEM, status(NewScan.CODES, clean.copy(stored = listOf("P0301"))))
        assertEquals(CheckStatus.PROBLEM, status(NewScan.CODES, clean.copy(milOn = true)))
        assertEquals(CheckStatus.WATCH, status(NewScan.CODES, clean.copy(pending = listOf("P0171"))))
        assertEquals(CheckStatus.PROBLEM, status(NewScan.MIL, clean.copy(kmWithMil = 3.0)))
        assertEquals("more km since clearing than on the clock", CheckStatus.PROBLEM, status(NewScan.CLEARED, clean.copy(kmSinceClear = 900.0)))
        assertEquals(CheckStatus.WATCH, status(NewScan.CLEARED, clean.copy(kmSinceClear = 0.0)))
        assertEquals(CheckStatus.PROBLEM, status(NewScan.ODOMETER, clean.copy(odometerKm = 480.0)))
        assertEquals("engine off says nothing about charging", CheckStatus.NOT_CHECKED, status(NewScan.VOLTAGE, clean.copy(rpm = 0.0, volts = 12.5)))
        assertEquals("an electric car has no engine speed", CheckStatus.GOOD, status(NewScan.VOLTAGE, clean.copy(rpm = null), electric = true))
        assertEquals(CheckStatus.PROBLEM, status(NewScan.VOLTAGE, clean.copy(volts = 11.4)))
        assertEquals("a new car has unfinished self-checks", CheckStatus.NOT_CHECKED, status(NewScan.MONITORS, clean.copy(monitorsOpen = 4)))
    }

    @Test fun aSkippedOrRefusedScanDoesNotBlockTheResult() {
        assertEquals(NewVerdict.ACCEPT, check().copy(scanRefused = true).report().verdict)
        val other = check().copy(vin = "MA3FJEB1S00999999", scan = clean.toJson())
        assertEquals(NewVerdict.REJECT, other.report().verdict)
    }

    // ------------------------------------------------------------------ message

    @Test fun theDealerMessageNamesEveryOpenPoint() {
        val v = check(answers = mapOf("vin" to CheckStatus.PROBLEM, "wipers" to CheckStatus.WATCH)).copy(vin = vin, dealer = "City Motors")
        val r = v.report()
        val text = DealerMessage.text(v, r, now = 1_760_000_000_000)
        assertEquals("the serious one first", "vin", r.issues.first().id)
        r.issues.forEach { assertTrue(it.id, r.place(it) in text) }
        assertTrue(text, vin in text && "City Motors" in text && "(serious)" in text && "Please do not register" in text)
        assertFalse("no unfilled gap", Regex("%\\d?\\$?[sd]").containsMatchIn(text))
        assertTrue("(VIN not entered)" in DealerMessage.text(v.copy(vin = null), r))
    }

    // ------------------------------------------------------------------ Hindi

    private fun hindi(s: String) = Hindi.words[s] ?: HindiNewVehicle.words[s]
    private val devanagari = Regex("[\\u0900-\\u097F]")
    private fun gaps(s: String) = Regex("%(\\d\\$)?[sd%]").findAll(s).map { it.value }.sorted().toList()

    @Test fun everyCheckHasHindi() {
        val ids = NewChecklist.items.map { it.textId }.toSet()
        assertEquals("missing or damaged lines", emptySet<String>(), ids - NewChecklistHindi.byId.keys)
        assertEquals("lines without a check", emptySet<String>(), NewChecklistHindi.byId.keys - ids)
        NewChecklist.items.forEach { i ->
            val h = NewChecklistHindi.byId[i.textId]!!
            assertEquals("${i.id}: the middle answer", i.english.watch == null, h.watch == null)
            listOf(h.how, h.good, h.problem, h.action).forEach { assertTrue("${i.id}: $it", devanagari.containsMatchIn(it)) }
            // A changed number would change the advice.
            val figures = Regex("\\d+(?:[.,]\\d+)*")
            fun numbers(t: ItemText) = listOf(t.how, t.good, t.watch.orEmpty(), t.problem).flatMap { s -> figures.findAll(s).map { it.value } }.sorted()
            assertEquals("${i.id}: figures", numbers(i.english), numbers(h))
        }
    }

    @Test fun everyTextOfTheFeatureHasHindi() {
        val src = File("src/main/java/com/autopilot/obd")
        val files = src.resolve("newvehicle").listFiles()!!.filter { it.name != "NewChecklist.kt" && it.name != "NewChecklistHindi.kt" } +
            src.resolve("ui/screens/newvehicle").listFiles()!! + src.resolve("reports/pdf/NewVehiclePdfWriter.kt") + src.resolve("inspection/LiveTests.kt")
        // Every literal that starts like a sentence or a label. Class names and date patterns are not shown.
        val literal = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        val notShown = setOf("IOQ", "HH:mm")
        val shown = files.flatMap { f ->
            f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("/") }.flatMap { l -> literal.findAll(l.substringBefore(" // ")).map { it.groupValues[1] } }
        }.filter { Regex("^[(\"\\\\]*[A-Z][a-zA-Z]").containsMatchIn(it) && "\${" !in it && Regex("[a-z]{2}").containsMatchIn(it) && it !in notShown && !it.startsWith("VIN $") }
            .map { it.replace("\\$", "$").replace("\\\"", "\"") }
        val all = (shown + NewChecklist.neverCovered + NewScan.limits + Zone.allTexts + (CheckStatus.entries - CheckStatus.NOT_AVAILABLE).map { it.label }).toSet()
        assertTrue("found only ${all.size}", all.size > 200)
        assertEquals("without Hindi", emptyList<String>(), all.filter { hindi(it) == null })
        all.forEach { assertEquals(it, gaps(it), gaps(hindi(it)!!)) }
    }

    @Test fun theWholeReportSwitchesToHindi() {
        val v = check(answers = mapOf("vin" to CheckStatus.PROBLEM)).copy(vin = vin, scan = clean.copy(stored = listOf("P0301")).toJson())
        Lang.set("hi")
        val r = v.report()
        r.lines.forEach { assertTrue("${it.id}: ${it.title}", devanagari.containsMatchIn(it.title) || it.id == "p.fastag") }
        val text = DealerMessage.text(v, r)
        assertTrue(text, "गंभीर" in text && "P0301" in text && vin in text)
        assertFalse(text, Regex("%\\d?\\$?[sd]").containsMatchIn(text))
        assertNotNull(NewChecklist.byId["vin"]!!.text.watch)
    }
}
