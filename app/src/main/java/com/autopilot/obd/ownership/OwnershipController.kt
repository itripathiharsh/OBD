package com.autopilot.obd.ownership

import android.content.Context
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.database.dao.OwnershipDao
import com.autopilot.obd.database.dao.SpecDao
import com.autopilot.obd.database.entities.FuelFillEntity
import com.autopilot.obd.database.entities.OdometerReadingEntity
import com.autopilot.obd.database.entities.ServiceItemEntity
import com.autopilot.obd.database.entities.VehicleEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The owner's side of the car: fuel log, odometer, service and document reminders. Works without the adapter;
 * the adapter only adds trip distances (and, on cars that report it, the odometer itself).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnershipController(
    private val context: Context,
    scope: CoroutineScope,
    private val dao: OwnershipDao,
    private val specDao: SpecDao,
    /** The car the screens are about: the connected one, else the one used last. */
    private val vehicle: Flow<VehicleEntity?>,
) {
    /** Odometer now: the latest reading plus logged trips since. */
    data class OdometerEstimate(val km: Double, val readingKm: Double, val readingMs: Long, val source: String, val tripKmSince: Double) {
        val exact: Boolean get() = tripKmSince < 0.5
    }

    data class ServiceRow(val item: ServiceItemEntity, val status: ServiceSchedule.Status, val template: ServiceSchedule.Template?)

    val currentVehicle: StateFlow<VehicleEntity?> = vehicle.stateIn(scope, SharingStarted.Eagerly, null)

    val odometer: StateFlow<OdometerEstimate?> = currentVehicle.flatMapLatest { v ->
        if (v == null) flowOf(null) else dao.observeLatestOdometer(v.id).flatMapLatest { r ->
            if (r == null) flowOf(null) else dao.observeTripKmSince(v.id, r.timeMs).map { extra ->
                OdometerEstimate(r.km + extra, r.km, r.timeMs, r.source, extra)
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val fills: StateFlow<List<FuelFillEntity>> = currentVehicle.flatMapLatest { v ->
        if (v == null) flowOf(emptyList()) else dao.observeFills(v.id)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val fuelSummary: StateFlow<FuelEconomy.Summary?> = combine(currentVehicle, fills) { v, f -> v to f }
        .map { (v, f) -> if (v == null || f.isEmpty()) null else FuelEconomy.compute(f, specDao.tripsOf(v.id)) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val service: StateFlow<List<ServiceRow>> = currentVehicle.flatMapLatest { v ->
        if (v == null) flowOf(emptyList()) else combine(dao.observeServiceItems(v.id), odometer) { items, odo ->
            val now = System.currentTimeMillis()
            items.map { ServiceRow(it, ServiceSchedule.status(it, odo?.km, now), ServiceSchedule.template(it.kind)) }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val seeding = Mutex()

    /** A car gets the built-in list once, the first time its reminders are opened. */
    suspend fun ensureServiceItems(v: VehicleEntity) = seeding.withLock {
        if (dao.serviceItems(v.id).isNotEmpty()) return@withLock
        val fuel = specDao.specs(v.id)?.fuel?.let { runCatching { FuelKind.valueOf(it) }.getOrNull() } ?: FuelKind.parse(v.fuelType)
        dao.insertServiceItems(ServiceSchedule.defaultsFor(v.id, fuel))
    }

    suspend fun tankLitres(vehicleId: Long): Double? = specDao.specs(vehicleId)?.tankLitres
    suspend fun fuelPrice(vehicleId: Long): Double? = specDao.specs(vehicleId)?.fuelPricePerUnit
    suspend fun fuelOf(v: VehicleEntity): FuelKind =
        specDao.specs(v.id)?.fuel?.let { runCatching { FuelKind.valueOf(it) }.getOrNull() }?.takeIf { it != FuelKind.UNKNOWN } ?: FuelKind.parse(v.fuelType)

    /** Saves a fill and records its odometer as a reading. Returns the problems instead when it cannot be saved. */
    suspend fun saveFill(fill: FuelFillEntity): List<String> {
        val all = dao.fills(fill.vehicleId)
        val problems = FuelEconomy.validate(fill, all, tankLitres(fill.vehicleId))
        if (problems.isNotEmpty()) return problems
        dao.upsertFill(fill)
        // A fill typed in later for an earlier day must not move the odometer back.
        val latest = dao.latestOdometer(fill.vehicleId)
        if (latest == null || fill.timeMs >= latest.timeMs) {
            dao.insertOdometer(OdometerReadingEntity(vehicleId = fill.vehicleId, timeMs = fill.timeMs, km = fill.odometerKm, source = "FUEL"))
        }
        return emptyList()
    }

    suspend fun deleteFill(id: Long) = dao.deleteFill(id)

    suspend fun setOdometer(vehicleId: Long, km: Double, source: String = "USER", timeMs: Long = System.currentTimeMillis()) {
        if (km <= 0) return
        dao.insertOdometer(OdometerReadingEntity(vehicleId = vehicleId, timeMs = timeMs, km = km, source = source))
    }

    /**
     * Odometer the car itself reported (request 01 A6). Stored at most once an hour, and never when it is
     * lower than what is already known by more than a rounding step, which would mean a wrong reply.
     */
    suspend fun carOdometer(vehicleId: Long, km: Double) {
        val latest = dao.latestOdometer(vehicleId)
        val now = System.currentTimeMillis()
        if (latest != null && latest.source == "CAR" && now - latest.timeMs < 60 * 60 * 1000L) return
        if (latest != null && km < latest.km - 1.0 && latest.source == "CAR") return
        setOdometer(vehicleId, km, "CAR", now)
    }

    suspend fun saveServiceItem(item: ServiceItemEntity) {
        dao.upsertServiceItem(item.copy(notified = null))
    }

    /** Marks an item done now (or at a given date and odometer) and starts its next interval. */
    suspend fun markDone(item: ServiceItemEntity, atMs: Long, atKm: Double?) {
        dao.upsertServiceItem(item.copy(lastDoneMs = atMs, lastDoneKm = atKm ?: item.lastDoneKm, notified = null))
        if (atKm != null) {
            val latest = dao.latestOdometer(item.vehicleId)
            if (latest == null || atMs >= latest.timeMs) setOdometer(item.vehicleId, atKm, "SERVICE", atMs)
        }
    }

    suspend fun deleteServiceItem(id: Long) = dao.deleteServiceItem(id)

    /**
     * Sends each due or soon reminder once. Runs daily in the background and when the app opens.
     * Uses each car's own odometer estimate.
     */
    suspend fun checkReminders(vehicles: List<VehicleEntity>) {
        val now = System.currentTimeMillis()
        val names = vehicles.associate { it.id to it.name }
        dao.enabledServiceItems().groupBy { it.vehicleId }.forEach { (vehicleId, items) ->
            if (vehicleId !in names) return@forEach
            val reading = dao.latestOdometer(vehicleId)
            val odo = reading?.let { it.km + dao.tripKmSince(vehicleId, it.timeMs) }
            items.forEach { item ->
                val status = ServiceSchedule.status(item, odo, now)
                val tag = ServiceSchedule.reminderToSend(item, status) ?: return@forEach
                val due = status.level == ServiceSchedule.Level.DUE
                Notifier.post(
                    context,
                    Notifier.CHANNEL_REMINDERS,
                    id = 50_000 + (item.id % 10_000).toInt(),
                    title = if (due) "${item.title}: due" else "${item.title}: due soon",
                    text = "${names[vehicleId]} · ${status.text}",
                    route = "service",
                )
                dao.markNotified(item.id, tag)
            }
        }
    }
}
