package com.autopilot.obd.diagnostics.dtc

import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService
import com.autopilot.obd.obd.commands.CommandQueue
import com.autopilot.obd.obd.elm327.Elm327Client
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A scan must never turn a failed read into "no codes", nor one module's reply into false codes. */
class FaultScanHonestyTest {

    private class Scripted(private val replies: Map<String, String>) : ObdAdapter {
        override val id = "t"
        override val displayName = "t"
        override val modeLabel = "t"
        override val isOpen = true
        override val endpointDescription = "t"
        private val state = MutableStateFlow(ConnectionState.CONNECTED)
        override fun connectionState() = state
        override suspend fun connect() = Unit
        override suspend fun disconnect() = Unit
        override suspend fun getAdapterInfo() = AdapterInfo(name = "t")
        override suspend fun sendCommand(command: String) = (replies[command.replace(" ", "")] ?: "NO DATA") + "\r>"
    }

    private fun client(vararg r: Pair<String, String>) = Elm327Client(Scripted(mapOf(*r)), CommandQueue(2_000))
    private fun scan(vararg r: Pair<String, String>) = runBlocking { DtcService(client(*r)).scan() }
    private fun clear(reply: String) = runBlocking { DtcService(client("04" to reply)).clearCodes() }

    @Test fun twoHealthyModulesGiveNoCodes() {
        val s = scan("03" to "4300\r4300", "07" to "4700\r4700", "0A" to "4A00\r4A00", "0101" to "410100076500\r410100040000")
        assertEquals(0, s.codeCount)
        assertTrue(s.confirmedClean)
    }

    @Test fun codesFromOneModuleSurviveACleanSecondModule() {
        val s = scan("03" to "43010133\r4300", "0101" to "410181076500\r410100040000")
        assertEquals(listOf("P0133"), s.stored.map { it.code })
        assertEquals(true, s.milOn)
        assertEquals(CodeRead.OK, s.storedRead)
    }

    @Test fun silentCarIsNotClean() {
        val u = "UNABLE TO CONNECT"
        val s = scan("03" to u, "07" to u, "0A" to u, "0101" to u)
        assertTrue(s.nothingRead)
        assertNull(s.milOn)
        assertFalse(s.confirmedClean)
        assertEquals(CodeRead.FAILED, s.storedRead)
    }

    @Test fun noDataIsBelievedOnlyWhenTheCarCountsZero() {
        assertEquals(CodeRead.OK, scan("0101" to "410100076500").storedRead)
        assertEquals(CodeRead.FAILED, scan("0101" to "410182076500").storedRead)
        assertEquals(CodeRead.PARTIAL, scan("03" to "43010133", "0101" to "410182076500").storedRead)
    }

    @Test fun onlyA44ReplyCountsAsCleared() {
        assertTrue(clear("44").success)
        assertFalse(clear("7F0422").success)
        assertTrue(clear("7F0422").message.contains("engine off"))
        assertFalse(clear("7F0478").success)
    }

    @Test fun freezeFrameWithCodeZeroIsNone() = runBlocking {
        assertNull(FreezeFrameService(client("020200" to "4202000000")).read())
    }

    @Test fun seriousCodesAreNotCalledSafe() {
        fun u(c: String) = DtcInterpreter.explain(c, null).urgency
        listOf("P0049", "P0094", "P0298").forEach { assertEquals(it, Urgency.STOP, u(it)) }
        listOf("P0045", "P0148", "P0480").forEach { assertEquals(it, Urgency.SERVICE_SOON, u(it)) }
        assertEquals(Urgency.SAFE, u("P0135"))
    }

    @Test fun chassisCodesNeverPromiseNormalBrakes() { // B19
        val e = DtcInterpreter.explain("C0035", null)
        assertTrue(e.toString(), "do not drive" in e.toString())
        assertFalse("work normally" in e.toString())
    }

    @Test fun dieselsAreNotToldToChangeSparkPlugs() { // B23
        assertTrue("spark" in DtcInterpreter.explain("P0301", null, diesel = false).toString().lowercase())
        assertFalse("spark" in DtcInterpreter.explain("P0301", null, diesel = true).toString().lowercase())
    }

    @Test fun codeOwnershipFollowsTheStandard() {
        assertEquals(CodeType.GENERIC, CodeType.of("P2463"))
        assertEquals(CodeType.GENERIC, CodeType.of("P3400"))
        assertEquals(CodeType.MANUFACTURER, CodeType.of("P1299"))
        assertEquals(CodeType.MANUFACTURER, CodeType.of("U1000"))
    }
}
