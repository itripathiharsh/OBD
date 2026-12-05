package com.autopilot.obd.obd.protocols

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ISO-TP reassembly tests.
 *
 * Service 09 (VIN) always needs several frames on CAN, and clones disagree about whether they
 * concatenate for us. A misassembled VIN is worse than no VIN, so both shapes are covered.
 */
class IsoTpAssemblerTest {

    private fun frame(vararg bytes: Int) = IsoTpAssembler.Frame(IntArray(bytes.size) { bytes[it] }, "")

    private fun frameWithHeader(header: String, vararg bytes: Int) =
        IsoTpAssembler.Frame(IntArray(bytes.size) { bytes[it] }, "", header)

    @Test
    fun `single frame payload has its PCI length stripped`() {
        // 03 = single frame, 3 bytes of data. The 4th payload byte is not part of the message.
        val assembled = IsoTpAssembler.assemble(listOf(frame(0x03, 0x41, 0x0C, 0x1A, 0xF8)))
        assertEquals(listOf(0x41, 0x0C, 0x1A), assembled.toList())
    }

    @Test
    fun `a payload that already omits the PCI byte is passed through`() {
        val assembled = IsoTpAssembler.assemble(listOf(frame(0x41, 0x0D, 0x40)))
        assertEquals(3, assembled.size)
        assertEquals(0x41, assembled[0])
    }

    @Test
    fun `multi-frame VIN is reassembled from first and consecutive frames`() {
        // 49 02 01 + 17 ASCII VIN bytes = 20 bytes total -> first frame declares 0x14.
        val vin = "1HGCM82633A004352"
        val payload = mutableListOf(0x49, 0x02, 0x01)
        vin.forEach { payload += it.code }

        val firstFrame = listOf(0x10, 0x14) + payload.take(6)
        val rest = payload.drop(6)
        val consecutive = rest.chunked(7).mapIndexed { index, chunk ->
            listOf(0x21 + index) + chunk
        }

        val frames = buildList {
            add(frame(*firstFrame.toIntArray()))
            consecutive.forEach { add(frame(*it.toIntArray())) }
        }

        val assembled = IsoTpAssembler.assemble(frames)
        assertEquals(20, assembled.size)
        val text = assembled.drop(3).map { it.toChar() }.joinToString("")
        assertEquals(vin, text)
    }

    @Test
    fun `consecutive frames are appended in order without their sequence byte`() {
        val first = listOf(0x10, 0x0A, 1, 2, 3, 4, 5, 6)
        val second = listOf(0x21, 7, 8, 9, 10)
        val assembled = IsoTpAssembler.assemble(
            listOf(frame(*first.toIntArray()), frame(*second.toIntArray())),
        )
        assertEquals((1..10).toList(), assembled.toList())
    }

    @Test
    fun `header frame payload is assembled after the header was stripped`() {
        // The parser removes the 3-character header and leaves `10 08 49 ...`. Only six data bytes
        // arrived, so assembly keeps what exists instead of padding to the declared length.
        val frames = listOf(
            frameWithHeader("7E8", 0x10, 0x08, 0x49, 0x02, 0x01, 0x41, 0x42, 0x43),
        )
        val assembled = IsoTpAssembler.assemble(frames)
        assertEquals(listOf(0x49, 0x02, 0x01, 0x41, 0x42, 0x43), assembled.toList())
    }

    @Test
    fun `an empty frame list assembles to nothing`() {
        assertTrue(IsoTpAssembler.assemble(emptyList()).isEmpty())
    }

    @Test
    fun `engine ecu frames are preferred over other modules`() {
        val frames = listOf(
            frameWithHeader("7EA", 0x03, 0x41, 0x0C, 0x00),
            frameWithHeader("7E8", 0x03, 0x41, 0x0C, 0x1A),
        )
        val selected = IsoTpAssembler.selectEngineFrames(frames)
        assertEquals(1, selected.size)
        assertEquals("7E8", selected[0].header)
    }

    @Test
    fun `headerless frames are all kept because no ecu can be preferred`() {
        val frames = listOf(frame(0x41, 0x0C, 0x1A), frame(0x41, 0x0D, 0x20))
        assertEquals(2, IsoTpAssembler.selectEngineFrames(frames).size)
    }
}
