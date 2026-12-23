package com.autopilot.obd.newvehicle

import android.content.Context
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.dao.NewVehicleDao
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.inspection.Answer
import com.autopilot.obd.inspection.PhotoFiles
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.ui.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Saves new-vehicle checks and their photos, and reads the connected car once when asked. */
class NewVehicleController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dao: NewVehicleDao,
    private val session: ObdSessionController,
) {
    private val writes = Mutex()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    fun observeAll(): Flow<List<NewVehicleEntity>> = dao.observeAll()
    fun clearMessage() { _message.value = null }
    fun say(text: String) { _message.value = text }

    suspend fun create(v: NewVehicleEntity): Long {
        val now = System.currentTimeMillis()
        return dao.insert(v.copy(id = 0, createdAtMs = now, updatedAtMs = now))
    }

    /** Every change goes through here, one at a time, so a slow write can never undo a newer one. */
    suspend fun edit(id: Long, change: (NewVehicleEntity) -> NewVehicleEntity) = writes.withLock {
        val old = dao.find(id) ?: return@withLock
        val new = change(old)
        if (new != old) dao.update(new.copy(updatedAtMs = System.currentTimeMillis()))
    }

    suspend fun answer(id: Long, itemId: String, change: (Answer) -> Answer) = edit(id) {
        val all = NewJson.answers(it.answers).toMutableMap()
        val old = all[itemId] ?: Answer()
        val new = change(old)
        all[itemId] = new
        // "Repaired" belonged to the old answer.
        val fixed = NewJson.rechecks(it.rechecks)
        it.copy(answers = NewJson.write(all), rechecks = if (new.status != old.status && itemId in fixed) NewJson.writeRechecks(fixed - itemId) else it.rechecks)
    }

    /** [fixed] is null to take the choice back. */
    suspend fun recheck(id: Long, lineId: String, fixed: Boolean?) = edit(id) {
        val all = NewJson.rechecks(it.rechecks)
        it.copy(rechecks = NewJson.writeRechecks(if (fixed == null) all - lineId else all + (lineId to fixed)))
    }

    suspend fun delete(id: Long) {
        writes.withLock { dao.delete(id) }
        withContext(Dispatchers.IO) { folder(id).deleteRecursively(); stampedFolder(id).deleteRecursively() }
    }

    // ------------------------------------------------------------------ the connected car

    /** Codes, VIN and the few counters that matter for a new car. Reads only; nothing is cleared. */
    fun scan(id: Long) {
        if (!_scanning.compareAndSet(expect = false, update = true)) return
        scope.launch {
            try {
                val v = dao.find(id) ?: return@launch
                val car = session.session.value.vehicle
                if (session.connectionState.value != ConnectionState.CONNECTED || car == null) { say(tr("Connect to the car first.")); return@launch }
                if (v.vehicleId != null && v.vehicleId != car.id) {
                    say(tr("Another car is connected now. This check belongs to the car that was scanned first, so nothing was saved."))
                    return@launch
                }
                val codes = session.runDiagnostics()
                if (codes == null) { say(session.session.value.error?.userMessage ?: tr("The scan did not work. Try again.")); return@launch }
                session.readVehicleInfo()
                val known = session.session.value.supportedPids
                val now = session.readNow(listOf(0x0C, 0x42, 0x21, 0x31, 0xA6).filter { known.isEmpty() || it in known })
                val s = session.session.value
                // The adapter may have been moved during the scan.
                if (s.vehicle?.id != car.id) { say(tr("The scan did not work. Try again.")); return@launch }
                val ready = s.readiness.takeIf { it.available }
                val values = ScanValues(
                    atMs = System.currentTimeMillis(), vin = s.vin,
                    stored = (codes.stored + codes.permanent).map { it.code }.distinct(), pending = codes.pending.map { it.code }.distinct(),
                    codesRead = codes.storedRead == CodeRead.OK, milOn = codes.milOn,
                    kmWithMil = now[0x21], kmSinceClear = now[0x31], odometerKm = now[0xA6]?.takeIf { it > 0 }, volts = now[0x42], rpm = now[0x0C],
                    monitorsOpen = ready?.incompleteCount, monitorsTotal = ready?.supported?.size,
                )
                // A new scan is new evidence, so earlier "repaired" marks on scan lines no longer hold.
                edit(id) {
                    it.copy(
                        scan = values.toJson(), scanRefused = false, vehicleId = car.id, isDemo = it.isDemo || s.isDemo,
                        rechecks = NewJson.writeRechecks(NewJson.rechecks(it.rechecks).filterKeys { k -> !k.startsWith("scan.") }),
                    )
                }
            } finally {
                _scanning.value = false
            }
        }
    }

    /** For a scan of the wrong car. */
    suspend fun clearScan(id: Long) = edit(id) { it.copy(scan = "{}", vehicleId = null, isDemo = false) }

    // ------------------------------------------------------------------ photos

    // Inside the folder of the used-car inspections, so backup, restore and the camera already cover it.
    private fun folder(id: Long) = File(context.filesDir, "inspections/new-$id")
    fun photo(id: Long, name: String) = File(folder(id), name)

    /** An empty file for the camera app to fill. */
    fun newPhotoFile(id: Long, itemId: String): File = File(folder(id).apply { mkdirs() }, PhotoStamp.name(itemId, System.currentTimeMillis())).apply { createNewFile() }

    /** Saves the picture under the moment it came back from the camera, which is the time printed on it later. */
    suspend fun keepPhoto(id: Long, itemId: String, file: File) {
        val kept = withContext(Dispatchers.IO) {
            val target = photo(id, PhotoStamp.name(itemId, System.currentTimeMillis()))
            if (runCatching { PhotoFiles.shrink(file) }.getOrDefault(false) && file.renameTo(target)) target else { file.delete(); null }
        }
        if (kept != null) answer(id, itemId) { it.copy(photos = it.photos + kept.name) } else say(tr("The photo could not be saved."))
    }

    suspend fun removePhoto(id: Long, itemId: String, name: String) {
        answer(id, itemId) { it.copy(photos = it.photos - name) }
        withContext(Dispatchers.IO) { photo(id, name).delete(); File(stampedFolder(id), name).delete() }
    }

    private fun stampedFolder(id: Long) = File(context.cacheDir, "reports/new-$id")

    /** Copies with date, time and VIN on them, for the PDF and the dealer. Unreadable photos are left out. */
    fun stamped(v: NewVehicleEntity, names: List<String>): Map<String, File> {
        val dir = stampedFolder(v.id)
        return names.mapNotNull { n ->
            PhotoStamp.stamp(photo(v.id, n), File(dir, n), PhotoStamp.lines(n, v.vin, tr("VIN not entered")))?.let { n to it }
        }.toMap()
    }
}
