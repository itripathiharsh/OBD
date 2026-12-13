package com.autopilot.obd.testing

import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.testing.simulator.DemoVehicleSimulator
import org.junit.Assert.assertTrue
import org.junit.Test

/** A demo named "everything healthy" must look healthy: its fuel use is judged by the same limits as a real car. */
class DemoRealismTest {
    @Test fun healthyDemosHaveBelievableMileage() {
        for ((scenario, range) in listOf(DemoScenario.PETROL_NORMAL to 11.5..20.0, DemoScenario.DIESEL_NORMAL to 13.5..26.0)) {
            var now = 1_000_000L
            val sim = DemoVehicleSimulator(scenario, clock = { now })
            var km = 0.0
            var litres = 0.0
            var cut = false
            repeat(3600) { // ten 90-second drive loops
                now += 250
                val s = sim.state()
                km += s.speedKph / 3600 * 0.25
                litres += s.fuelRateLph / 3600 * 0.25
                cut = cut || s.fuelCut
                assertTrue("MAP ${s.mapKpa}", s.mapKpa in 15.0..230.0)
            }
            println("$scenario ${km / litres} km/L")
            assertTrue("$scenario ${km / litres} km/L", km / litres in range)
            assertTrue("coasting cuts fuel", cut)
        }
    }
}
