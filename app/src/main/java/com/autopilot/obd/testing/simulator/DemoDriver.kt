package com.autopilot.obd.testing.simulator

/**
 * The person in the demo car. A test on the screen asks for something ("engine off", "start it"), and here the demo
 * car does it by itself, so that every test can be tried without a real car. Null lets it drive its usual round.
 */
object DemoDriver {
    /** [START] after [ENGINE_OFF] cranks a cold engine and leaves it idling. */
    enum class Ask { ENGINE_OFF, START, IDLE, HOLD, PEDAL }

    @Volatile var ask: Ask? = null
}
