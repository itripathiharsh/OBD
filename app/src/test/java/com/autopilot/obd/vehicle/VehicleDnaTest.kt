package com.autopilot.obd.vehicle

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.obd.elm327.ElmResponse
import com.autopilot.obd.obd.elm327.ElmResponseParser
import com.autopilot.obd.vehicle.specs.Aspiration
import com.autopilot.obd.vehicle.specs.NhtsaClient
import com.autopilot.obd.vehicle.specs.SpecCatalog
import com.autopilot.obd.vehicle.specs.SpecSource
import com.autopilot.obd.vehicle.specs.Transmission
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import com.autopilot.obd.vehicle.vin.Vin
import com.autopilot.obd.vehicle.vin.VinParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleDnaTest {

    private val textbookVin = "1M8GDM9AXKP042788" // ISO 3779 worked example, check digit X

    @Test
    fun checkDigitAndYear() {
        assertEquals('X', Vin.checkDigit(textbookVin))
        val c = Vin.check(textbookVin, now = 2026)
        assertTrue(c.valid)
        assertEquals(true, c.checkDigitOk)
        assertEquals(1989, c.modelYear) // 'K' = 1989 or 2019; the digit in position 7 means before 2010
    }

    @Test
    fun rejectsBadVins() {
        assertFalse(Vin.check("1M8GDM9AXKP04278").valid) // 16 chars
        assertFalse(Vin.check("1M8GDM9AXKP04278O").valid) // letter O is never allowed
        assertFalse(Vin.check("1M8GDM9A1KP042788").valid) // wrong check digit, North America
    }

    @Test
    fun indianVinNotJudgedOnCheckDigit() {
        val c = Vin.check("MA3FZEB1S00123456")
        assertTrue(c.problems.toString(), c.valid)
        assertEquals("Maruti Suzuki", c.maker)
        assertEquals("India", c.country)
    }

    @Test
    fun canMultiFrameVinIsAssembledAndParsed() {
        // ELM327 with headers off and CAN auto-formatting: a byte count line, then numbered segments.
        val raw = "0902\r014\r0: 49 02 01 31 4D 38\r1: 47 44 4D 39 41 58 4B\r2: 50 30 34 32 37 38 38\r\r>"
        val response = ElmResponseParser.parse(raw, echoOf = "0902")
        assertTrue(response is ElmResponse.Data)
        val frames = (response as ElmResponse.Data).frames
        assertEquals(1, frames.size)
        assertEquals(20, frames[0].bytes.size)
        assertEquals(textbookVin, VinParser.fromMode09(frames[0].bytes))
    }

    @Test
    fun legacyMode09ChunksSortedByIndex() {
        // ISO 9141 / KWP: five lines "49 02 NN" + 4 bytes; the first carries 3 pad bytes.
        val v = textbookVin.map { it.code }
        val chunks = listOf(
            intArrayOf(0x49, 0x02, 0x02) + v.subList(1, 5).toIntArray(),
            intArrayOf(0x49, 0x02, 0x01, 0, 0, 0, v[0]),
            intArrayOf(0x49, 0x02, 0x03) + v.subList(5, 9).toIntArray(),
            intArrayOf(0x49, 0x02, 0x04) + v.subList(9, 13).toIntArray(),
            intArrayOf(0x49, 0x02, 0x05) + v.subList(13, 17).toIntArray(),
        )
        assertEquals(textbookVin, VinParser.fromMode09(chunks.reduce { a, b -> a + b }))
    }

    @Test
    fun udsF190() {
        val payload = intArrayOf(0x62, 0xF1, 0x90) + textbookVin.map { it.code }.toIntArray()
        assertEquals(textbookVin, VinParser.fromUds(payload))
        assertNull(VinParser.fromUds(intArrayOf(0x7F, 0x22, 0x31)))
    }

    @Test
    fun nhtsaDecodedAndNotCovered() {
        val ok = """{"Count":1,"Results":[{"Make":"HONDA","Model":"Civic","ModelYear":"2019","DisplacementL":"1.5",
            "EngineCylinders":"4","FuelTypePrimary":"Gasoline","Turbo":"Yes","EngineHP":"174","ErrorCode":"0",
            "TransmissionStyle":"Continuously Variable Transmission (CVT)","CurbWeightLB":""}]}"""
        val d = NhtsaClient.parseDecode(ok) as NhtsaClient.Outcome.Decoded
        assertEquals("Honda", d.specs.make)
        assertEquals(1500, d.specs.displacementCc)
        assertEquals(FuelKind.PETROL, d.specs.fuel)
        assertEquals(Aspiration.TURBO, d.specs.aspiration)
        assertEquals(Transmission.CVT, d.specs.transmission)
        assertNull(d.specs.curbWeightKg)

        val india = """{"Results":[{"Make":"","Model":"","ErrorCode":"7","ErrorText":"7 - Manufacturer is not registered with NHTSA"}]}"""
        assertTrue(NhtsaClient.parseDecode(india) is NhtsaClient.Outcome.NotCovered)
    }

    @Test
    fun userValuesSurviveMerges() {
        val user = VehicleSpecs(redlineRpm = 6000, sources = mapOf("redlineRpm" to SpecSource.USER))
        val catalog = SpecCatalog.search("swift").first().specs
        val merged = user.mergedWith(catalog, SpecSource.CATALOG)
        assertEquals(6000, merged.redlineRpm)
        assertEquals(SpecSource.USER, merged.sourceOf("redlineRpm"))
        assertNotNull(merged.displacementCc)
        // Round-trip of the provenance map.
        assertEquals(merged.sources, VehicleSpecs.decodeSources(VehicleSpecs.encodeSources(merged.sources)))
    }

    @Test
    fun luggingThresholdByEngineType() {
        val naPetrol = VehicleSpecs(fuel = FuelKind.PETROL, aspiration = Aspiration.NATURAL, torqueRpmLow = 4400)
        assertEquals(1800, naPetrol.luggingRpm) // half of 4400 = 2200, clamped to 1800
        val diesel = VehicleSpecs(fuel = FuelKind.DIESEL, torqueRpmLow = 1500)
        assertEquals(1500, diesel.luggingRpm)
    }
}
