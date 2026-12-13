package com.autopilot.obd.vehicle.specs

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.FuelKind.CNG
import com.autopilot.obd.analysis.FuelKind.DIESEL
import com.autopilot.obd.analysis.FuelKind.PETROL
import com.autopilot.obd.vehicle.specs.Aspiration.NATURAL
import com.autopilot.obd.vehicle.specs.Aspiration.TURBO
import com.autopilot.obd.vehicle.specs.Transmission.AMT
import com.autopilot.obd.vehicle.specs.Transmission.CVT
import com.autopilot.obd.vehicle.specs.Transmission.DCT
import com.autopilot.obd.vehicle.specs.Transmission.MANUAL
import com.autopilot.obd.vehicle.specs.Transmission.TORQUE_CONVERTER

data class CatalogEntry(
    val make: String,
    val model: String,
    val variant: String,
    val yearFrom: Int,
    val yearTo: Int?,
    val specs: VehicleSpecs,
) {
    val years: String get() = if (yearTo == null) "$yearFrom–present" else "$yearFrom–$yearTo"
    fun covers(year: Int?): Boolean = year == null || (year >= yearFrom && (yearTo == null || year <= yearTo))
}

/**
 * Bundled specifications for popular Indian-market models, which NHTSA does not decode.
 *
 * Power and torque are manufacturer figures (PS converted to hp), economy figures are ARAI claims
 * for the listed gearbox, and kerb weights are approximate mid-variant values. Everything is
 * marked [SpecSource.CATALOG] and editable, because variants and updates differ.
 */
object SpecCatalog {

    private fun e(
        make: String, model: String, variant: String, from: Int, to: Int?,
        fuel: FuelKind, cc: Int, cyl: Int, asp: Aspiration, trans: Transmission,
        ps: Double, psRpm: Int, nm: Double, nmLow: Int, nmHigh: Int,
        kerb: Int?, tank: Double, kmpl: Double?, redline: Int? = null,
    ) = CatalogEntry(
        make, model, variant, from, to,
        VehicleSpecs(
            make = make, model = model, variant = variant, fuel = fuel, displacementCc = cc, cylinders = cyl,
            aspiration = asp, transmission = trans, maxPowerHp = Math.round(ps * 0.9863 * 10) / 10.0, maxPowerRpm = psRpm,
            maxTorqueNm = nm, torqueRpmLow = nmLow, torqueRpmHigh = nmHigh, curbWeightKg = kerb, tankLitres = tank,
            ratedCombinedKmpl = kmpl, redlineRpm = redline,
        ),
    )

