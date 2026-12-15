package com.autopilot.obd.obd

import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.obd.services.AutoStart
import com.autopilot.obd.obd.services.SavedAdapter
import com.autopilot.obd.vehicle.profiles.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One-tap and automatic connecting: which adapter is remembered, and when the car's Bluetooth starts a drive. */
class AutoConnectTest {

    private fun saved(id: String?, transport: String?, name: String? = null) =
        SavedAdapter.from(AppSettings(lastAdapterId = id, lastTransport = transport, lastAdapterName = name))

    @Test fun realAdaptersAreRemembered() {
        assertEquals(SavedAdapter("00:1D:A5:68:98:8B", ConnectionMode.BLUETOOTH_CLASSIC, "OBDII"), saved("00:1D:A5:68:98:8B", "BLUETOOTH_CLASSIC", "OBDII"))
        assertEquals(ConnectionMode.BLE, saved("AA:BB:CC:DD:EE:FF", "BLE", "IOS-Vlink")!!.mode)
        assertEquals("Wi-Fi adapter", saved("tcp://192.168.0.10:35000", "WIFI")!!.name)
    }

    @Test fun demoUsbAndBrokenEntriesAreNot() {
        assertNull(saved("demo", "DEMO"))
        assertNull(saved("usb:1002", "USB"))
        assertNull(saved(null, "WIFI"))
        assertNull(saved("x", null))
        assertNull(saved("x", "TELEPORT"))
        assertNull("a Wi-Fi id must hold a host and port", saved("192.168.0.10", "WIFI"))
    }

    @Test fun wifiAddressIsParsed() {
        assertEquals("192.168.0.10" to 35000, SavedAdapter.parseTcp("tcp://192.168.0.10:35000"))
        assertNull(SavedAdapter.parseTcp("tcp://192.168.0.10:99999"))
        assertNull(SavedAdapter.parseTcp("192.168.0.10:35000"))
    }

    private fun decide(enabled: Boolean = true, car: String? = "11:22:33:44:55:66", event: String? = "11:22:33:44:55:66",
                       joined: Boolean = true, saved: Boolean = true, connected: Boolean = false) =
        AutoStart.decide(enabled, car, event, joined, saved, connected)

    @Test fun joiningTheCarStartsADrive() {
        assertEquals(AutoStart.Action.START, decide())
        assertEquals("address case does not matter", AutoStart.Action.START, decide(event = "11:22:33:44:55:66".lowercase()))
    }

    @Test fun nothingHappensWhenItShouldNot() {
        assertEquals("turned off", AutoStart.Action.NONE, decide(enabled = false))
        assertEquals("no car chosen", AutoStart.Action.NONE, decide(car = null))
        assertEquals("headphones, not the car", AutoStart.Action.NONE, decide(event = "AA:AA:AA:AA:AA:AA"))
        assertEquals("no adapter saved yet", AutoStart.Action.NONE, decide(saved = false))
        assertEquals("already connected by hand", AutoStart.Action.NONE, decide(connected = true))
    }

    @Test fun leavingTheCarEndsTheDrive() {
        assertEquals(AutoStart.Action.STOP, decide(joined = false))
        assertEquals(AutoStart.Action.STOP, decide(joined = false, connected = true))
        assertEquals(AutoStart.Action.NONE, decide(joined = false, event = "AA:AA:AA:AA:AA:AA"))
    }
}
