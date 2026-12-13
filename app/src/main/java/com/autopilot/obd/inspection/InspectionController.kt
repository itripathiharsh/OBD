package com.autopilot.obd.inspection

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.dao.InspectionDao
import com.autopilot.obd.database.entities.InspectionEntity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.obd.services.ObdSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * Used-car inspections: saves answers and photos, copies results from the connected car, and runs the test drive.
 *
 * Lives as long as the app, so a test drive continues when the screen changes.
 */
class InspectionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dao: InspectionDao,
    private val session: ObdSessionController,
) {
    private val writes = Mutex()
    private val _drive = MutableStateFlow(DriveProgress())
    val drive: StateFlow<DriveProgress> = _drive.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private var driveJob: Job? = null
    private var testDrive: TestDrive? = null

    fun observeAll(): Flow<List<InspectionEntity>> = dao.observeAll()
    fun clearMessage() { _message.value = null }
    fun say(text: String) { _message.value = text }

    suspend fun create(title: String): Long {
        val now = System.currentTimeMillis()
        return dao.insert(InspectionEntity(createdAtMs = now, updatedAtMs = now, title = title))
    }

    /** Every change goes through here, one at a time, so a slow write can never undo a newer one. */
    suspend fun edit(id: Long, change: (InspectionEntity) -> InspectionEntity) = writes.withLock {
        val old = dao.find(id) ?: return@withLock
        val new = change(old)
        if (new != old) dao.update(new.copy(updatedAtMs = System.currentTimeMillis()))
    }

    suspend fun answer(id: Long, itemId: String, change: (Answer) -> Answer) = edit(id) {
        val all = InspectionJson.answers(it.answers).toMutableMap()
        all[itemId] = change(all[itemId] ?: Answer())
        it.copy(answers = InspectionJson.write(all))
    }

    suspend fun delete(id: Long) {
        if (_drive.value.active && _drive.value.inspectionId == id) cancelDrive()
        writes.withLock { dao.delete(id) }
        withContext(Dispatchers.IO) { folder(id).deleteRecursively() }
    }

    // ------------------------------------------------------------------ the connected car

    private fun connected() = session.connectionState.value == ConnectionState.CONNECTED

    /** Null when this inspection may use the connected car, otherwise the reason why not. */
    fun blockedReason(i: InspectionEntity): String? {
        val car = session.session.value.vehicle?.id ?: return null
        return if (i.vehicleId == null || i.vehicleId == car) null
        else "Another car is connected now. This inspection belongs to the car it was started with, so nothing is copied. Start a new inspection for this car."
    }

    private fun carData(): CarData {
        val s = session.session.value
        val readings = session.readings.value
        fun r(pid: Int) = readings[pid]?.takeIf { it.status.isUsable }?.value
        return CarData(
            scan = s.lastScan, readiness = s.readiness, monitorTests = session.monitorTests.value,
            kmSinceClear = r(0x31), warmupsSinceClear = r(0x30), minutesSinceClear = r(0x4E), kmWithMil = r(0x21),
            odometerKm = r(0xA6), engineHours = r(0x7F), coolantC = r(0x05), vin = s.vin, supported = s.supportedPids, analysis = session.analysis.value,
        )
    }

    /** Copies what the car currently reports for [step]. Safe to call again and again. */
    suspend fun capture(id: Long, step: InspectionStep) {
        if (!connected()) return
        val s = session.session.value
        val vehicle = s.vehicle ?: return
        val data = carData()
        edit(id) { i ->
            if (blockedReason(i) != null) return@edit i
            val known = InspectionJson.carChecks(i.carChecks)
            val merged = CarChecks.merge(known, CarChecks.forStep(step, data, i.paperVin, i.dashKm))
            if (merged == known && i.vehicleId != null) return@edit i
            i.copy(vehicleId = vehicle.id, carVin = s.vin ?: i.carVin, isDemo = i.isDemo || s.isDemo, carChecks = InspectionJson.writeCar(merged))
        }
    }

    /** Changing the typed VIN or km makes the old comparison wrong, so it is dropped and measured again. */
    suspend fun updateDetails(id: Long, change: (InspectionEntity) -> InspectionEntity) {
        edit(id) { old ->
            val new = change(old)
            val car = InspectionJson.carChecks(new.carChecks).toMutableMap()
            if (new.paperVin != old.paperVin) { car.remove(CarChecks.VIN); new.carVin?.let { car[CarChecks.VIN] = CarChecks.vin(it, new.paperVin) } }
            if (new.dashKm != old.dashKm) car.remove(CarChecks.ODOMETER)
            new.copy(carChecks = InspectionJson.writeCar(car))
        }
        capture(id, InspectionStep.START)
    }

    /** Fault codes first, then the car's own test results. */
    fun scan(id: Long) {
        if (_scanning.value) return
        scope.launch {
            val i = dao.find(id) ?: return@launch
            blockedReason(i)?.let { _message.value = it; return@launch }
            _scanning.value = true
            try {
                if (session.runDiagnostics() == null) {
                    _message.value = session.session.value.error?.userMessage ?: "The scan did not work. Try again."
                } else {
                    session.readMonitorTests()
                }
                capture(id, InspectionStep.START)
            } finally {
                _scanning.value = false
            }
        }
    }

    // ------------------------------------------------------------------ test drive

    fun startDrive(id: Long) {
        if (_drive.value.active) return
        scope.launch {
            val i = dao.find(id) ?: return@launch
            if (!connected()) { _message.value = "Connect to the car first."; return@launch }
            blockedReason(i)?.let { _message.value = it; return@launch }
            val car = session.session.value.vehicle?.id
            val before = session.session.value.lastScan?.takeIf { it.storedRead == CodeRead.OK }?.let { s -> (s.stored + s.pending).map { it.code }.toSet() }
            val t = TestDrive(System.currentTimeMillis(), before, i.gearbox?.let { it == "MANUAL" })
            testDrive = t
            _drive.value = t.progress(id)
            driveJob = scope.launch {
                while (true) {
                    val now = System.currentTimeMillis()
                    // During a short drop, or with another car, nothing is counted.
                    if (connected() && session.session.value.vehicle?.id == car) {
                        fun fresh(pid: Int) = session.readings.value[pid]?.takeIf { it.status.isUsable && now - it.timestampMs < 3_000 }?.value
                        t.sample(now, session.analysis.value.derived.distanceKm, fresh(0x0D), fresh(0x0C), fresh(0x05), fresh(0x04))
                        _drive.value = t.progress(id)
                    }
                    delay(250)
                }
            }
        }
    }

    /** Stops measuring, scans again and saves the result. */
    fun finishDrive() {
        val t = testDrive ?: return
        val id = _drive.value.inspectionId
        if (_drive.value.finishing) return
        driveJob?.cancel()
        _drive.value = _drive.value.copy(finishing = true)
        scope.launch {
            try {
                val i = dao.find(id)
                val usable = i != null && connected() && blockedReason(i) == null
                val after = if (usable) session.runDiagnostics() else null
                if (!usable) _message.value = "The car was not connected at the end, so the scan after the drive is missing."
                edit(id) {
                    // A full repeat replaces the earlier drive. One cut short does not erase it.
                    val merged = CarChecks.merge(InspectionJson.carChecks(it.carChecks), t.results(session.analysis.value, after))
                    it.copy(carChecks = InspectionJson.writeCar(merged))
                }
                if (after != null) capture(id, InspectionStep.START)
            } finally {
                testDrive = null
                _drive.value = DriveProgress()
            }
        }
    }

    fun cancelDrive() {
        driveJob?.cancel()
        testDrive = null
        _drive.value = DriveProgress()
    }

    // ------------------------------------------------------------------ photos

    private fun root() = File(context.filesDir, "inspections")
    private fun folder(id: Long) = File(root(), id.toString())
    fun photo(id: Long, name: String) = File(folder(id), name)

    /** An empty file for the camera app to fill. */
    fun newPhotoFile(id: Long, itemId: String): File = File(folder(id).apply { mkdirs() }, "$itemId-${System.currentTimeMillis()}.jpg").apply { createNewFile() }

    /** Shrinks the picture and saves it again, which also drops the location the camera may have added. */
    suspend fun keepPhoto(id: Long, itemId: String, file: File) {
        val ok = withContext(Dispatchers.IO) { runCatching { shrink(file) }.getOrDefault(false) }
        if (ok) answer(id, itemId) { it.copy(photos = it.photos + file.name) }
        else { withContext(Dispatchers.IO) { file.delete() }; _message.value = "The photo could not be saved." }
    }

    suspend fun removePhoto(id: Long, itemId: String, name: String) {
        answer(id, itemId) { it.copy(photos = it.photos - name) }
        withContext(Dispatchers.IO) { photo(id, name).delete() }
    }

    private fun shrink(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return false
        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = max(1, Integer.highestOneBit(longest / PHOTO_PX).coerceAtLeast(1)) }) ?: return false
        val turn = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        val scale = (PHOTO_PX.toFloat() / max(raw.width, raw.height)).coerceAtMost(1f)
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postScale(scale, scale); postRotate(turn) }, true)
        file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        return true
    }

    private companion object { const val PHOTO_PX = 1_400 }
}
