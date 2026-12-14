package com.autopilot.obd.makercodes

import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.ObdProtocol
import com.autopilot.obd.obd.elm327.Elm327Client
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Codes typed or imported by the user: decoding, safety, and putting the adapter back. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class MakerCodesTest {
    private fun eval(f: String, vararg b: Int) = Formula.parse(f).getOrThrow().evaluate(b)

    @Test fun formulas() {
        assertEquals(50.0, eval("A-40", 90)!!, 0.0)
        assertEquals(675.0, eval("(A*256+B)/4", 0x0A, 0x8C)!!, 0.0)
        assertEquals(2 + 3 * 4.0, eval("2+3*4", 0)!!, 0.0)
        assertEquals(-5.0, eval("signed(A)", 251)!!, 0.0)
        assertEquals(-2.0, eval("SIGNED(A*256+B)", 0xFF, 0xFE)!!, 0.0)
        assertEquals(1.0, eval("{B:3}", 0, 8)!!, 0.0)
        assertEquals(258.0, eval("INT16(A:B)", 1, 2)!!, 0.0)
        assertEquals(7.0, eval("AA", *IntArray(27) { if (it == 26) 7 else 0 })!!, 0.0)
        assertEquals(15.0, eval("A&15", 0xFF)!!, 0.0)
        assertEquals(-4.0, eval("-2^2", 0)!!, 0.0)
        assertNull("answer too short", eval("A*256+B", 1))
        assertNull("division by zero", eval("1/A", 0))
    }

    @Test fun badFormulasAreRefused() {
        listOf("", "A+", "A B", "FOO(A)", "(A", "{A:9}", "1..2", "VAL{Speed}", "ABC").forEach { assertTrue(it, Formula.parse(it).isFailure) }
    }

    @Test fun onlyReadingCodesPass() {
        listOf("221F40", "2101", "1A90", "0902", "010C").forEach { assertTrue(it, MakerCodeRules.readsOnly(it)) }
        // Clear, reset, session, write, actuator, routine, security, and two identifiers in one request.
        listOf("04", "1101", "1003", "14FFFFFF", "2E1F4001", "2F1F4003", "31010203", "2701", "3B90", "22", "221F401F41", "AT Z", "08", "").forEach { assertFalse(it, MakerCodeRules.readsOnly(it)) }
    }

    @Test fun importsATorqueFile() {
        val csv = "\uFEFFName,ShortName,ModeAndPID,Equation,Min Value,Max Value,Units,Header\r\n" +
            "\"Gearbox, temperature\",GT,221E1C,A-40,0,150,°C,7E1\r\nReset service,RS,2E1234,A,0,1,,7E0\nOdometer,ODO,0x22F40A,A*65536+B*256+C,0,0,km,\n\n"
        val r = MakerCodeRules.importCsv(csv, "My car")
        assertEquals(listOf("Gearbox, temperature", "Odometer"), r.codes.map { it.name })
        assertEquals("7E1", r.codes[0].header)
        assertNull("gauge limits are not a verdict", r.codes[0].high)
        assertEquals("22F40A", r.codes[1].request)
        assertEquals(1, r.refused.size)
        assertTrue(MakerCodeRules.importCsv("hello", "x").codes.isEmpty())
        assertTrue(MakerCodeRules.importCsv("", "x").codes.isEmpty())
    }

    @Test fun codesSurviveARestart() {
        val f = File.createTempFile("codes", ".json").apply { delete() }
        val c = MakerCode(car = "A", name = "n", request = "221F40", formula = "A", low = 1.5)
        MakerCodeStore(f).apply { put(listOf(c)); put(listOf(c.copy(id = "copy"))) }
        assertEquals(listOf(c), MakerCodeStore(f).codes.value)
        MakerCodeStore(f).apply { put(listOf(c.copy(name = "new"))) }
        assertEquals("new", MakerCodeStore(f).codes.value.single().name)
        MakerCodeStore(f).removeCar("A")
        assertTrue(MakerCodeStore(f).codes.value.isEmpty())
        f.writeText("broken")
        assertTrue(MakerCodeStore(f).codes.value.isEmpty())
    }

    private class Fake(val answer: (String) -> String) : ObdAdapter {
        val sent = mutableListOf<String>()
        override val id = "f"; override val displayName = "f"; override val modeLabel = "f"
        override val isOpen = true
        override val endpointDescription = "f"
        override fun connectionState() = MutableStateFlow(ConnectionState.CONNECTED)
        override suspend fun connect() = Unit
        override suspend fun disconnect() = Unit
        override suspend fun getAdapterInfo() = AdapterInfo("f")
        override suspend fun sendCommand(command: String): String { sent += command; return answer(command) + "\r>" }
    }

    private fun code(request: String, header: String = "7E1", formula: String = "A") = MakerCode(id = request + header, car = "x", name = "n", request = request, header = header, formula = formula)
    private fun read(a: Fake, vararg c: MakerCode, protocol: Int = 6) = runBlocking { MakerCodeReader(Elm327Client(a), ObdProtocol.fromCode(protocol)).read(c.toList()) }

    @Test fun readsAndPutsTheAdapterBack() {
        val a = Fake { when (it) { "221E1C" -> "621E1C7D"; "229999" -> "7F2231"; "225555" -> "7F2278\r6255550A"; "22AAAA" -> "NO DATA"; else -> "OK" } }
        val r = read(a, code("221E1C", formula = "A-40"), code("229999"), code("225555"), code("22AAAA"))
        assertEquals(85.0, (r["221E1C7E1"] as MakerResult.Value).value, 0.0)
        assertTrue((r["2299997E1"] as MakerResult.Failed).reason, "does not know" in (r["2299997E1"] as MakerResult.Failed).reason)
        assertEquals("waits for the real answer", 10.0, (r["2255557E1"] as MakerResult.Value).value, 0.0)
        assertTrue("No answer" in (r["22AAAA7E1"] as MakerResult.Failed).reason)
        assertTrue("ATSH7E1" in a.sent && "ATCRA7E9" in a.sent)
        assertEquals("ATSH7DF", a.sent.last())
        assertTrue(a.sent.lastIndexOf("ATCRA") > a.sent.indexOf("22AAAA"))
    }

    @Test fun anAnswerToAnotherCodeIsNotUsed() {
        assertTrue(read(Fake { if (it.startsWith("22")) "62123499" else "OK" }, code("221E1C")).values.single() is MakerResult.Failed)
    }

    @Test fun longAnswersAndWideAddresses() {
        val a = Fake { if (it == "221E1C") "00A\r0:621E1C010203\r1:04050607AAAAAA" else "OK" }
        val r = read(a, code("221E1C", "18DA18F1", "G"), protocol = 7)
        assertEquals(7.0, (r.values.single() as MakerResult.Value).value, 0.0)
        assertTrue(a.sent.toString(), "ATSHDA18F1" in a.sent && "ATCRA18DAF118" in a.sent)
        assertEquals("ATSHDB33F1", a.sent.last())
        assertTrue("11-bit address on a 29-bit car", read(Fake { "OK" }, code("221E1C"), protocol = 7).values.single() is MakerResult.Failed)
        val old = Fake { "OK" }
        assertNotNull(read(old, code("221E1C"), protocol = 3))
        assertTrue("nothing is sent on an old network", old.sent.isEmpty())
    }

    @Test fun aWritingCodeIsNeverSent() {
        val a = Fake { "OK" }
        read(a, code("2E1F4001"), code("04", header = ""))
        assertTrue(a.sent.toString(), a.sent.none { it.startsWith("2E") || it == "04" })
    }
}
