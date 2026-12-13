package com.autopilot.obd.analysis

import com.autopilot.obd.diagnostics.dtc.DtcScan

/**
 * Puts fault codes from the last scan onto the system cards. Live readings can look normal while the
 * car has a fault stored, and a card must not say "No issues seen" then.
 */
object CodeAreas {

    /** System a standard powertrain code belongs to (SAE J2012 groups); null when no card fits it. */
    fun areaOf(code: String): SystemArea? {
        if (!code.startsWith("P0", ignoreCase = true) || code.length < 5) return null
        val n = code.substring(1, 5).toIntOrNull(16) ?: return null
        return when (n) {
            in 0x0115..0x0119, in 0x0125..0x0126, 0x0128, 0x0217, in 0x0480..0x0485 -> SystemArea.COOLING
            in 0x0010..0x0029, in 0x0300..0x0399, in 0x0505..0x0507, in 0x0520..0x0524 -> SystemArea.ENGINE
            in 0x0030..0x0043, in 0x0050..0x0064, in 0x0130..0x0147, in 0x0150..0x0167, in 0x0400..0x0479, in 0x0486..0x0499 -> SystemArea.EMISSIONS
            in 0x0045..0x0049, in 0x0068..0x0069, in 0x0100..0x0114, in 0x0120..0x0124, in 0x0234..0x0250, in 0x0298..0x0299 -> SystemArea.AIR
            in 0x0087..0x0094, in 0x0148..0x0149, in 0x0170..0x0216, in 0x0218..0x0233, in 0x0251..0x0297 -> SystemArea.FUEL
            in 0x0560..0x0563, in 0x0620..0x0626 -> SystemArea.ELECTRICAL
            else -> null
        }
    }

    fun apply(systems: List<SystemStatus>, scan: DtcScan?): List<SystemStatus> {
        if (scan == null) return systems
        val confirmed = (scan.stored + scan.permanent).map { it.displayCode }.distinct().groupBy { areaOf(it) }
        val pending = scan.pending.map { it.displayCode }.distinct().groupBy { areaOf(it) }
        return systems.map { s ->
            val now = confirmed[s.area]
            val maybe = pending[s.area]
            when {
                now != null -> s.copy(health = SystemHealth.ATTENTION, summary = "Fault code ${now.joinToString()} in the last scan")
                maybe != null && s.health != SystemHealth.ATTENTION ->
                    s.copy(health = SystemHealth.WATCH, summary = "Pending code ${maybe.joinToString()} in the last scan")
                else -> s
            }
        }
    }
}