    val entries: List<CatalogEntry> = listOf(
        // Maruti Suzuki
        e("Maruti Suzuki", "Swift", "1.2 Dualjet petrol MT", 2021, 2024, PETROL, 1197, 4, NATURAL, MANUAL, 90.0, 6000, 113.0, 4400, 4400, 890, 37.0, 23.2),
        e("Maruti Suzuki", "Swift", "1.2 Dualjet petrol AMT", 2021, 2024, PETROL, 1197, 4, NATURAL, AMT, 90.0, 6000, 113.0, 4400, 4400, 905, 37.0, 23.76),
        e("Maruti Suzuki", "Swift", "1.2 K12M petrol MT", 2018, 2021, PETROL, 1197, 4, NATURAL, MANUAL, 83.0, 6000, 113.0, 4200, 4200, 880, 37.0, 21.21),
        e("Maruti Suzuki", "Swift", "1.2 Z12E petrol MT", 2024, null, PETROL, 1197, 3, NATURAL, MANUAL, 82.0, 5700, 112.0, 4300, 4300, 910, 37.0, 24.8),
        e("Maruti Suzuki", "Swift", "1.2 Z12E petrol AMT", 2024, null, PETROL, 1197, 3, NATURAL, AMT, 82.0, 5700, 112.0, 4300, 4300, 925, 37.0, 25.75),
        e("Maruti Suzuki", "Baleno", "1.2 Dualjet petrol MT", 2022, null, PETROL, 1197, 4, NATURAL, MANUAL, 90.0, 6000, 113.0, 4400, 4400, 935, 37.0, 22.35),
        e("Maruti Suzuki", "Baleno", "1.2 Dualjet petrol AMT", 2022, null, PETROL, 1197, 4, NATURAL, AMT, 90.0, 6000, 113.0, 4400, 4400, 950, 37.0, 22.94),
        e("Maruti Suzuki", "Baleno", "1.2 CNG MT", 2022, null, CNG, 1197, 4, NATURAL, MANUAL, 77.5, 6000, 98.5, 4300, 4300, 1010, 37.0, 30.61),
        e("Maruti Suzuki", "Dzire", "1.2 Dualjet petrol MT", 2020, 2024, PETROL, 1197, 4, NATURAL, MANUAL, 90.0, 6000, 113.0, 4400, 4400, 885, 37.0, 23.26),
        e("Maruti Suzuki", "Dzire", "1.2 Dualjet petrol AMT", 2020, 2024, PETROL, 1197, 4, NATURAL, AMT, 90.0, 6000, 113.0, 4400, 4400, 900, 37.0, 24.12),
        e("Maruti Suzuki", "WagonR", "1.0 K10C petrol MT", 2022, null, PETROL, 998, 3, NATURAL, MANUAL, 67.0, 5500, 89.0, 3500, 3500, 830, 32.0, 24.35),
        e("Maruti Suzuki", "WagonR", "1.2 K12N petrol MT", 2022, null, PETROL, 1197, 4, NATURAL, MANUAL, 90.0, 6000, 113.0, 4400, 4400, 850, 32.0, 23.56),
        e("Maruti Suzuki", "Alto K10", "1.0 K10C petrol MT", 2022, null, PETROL, 998, 3, NATURAL, MANUAL, 67.0, 5500, 89.0, 3500, 3500, 740, 27.0, 24.39),
        e("Maruti Suzuki", "Brezza", "1.5 K15C petrol MT", 2022, null, PETROL, 1462, 4, NATURAL, MANUAL, 103.0, 6000, 137.0, 4400, 4400, 1110, 48.0, 17.38),
        e("Maruti Suzuki", "Brezza", "1.5 K15C petrol AT", 2022, null, PETROL, 1462, 4, NATURAL, TORQUE_CONVERTER, 103.0, 6000, 137.0, 4400, 4400, 1135, 48.0, 19.8),
        e("Maruti Suzuki", "Ertiga", "1.5 K15C petrol MT", 2022, null, PETROL, 1462, 4, NATURAL, MANUAL, 103.0, 6000, 137.0, 4400, 4400, 1150, 45.0, 20.51),
        e("Maruti Suzuki", "Ertiga", "1.5 CNG MT", 2022, null, CNG, 1462, 4, NATURAL, MANUAL, 88.0, 5500, 121.5, 4200, 4200, 1240, 45.0, 26.11),
        // Hyundai
        e("Hyundai", "Creta", "1.5 MPi petrol MT", 2020, 2023, PETROL, 1497, 4, NATURAL, MANUAL, 115.0, 6300, 143.8, 4500, 4500, 1215, 50.0, 16.8),
        e("Hyundai", "Creta", "1.5 MPi petrol MT", 2024, null, PETROL, 1497, 4, NATURAL, MANUAL, 115.0, 6300, 143.8, 4500, 4500, 1215, 50.0, 17.4),
        e("Hyundai", "Creta", "1.5 MPi petrol IVT", 2020, 2023, PETROL, 1497, 4, NATURAL, CVT, 115.0, 6300, 143.8, 4500, 4500, 1240, 50.0, 16.9),
        e("Hyundai", "Creta", "1.5 MPi petrol IVT", 2024, null, PETROL, 1497, 4, NATURAL, CVT, 115.0, 6300, 143.8, 4500, 4500, 1240, 50.0, 17.7),
        e("Hyundai", "Creta", "1.5 CRDi diesel MT", 2020, 2023, DIESEL, 1493, 4, TURBO, MANUAL, 116.0, 4000, 250.0, 1500, 2750, 1320, 50.0, 21.4),
        e("Hyundai", "Creta", "1.5 CRDi diesel MT", 2024, null, DIESEL, 1493, 4, TURBO, MANUAL, 116.0, 4000, 250.0, 1500, 2750, 1320, 50.0, 21.8),
        e("Hyundai", "Creta", "1.5 CRDi diesel AT", 2020, 2023, DIESEL, 1493, 4, TURBO, TORQUE_CONVERTER, 116.0, 4000, 250.0, 1500, 2750, 1345, 50.0, 18.5),
        e("Hyundai", "Creta", "1.5 CRDi diesel AT", 2024, null, DIESEL, 1493, 4, TURBO, TORQUE_CONVERTER, 116.0, 4000, 250.0, 1500, 2750, 1345, 50.0, 19.1),
        e("Hyundai", "i20", "1.2 Kappa petrol MT", 2020, null, PETROL, 1197, 4, NATURAL, MANUAL, 83.0, 6000, 115.0, 4200, 4200, 1015, 37.0, 21.0),
        e("Hyundai", "i20", "1.0 T-GDi petrol DCT", 2020, 2023, PETROL, 998, 3, TURBO, DCT, 120.0, 6000, 172.0, 1500, 4000, 1080, 37.0, 20.28),
        e("Hyundai", "Venue", "1.2 Kappa petrol MT", 2019, null, PETROL, 1197, 4, NATURAL, MANUAL, 83.0, 6000, 114.0, 4000, 4000, 1100, 45.0, 17.52),
        e("Hyundai", "Venue", "1.0 T-GDi petrol iMT", 2019, null, PETROL, 998, 3, TURBO, MANUAL, 120.0, 6000, 172.0, 1500, 4000, 1150, 45.0, 18.27),
        e("Hyundai", "Grand i10 Nios", "1.2 Kappa petrol MT", 2019, null, PETROL, 1197, 4, NATURAL, MANUAL, 83.0, 6000, 113.8, 4000, 4000, 940, 37.0, 20.7),
        // Tata
        e("Tata", "Nexon", "1.2 Revotron turbo petrol MT", 2020, 2023, PETROL, 1199, 3, TURBO, MANUAL, 120.0, 5500, 170.0, 1750, 4000, 1250, 44.0, 17.4),
        e("Tata", "Nexon", "1.5 Revotorq diesel MT", 2020, 2023, DIESEL, 1497, 4, TURBO, MANUAL, 110.0, 3750, 260.0, 1500, 2750, 1300, 44.0, 22.4),
        e("Tata", "Punch", "1.2 Revotron petrol MT", 2021, 2022, PETROL, 1199, 3, NATURAL, MANUAL, 86.0, 6000, 113.0, 3300, 3300, 1000, 37.0, 20.09),
        e("Tata", "Punch", "1.2 Revotron petrol MT", 2023, null, PETROL, 1199, 3, NATURAL, MANUAL, 88.0, 6000, 115.0, 3300, 3300, 1000, 37.0, 20.09),
        e("Tata", "Tiago", "1.2 Revotron petrol MT", 2020, null, PETROL, 1199, 3, NATURAL, MANUAL, 86.0, 6000, 113.0, 3300, 3300, 980, 35.0, null),
        // Mahindra
        e("Mahindra", "XUV700", "2.0 mStallion turbo petrol", 2021, null, PETROL, 1997, 4, TURBO, MANUAL, 200.0, 5000, 380.0, 1750, 3000, 1750, 60.0, null),
        e("Mahindra", "XUV700", "2.2 mHawk diesel MT", 2021, null, DIESEL, 2184, 4, TURBO, MANUAL, 185.0, 3500, 420.0, 1600, 2800, 1850, 60.0, null),
        e("Mahindra", "Scorpio-N", "2.2 mHawk diesel MT", 2022, null, DIESEL, 2184, 4, TURBO, MANUAL, 175.0, 3500, 370.0, 1500, 2750, 1950, 57.0, null),
        e("Mahindra", "Scorpio-N", "2.2 mHawk diesel AT", 2022, null, DIESEL, 2184, 4, TURBO, TORQUE_CONVERTER, 175.0, 3500, 400.0, 1750, 2750, 1950, 57.0, null),
        e("Mahindra", "Thar", "2.2 mHawk diesel MT", 2020, null, DIESEL, 2184, 4, TURBO, MANUAL, 130.0, 3750, 300.0, 1600, 2800, 1750, 57.0, null),
        e("Mahindra", "Thar", "2.0 mStallion turbo petrol MT", 2020, null, PETROL, 1997, 4, TURBO, MANUAL, 150.0, 5000, 300.0, 1250, 3000, 1700, 57.0, null),
        e("Mahindra", "Thar", "2.0 mStallion turbo petrol AT", 2020, null, PETROL, 1997, 4, TURBO, TORQUE_CONVERTER, 150.0, 5000, 320.0, 1500, 3000, 1700, 57.0, null),
        // Honda
        e("Honda", "City", "1.5 i-VTEC petrol MT", 2020, null, PETROL, 1498, 4, NATURAL, MANUAL, 121.0, 6600, 145.0, 4300, 4300, 1110, 40.0, 17.8, 6800),
        e("Honda", "City", "1.5 i-VTEC petrol CVT", 2020, null, PETROL, 1498, 4, NATURAL, CVT, 121.0, 6600, 145.0, 4300, 4300, 1140, 40.0, 18.4, 6800),
        e("Honda", "Amaze", "1.2 i-VTEC petrol MT", 2018, 2024, PETROL, 1199, 4, NATURAL, MANUAL, 90.0, 6000, 110.0, 4800, 4800, 910, 35.0, 18.6),
        // Toyota
        e("Toyota", "Innova Crysta", "2.4 diesel MT", 2016, null, DIESEL, 2393, 4, TURBO, MANUAL, 150.0, 3400, 343.0, 1400, 2800, 1800, 55.0, null),
        e("Toyota", "Fortuner", "2.8 diesel AT", 2021, null, DIESEL, 2755, 4, TURBO, TORQUE_CONVERTER, 204.0, 3400, 500.0, 1600, 2800, 2150, 80.0, null),
        e("Toyota", "Fortuner", "2.8 diesel AT", 2016, 2020, DIESEL, 2755, 4, TURBO, TORQUE_CONVERTER, 177.0, 3400, 450.0, 1600, 2800, 2150, 80.0, null),
        e("Toyota", "Glanza", "1.2 Dualjet petrol MT", 2022, null, PETROL, 1197, 4, NATURAL, MANUAL, 90.0, 6000, 113.0, 4400, 4400, 935, 37.0, 22.35),
        // Kia
        e("Kia", "Seltos", "1.5 petrol MT", 2019, null, PETROL, 1497, 4, NATURAL, MANUAL, 115.0, 6300, 144.0, 4500, 4500, 1230, 50.0, null),
        e("Kia", "Seltos", "1.5 CRDi diesel MT", 2019, null, DIESEL, 1493, 4, TURBO, MANUAL, 116.0, 4000, 250.0, 1500, 2750, 1330, 50.0, null),
        e("Kia", "Sonet", "1.0 T-GDi petrol DCT", 2020, null, PETROL, 998, 3, TURBO, DCT, 120.0, 6000, 172.0, 1500, 4000, 1150, 45.0, null),
        // Skoda / Volkswagen
        e("Skoda", "Kushaq", "1.0 TSI petrol MT", 2021, null, PETROL, 999, 3, TURBO, MANUAL, 115.0, 5000, 178.0, 1750, 4500, 1200, 50.0, null),
        e("Skoda", "Slavia", "1.5 TSI petrol DSG", 2022, null, PETROL, 1498, 4, TURBO, DCT, 150.0, 5000, 250.0, 1600, 3500, 1250, 45.0, null),
        e("Volkswagen", "Taigun", "1.0 TSI petrol MT", 2021, null, PETROL, 999, 3, TURBO, MANUAL, 115.0, 5000, 178.0, 1750, 4500, 1200, 50.0, null),
        e("Volkswagen", "Virtus", "1.5 TSI petrol DSG", 2022, null, PETROL, 1498, 4, TURBO, DCT, 150.0, 5000, 250.0, 1600, 3500, 1250, 45.0, null),
        // Renault
        e("Renault", "Kwid", "1.0 SCe petrol MT", 2016, null, PETROL, 999, 3, NATURAL, MANUAL, 68.0, 5500, 91.0, 4250, 4250, 720, 28.0, null),
    )

    fun makes(): List<String> = entries.map { it.make }.distinct().sorted()
    fun models(make: String): List<String> = entries.filter { it.make == make }.map { it.model }.distinct().sorted()
    fun variants(make: String, model: String, year: Int?): List<CatalogEntry> =
        entries.filter { it.make == make && it.model == model && it.covers(year) }

    /** Free-text search across make, model and variant ("creta diesel", "swift amt"). */
    fun search(query: String): List<CatalogEntry> {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return entries
        return entries.filter { entry ->
            val text = "${entry.make} ${entry.model} ${entry.variant} ${entry.specs.fuel.label}".lowercase()
            words.all { it in text }
        }
    }

    /** Matches a maker name from the VIN's WMI ("Maruti Suzuki", "Hyundai Motor India") to catalog makes. */
    fun makeForWmiMaker(maker: String?): String? {
        val m = maker?.lowercase() ?: return null
        return makes().firstOrNull { make -> make.lowercase().split(' ').first() in m }
    }
}
