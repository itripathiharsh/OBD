package com.autopilot.obd.ownership

import android.content.Context
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.dao.OwnershipDao
import com.autopilot.obd.database.entities.KnownCodeEntity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.obd.services.ObdSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Raises an alert when the car reports a fault code that was not there at the last check.
 *
 * While a real car is connected, the codes are read 45 seconds after connecting and then every 10 minutes
 * (live data pauses for a second or two meanwhile). "New" means not present at the previous check, so a code
 * that was cleared and comes back alerts again, and a pending code that becomes confirmed (which is when the
 * check-engine light comes on) alerts again too. Scans the user runs on the Diagnostics screen update what is
 * known without an alert, because the user is already looking at them.
 *
 * Only works while connected: a plain ELM327 cannot watch the car when the phone is not linked to it.
 */
class FaultWatcher(
    private val context: Context,
    private val scope: CoroutineScope,
    private val session: ObdSessionController,
    private val dao: OwnershipDao,
) {
    private var loop: Job? = null
    private val lock = Mutex()

    fun start() {
        scope.launch {
            session.session.map { it.connectionState == ConnectionState.CONNECTED && !it.isDemo && it.vehicle != null }
                .distinctUntilChanged()
                .collect { live ->
                    loop?.cancel()
                    loop = if (live) scope.launch { watch() } else null
                }
        }
        // Scans from the Diagnostics screen: remember their codes quietly.
        scope.launch {
            session.session.map { it.lastScan to it.vehicle?.id }.distinctUntilChanged().collect { (scan, id) ->
                if (scan != null && id != null && !session.session.value.isDemo) lock.withLock { remember(id, scan) }
            }
        }
    }

    private suspend fun watch() {
        delay(FIRST_CHECK_MS)
        while (true) {
            runCatching { checkOnce() }
            delay(INTERVAL_MS)
        }
    }

    suspend fun checkOnce() {
        val vehicle = session.session.value.vehicle ?: return
        val scan = session.peekCodes() ?: return
        val fresh = lock.withLock {
            val known = dao.knownCodes(vehicle.id)
            val found = FaultCheck.newCodes(known, scan)
            remember(vehicle.id, scan)
            found
        }
        if (fresh.isEmpty()) return
        // Save a full scan (with freeze frame) so the new fault is in the history and the report.
        session.runDiagnostics()
        val first = fresh.first()
        val more = if (fresh.size > 1) " and ${fresh.size - 1} more" else ""
        val lamp = if (scan.milOn == true) " The check-engine light is on." else ""
        Notifier.post(
            context,
            Notifier.CHANNEL_FAULTS,
            id = 40_000 + (vehicle.id % 1_000).toInt(),
            title = "New fault code ${first.code}$more",
            text = "${vehicle.name}: ${first.description}. ${first.kindText}.$lamp Open the app for what it means.",
            route = "diagnostics",
        )
    }

    private suspend fun remember(vehicleId: Long, scan: DtcScan) {
        val now = System.currentTimeMillis()
        val known = dao.knownCodes(vehicleId)
        dao.putKnownCodes(FaultCheck.nextKnown(vehicleId, known, scan, now))
        FaultCheck.gone(known, scan).forEach { dao.forgetCode(vehicleId, it.code, it.kind) }
    }

    companion object {
        const val FIRST_CHECK_MS = 45_000L
        const val INTERVAL_MS = 10 * 60_000L
    }
}

/** The comparison itself, kept free of Android so it can be tested. */
object FaultCheck {
    data class NewCode(val code: String, val kind: String, val description: String) {
        val kindText: String get() = when (kind) {
            "STORED" -> "Confirmed by the car"
            "PENDING" -> "Pending: seen once, not yet confirmed"
            else -> "Permanent: clears itself only after the car re-checks the system"
        }
    }

    private fun current(scan: DtcScan): List<Triple<String, String, String>> = buildList {
        if (scan.storedRead == CodeRead.OK) scan.stored.forEach { add(Triple(it.displayCode, "STORED", it.standardDescription ?: "Maker-specific code")) }
        if (scan.pendingRead == CodeRead.OK) scan.pending.forEach { add(Triple(it.displayCode, "PENDING", it.standardDescription ?: "Maker-specific code")) }
        if (scan.permanentRead == CodeRead.OK) scan.permanent.forEach { add(Triple(it.displayCode, "PERMANENT", it.standardDescription ?: "Maker-specific code")) }
    }

    /** Codes in this scan that were not present at the previous check. Permanent codes never alert on their own. */
    fun newCodes(known: List<KnownCodeEntity>, scan: DtcScan): List<NewCode> {
        val have = known.map { it.code to it.kind }.toSet()
        return current(scan)
            .filter { (code, kind, _) -> kind != "PERMANENT" && (code to kind) !in have }
            // A confirmed code is the stronger news; report it before a pending one.
            .sortedBy { if (it.second == "STORED") 0 else 1 }
            .distinctBy { it.first }
            .map { (code, kind, d) -> NewCode(code, kind, d) }
    }

    /** What is known after this scan: present codes, keeping when each was first seen. */
    fun nextKnown(vehicleId: Long, known: List<KnownCodeEntity>, scan: DtcScan, now: Long): List<KnownCodeEntity> {
        val first = known.associate { (it.code to it.kind) to it.firstSeenMs }
        return current(scan).map { (code, kind, _) -> KnownCodeEntity(vehicleId, code, kind, first[code to kind] ?: now, now) }
    }

    /** Known codes that this scan positively shows are gone. A list that could not be read forgets nothing. */
    fun gone(known: List<KnownCodeEntity>, scan: DtcScan): List<KnownCodeEntity> {
        val readKinds = buildSet {
            if (scan.storedRead == CodeRead.OK) add("STORED")
            if (scan.pendingRead == CodeRead.OK) add("PENDING")
            if (scan.permanentRead == CodeRead.OK) add("PERMANENT")
        }
        val present = current(scan).map { it.first to it.second }.toSet()
        return known.filter { it.kind in readKinds && (it.code to it.kind) !in present }
    }
}
