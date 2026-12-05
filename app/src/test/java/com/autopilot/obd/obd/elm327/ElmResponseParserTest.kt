package com.autopilot.obd.obd.elm327

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parser tests built from real-world ELM327 transcripts.
 *
 * The adapter mixes data, status keywords and stray banner text in one stream, and cheap clones
 * additionally ignore `ATE0`, so the parser has to be tolerant rather than strict.
 */
class ElmResponseParserTest {

    @Test
    fun `parses a simple single-frame data reply`() {
        val response = ElmResponseParser.parse("41 0C 1A F8\r\r>")

        assertTrue(response is ElmResponse.Data)
        val frames = (response as ElmResponse.Data).frames
        assertEquals(1, frames.size)
        assertEquals(listOf(0x41, 0x0C, 0x1A, 0xF8), frames[0].bytes.toList())
    }

    @Test
    fun `strips the echoed command even when A E T E 0 was ignored`() {
        val response = ElmResponseParser.parse("010C\r41 0C 1A F8\r\r>", echoOf = "010C")

        val frames = (response as ElmResponse.Data).frames
        assertEquals(1, frames.size)
        assertEquals(0x41, frames[0].bytes[0])
    }

    @Test
    fun `handles an echo written with different spacing`() {
        val response = ElmResponseParser.parse("01 0C \r41 0C 1A F8\r>", echoOf = "010C")

        val frames = (response as ElmResponse.Data).frames
        assertEquals(4, frames[0].bytes.size)
        assertEquals(0x1A, frames[0].bytes[2])
    }

    @Test
    fun `NO DATA is reported as NoData and never as an empty value`() {
        assertEquals(ElmResponse.NoData, ElmResponseParser.parse("NO DATA\r\r>"))
    }

    @Test
    fun `STOPPED is reported as Stopped`() {
        assertTrue(ElmResponseParser.parse("STOPPED\r\r>") is ElmResponse.Stopped)
    }

    @Test
    fun `QUESTION MARK is reported as Unsupported`() {
        assertEquals(ElmResponse.Unsupported, ElmResponseParser.parse("?\r\r>"))
    }

    @Test
    fun `ERROR is reported as Error`() {
        assertEquals(ElmResponse.Error, ElmResponseParser.parse("ERROR\r\r>"))
    }

    @Test
    fun `UNABLE TO CONNECT is reported as UnableToConnect`() {
        assertEquals(ElmResponse.UnableToConnect, ElmResponseParser.parse("UNABLE TO CONNECT\r\r>"))
    }

    @Test
    fun `BUS INIT ERROR is reported as BusError`() {
        assertTrue(ElmResponseParser.parse("BUS INIT: ...ERROR\r\r>") is ElmResponse.BusError)
    }

    @Test
    fun `BUS ERROR is reported as BusError`() {
        assertTrue(ElmResponseParser.parse("BUS ERROR\r\r>") is ElmResponse.BusError)
    }

    @Test
    fun `SEARCHING lines never hide the data that follows them`() {
        val response = ElmResponseParser.parse("SEARCHING...\r41 0D 32\r\r>")

        val frames = (response as ElmResponse.Data).frames
        assertEquals(listOf(0x41, 0x0D, 0x32), frames[0].bytes.toList())
    }

    @Test
    fun `empty input is NoReply, not a crash`() {
        assertEquals(ElmResponse.NoReply, ElmResponseParser.parse(""))
        assertEquals(ElmResponse.NoReply, ElmResponseParser.parse("   \r\r>"))
    }

    @Test
    fun `a non-hex banner becomes a Message instead of data`() {
        val response = ElmResponseParser.parse("ELM327 v1.5\r\r>")
        assertTrue(response is ElmResponse.Message)
    }

    @Test
    fun `partial responses keep the bytes that did arrive`() {
        // A truncated CAN reply: the parser must not invent the missing bytes.
        val response = ElmResponseParser.parse("41 0C 1A\r\r>")
        val bytes = (response as ElmResponse.Data).frames[0].bytes
        assertEquals(3, bytes.size)
    }

    @Test
    fun `detects a 11-bit CAN header when headers are enabled`() {
        // The ELM prints a 3-character header, so the line has an odd number of hex characters.
        val frame = ElmResponseParser.parseHexLine("7E8 03 41 0C 1A F8")!!
        assertEquals("7E8", frame.header)
        assertEquals(listOf(0x03, 0x41, 0x0C, 0x1A, 0xF8), frame.bytes.toList())
        assertEquals(listOf(0x03, 0x41, 0x0C, 0x1A, 0xF8), frame.payload.toList())
    }

    @Test
    fun `a header line still assembles to the correct payload`() {
        // End-to-end: header stripped by the parser, PCI stripped by the assembler.
        val frame = ElmResponseParser.parseHexLine("7E8 03 41 0D 32")!!
        val assembled = com.autopilot.obd.obd.protocols.IsoTpAssembler.assemble(
            listOf(com.autopilot.obd.obd.protocols.IsoTpAssembler.Frame(frame.bytes, frame.raw, frame.header)),
        )
        assertEquals(listOf(0x41, 0x0D, 0x32), assembled.toList())
    }

    @Test
    fun `a three character token that is not a CAN id is rejected rather than misread`() {
        assertNull(ElmResponseParser.parseHexLine("ABC 41 0C"))
    }

    @Test
    fun `does not mistake plain payload for a header`() {
        val frame = ElmResponseParser.parseHexLine("41 0C 1A F8")!!
        assertNull(frame.header)
        assertEquals(4, frame.bytes.size)
    }

    @Test
    fun `rejects odd-length and non-hex lines`() {
        assertNull(ElmResponseParser.parseHexLine("41 0C 1"))
        assertNull(ElmResponseParser.parseHexLine("41 0C ZZ"))
    }

    @Test
    fun `maps failures to typed ObdError values`() {
        assertTrue(ElmResponse.NoData.toObdError("010C") is com.autopilot.obd.core.errors.ObdError.NoData)
        assertTrue(ElmResponse.UnableToConnect.toObdError("0100") is com.autopilot.obd.core.errors.ObdError.UnableToConnect)
        assertTrue(ElmResponse.NoReply.toObdError("0100") is com.autopilot.obd.core.errors.ObdError.Timeout)
        assertNull(ElmResponse.Data(emptyList()).toObdError("0100"))
    }
}
