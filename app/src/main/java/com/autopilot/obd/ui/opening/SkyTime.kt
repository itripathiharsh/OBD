package com.autopilot.obd.ui.opening

/** Which sky the opening animation shows. It follows the phone's clock, so no location is needed. */
enum class SkyTime {
    MORNING, DAY, EVENING, NIGHT;

    companion object {
        /** [hour] is 0 to 23, local time. */
        fun at(hour: Int): SkyTime = when (hour) {
            in 5..8 -> MORNING
            in 9..16 -> DAY
            in 17..18 -> EVENING
            else -> NIGHT
        }
    }
}
