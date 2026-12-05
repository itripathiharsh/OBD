package com.autopilot.obd.diagnostics.dtc

/** A single readiness monitor state. */
data class MonitorResult(
    val key: MonitorKey,
    val available: Boolean,
    val complete: Boolean,
) {
    val state: MonitorState
        get() = when {
            !available -> MonitorState.UNSUPPORTED
            complete -> MonitorState.COMPLETE
            else -> MonitorState.INCOMPLETE
        }
}

enum class MonitorState(val label: String) {
    COMPLETE("Complete"),
    INCOMPLETE("Incomplete"),
    UNSUPPORTED("Not supported"),
}

enum class MonitorKey(val label: String, val description: String) {
    MISFIRE("Misfire", "Detects misfire events that could damage the catalyst."),
    FUEL_SYSTEM("Fuel system", "Verifies closed-loop fuel control within adaptive limits."),
    COMPONENTS("Components", "Checks that sensor and actuator circuits respond correctly."),
    CATALYST("Catalyst", "Verifies the three-way catalyst's oxygen storage capacity."),
    HEATED_CATALYST("Heated catalyst", "Checks the catalyst pre-heater circuit."),
    EVAPORATIVE("EVAP", "Tests the fuel vapour system for leaks."),
    SECONDARY_AIR("Secondary air", "Checks the secondary air injection system."),
    AC_REFRIGERANT("A/C refrigerant", "Verifies refrigerant pressure sensor plausibility."),
    OXYGEN_SENSOR("Oxygen sensor", "Checks oxygen sensor response and switching."),
    OXYGEN_HEATER("Oxygen heater", "Checks the O2 sensor heater circuit."),
    EGR("EGR", "Verifies exhaust gas recirculation flow."),
    NMHC_CATALYST("NMHC catalyst", "Diesel oxidation catalyst efficiency."),
    NOX_SCR("NOx/SCR", "Selective catalytic reduction efficiency."),
    NMHC_ADSORBER("NMHC adsorber", "Hydrocarbon adsorber efficiency."),
    PM_FILTER("PM filter", "Particulate filter monitoring."),
    EGR_VVT("EGR/VVT", "Diesel EGR and variable valve timing monitoring."),
    BOOST_PRESSURE("Boost pressure", "Turbo boost control plausibility."),
    EXHAUST_GAS_SENSOR("Exhaust gas sensor", "Wide-band sensor/NOx sensor monitoring."),
}

data class Readiness(
    val monitors: List<MonitorResult>,
    val sparkIgnition: Boolean,
    val available: Boolean,
) {
    val supported: List<MonitorResult> get() = monitors.filter { it.available }
    val incompleteCount: Int get() = supported.count { !it.complete }
    val completeCount: Int get() = supported.count { it.complete }
    val isFullyComplete: Boolean get() = available && supported.isNotEmpty() && incompleteCount == 0

    companion object {
        val Unavailable = Readiness(emptyList(), true, false)
    }
}
