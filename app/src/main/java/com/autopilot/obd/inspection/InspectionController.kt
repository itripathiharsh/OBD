package com.autopilot.obd.inspection

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.autopilot.obd.analysis.FuelKind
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
    private val _guided = MutableStateFlow(GuidedProgress())
    val guided: StateFlow<GuidedProgress> = _guided.asStateFlow()
    private var guidedJob: Job? = null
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
        if (_guided.value.inspectionId == id) cancelGuided()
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
        val info = session.vehicleInfo.value
        val rpmFresh = readings[0x0C]?.takeIf { it.status.isUsable && System.currentTimeMillis() - it.timestampMs < 3_000 }?.value
        return CarData(
            scan = s.lastScan, readiness = s.readiness, monitorTests = session.monitorTests.value,
            kmSinceClear = r(0x31), warmupsSinceClear = r(0x30), minutesSinceClear = r(0x4E), kmWithMil = r(0x21),
            odometerKm = r(0xA6), engineHours = r(0x7F), coolantC = r(0x05), vin = s.vin, supported = s.supportedPids, analysis = session.analysis.value,
            snapshot = s.lastFreezeFrame, engineStarts = info?.ignitionCycles, infoRead = info != null, rpm = rpmFresh, intakeC = r(0x0F), ambientC = r(0x46), adBluePct = r(0x85),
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
            if (new.dashKm != old.dashKm) { car.remove(CarChecks.ODOMETER); car.remove(CarChecks.START_KM) }
            new.copy(carChecks = InspectionJson.writeCar(car))
        }
        capture(id, InspectionStep.START)
    }

    /** Fault codes first, then the car's own test results. */
    fun scan(id: Long) {
        if (_scanning.value || _guided.value.active) return
        scope.launch {
            val i = dao.find(id) ?: return@launch
            blockedReason(i)?.let { _message.value = it; return@launch }
            _scanning.value = true
            try {
                if (session.runDiagnostics() == null) {
                    _message.value = session.session.value.error?.userMessage ?: "The scan did not work. Try again."
                } else {
                    session.readMonitorTests()
                    session.readVehicleInfo()
                }
                capture(id, InspectionStep.START)
            } finally {
                _scanning.value = false
            }
        }
    }

    // ------------------------------------------------------------------ test drive

    fun startDrive(id: Long) {
        if (_drive.value.active || _guided.value.active) return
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
                val supported = session.session.value.supportedPids
                val pressure = listOf(0x6D, 0x70, 0x69, 0x2C, 0x2D).filter { it in supported }.let { if (0x69 in it) it - setOf(0x2C, 0x2D) else it }
                // Once a second, both values from the same moment. A separate loop, so a slow answer never delays the rest.
                if (pressure.isNotEmpty()) launch {
                    while (true) {
                        if (connected() && session.session.value.vehicle?.id == car) {
                            val v = session.readNow(pressure)
                            val now = System.currentTimeMillis()
                            fun fresh(pid: Int) = session.readings.value[pid]?.takeIf { it.status.isUsable && now - it.timestampMs < 2_000 }?.value
                            t.pressures(v, fresh(0x04), fresh(0x0C))
                        }
                        delay(1_000)
                    }
                }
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
                    val merged = CarChecks.merge(InspectionJson.carChecks(it.carChecks), t.results(session.analysis.value, after, session.session.value.supportedPids))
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

    // ------------------------------------------------------------------ short guided tests

    /** Warm-idle fuel corrections per inspection, kept until both fuels were measured. */
    private val gasTrims = java.util.concurrent.ConcurrentHashMap<Long, Map<GuidedKind, Double>>()

    private class Stop(message: String) : Exception(message)

    fun startGuided(id: Long, kind: GuidedKind) {
        if (_guided.value.active || _drive.value.active || _scanning.value) return
        _guided.value = GuidedProgress(id, kind, "Starting…")
        guidedJob = scope.launch {
            try {
                val i = dao.find(id) ?: return@launch
                if (!connected()) throw Stop("Connect to the car first.")
                blockedReason(i)?.let { throw Stop(it) }
                val found = when (kind) {
                    GuidedKind.PEDAL -> listOf(pedalTest(id))
                    GuidedKind.SENSORS -> sensorTest(id)
                    GuidedKind.PETROL_TRIM, GuidedKind.GAS_TRIM -> listOf(trimTest(id, kind))
                }
                edit(id) { it.copy(carChecks = InspectionJson.writeCar(CarChecks.merge(InspectionJson.carChecks(it.carChecks), found))) }
            } catch (s: Stop) {
                _message.value = s.message
            } finally {
                _guided.value = GuidedProgress()
            }
        }
    }

    fun cancelGuided() {
        guidedJob?.cancel()
    }

    private fun show(id: Long, kind: GuidedKind, hint: String, done: Float) {
        _guided.value = GuidedProgress(id, kind, hint, done.coerceIn(0f, 1f))
    }

    /** Current value, or null when it is missing or old. Stops the test when the car is gone or was swapped. */
    private fun now(pid: Int, car: Long?): Double? {
        if (!connected() || session.session.value.vehicle?.id != car) throw Stop("The connection was lost, so the test stopped.")
        return session.readings.value[pid]?.takeIf { it.status.isUsable && System.currentTimeMillis() - it.timestampMs < 3_000 }?.value
    }

    /** Some cars never send their sensor list. Then the test simply tries. */
    private fun offers(supported: Set<Int>, pid: Int) = supported.isEmpty() || pid in supported

    private suspend fun pedalTest(id: Long): Check {
        val s = session.session.value
        val car = s.vehicle?.id
        val fuel = session.analysis.value.context.fuel
        if (fuel == FuelKind.HYBRID || fuel == FuelKind.ELECTRIC) throw Stop("Not for hybrid or electric cars: with the ignition on they could drive off.")
        val pid = listOf(0x49, 0x11).firstOrNull { offers(s.supportedPids, it) }
            ?: return CarChecks.make(CarChecks.PEDAL, CheckStatus.NOT_AVAILABLE, "This car does not report its pedal or throttle position.")
        val points = mutableListOf<GuidedTests.Point>()
        val began = System.currentTimeMillis()
        while (true) {
            val rpm = now(0x0C, car)
            val t = System.currentTimeMillis() - began
            if (rpm != null && rpm > 0) throw Stop("The engine is running. Switch it off, leave the ignition on, and start this test again.")
            if (rpm == null && t > 4_000) throw Stop("The engine speed could not be read, so the app cannot tell that the engine is off.")
            if (t >= GuidedTests.PEDAL_MS) break
            if (rpm != null) session.readNow(listOf(pid))[pid]?.let { points += GuidedTests.Point(t, it) }
            show(id, GuidedKind.PEDAL, "Press slowly to the floor, then let go slowly. Now: ${points.lastOrNull()?.v?.let { "%.0f%%".format(it) } ?: "–"}", t.toFloat() / GuidedTests.PEDAL_MS)
            delay(40)
        }
        return GuidedTests.pedal(points, pid == 0x49)
    }

    private suspend fun sensorTest(id: Long): List<Check> {
        val s = session.session.value
        val car = s.vehicle?.id
        if (s.isDemo) throw Stop("The demo car keeps driving, so this test needs a real car.")
        val front = offers(s.supportedPids, 0x14)
        if (!offers(s.supportedPids, 0x15)) return GuidedTests.sensors(emptyList(), emptyList()).filter { !front || it.id == CarChecks.CATALYST }
        val pids = if (front) listOf(0x14, 0x15) else listOf(0x15)
        val a = mutableListOf<GuidedTests.Point>()
        val b = mutableListOf<GuidedTests.Point>()
        val began = System.currentTimeMillis()
        var steadySince: Long? = null
        var measured = 0L
        var last = began
        while (measured < GuidedTests.SENSOR_MS) {
            val t = System.currentTimeMillis()
            if (t - began > 240_000) throw Stop("The engine speed was not held steady long enough. Try again.")
            parkedAndWarm(car)
            val rpm = now(0x0C, car)
            val ok = rpm != null && rpm in GuidedTests.HOLD_RPM
            // A change of engine speed upsets both sensors, so each new start waits first.
            if (!ok) steadySince = null else if (steadySince == null) steadySince = t
            val settled = steadySince?.let { t - it >= (if (a.isEmpty() && b.isEmpty()) GuidedTests.SENSOR_SETTLE_MS else 3_000L) } == true
            if (settled) {
                val v = session.readNow(pids)
                v[0x14]?.let { a += GuidedTests.Point(t, it) }
                v[0x15]?.let { b += GuidedTests.Point(t, it) }
                measured += System.currentTimeMillis() - last
            }
            last = System.currentTimeMillis()
            show(id, GuidedKind.SENSORS, "${if (ok) "Good, hold it there" else "Hold about 2,500 rpm"}. Now: ${rpm?.let { "%,.0f rpm".format(it) } ?: "–"}", measured.toFloat() / GuidedTests.SENSOR_MS)
            delay(30)
        }
        return GuidedTests.sensors(a, b)
    }

    private suspend fun trimTest(id: Long, kind: GuidedKind): Check {
        val s = session.session.value
        val car = s.vehicle?.id
        if (s.isDemo) throw Stop("The demo car keeps driving and has no gas kit, so this test needs a real car.")
        if (!offers(s.supportedPids, 0x06) || !offers(s.supportedPids, 0x07)) return CarChecks.make(CarChecks.GAS, CheckStatus.NOT_AVAILABLE, "This car does not report its fuel corrections.")
        val values = mutableListOf<Double>()
        val began = System.currentTimeMillis()
        val total = GuidedTests.TRIM_SETTLE_MS + GuidedTests.TRIM_MS
        while (true) {
            val t = System.currentTimeMillis() - began
            if (t >= total) break
            parkedAndWarm(car)
            val rpm = now(0x0C, car)
            if (rpm != null && rpm > 1_300) throw Stop("Leave the engine idling without touching the accelerator, then start again.")
            if (t >= GuidedTests.TRIM_SETTLE_MS) {
                val v = session.readNow(listOf(0x06, 0x07))
                val short = v[0x06]
                val long = v[0x07]
                if (short != null && long != null) values += short + long
            }
            show(id, kind, if (t < GuidedTests.TRIM_SETTLE_MS) "Waiting for the engine to settle…" else "Measuring. Leave it idling.", t.toFloat() / total)
            delay(300)
        }
        if (values.size < 20) throw Stop("Too few readings arrived. Try again.")
        if (values.all { it == 0.0 }) throw Stop("The engine is not correcting its fuel right now, so there is nothing to compare. Try again when it is fully warm.")
        val both = gasTrims.merge(id, mapOf(kind to values.average())) { old, new -> old + new }!!
        val petrol = both[GuidedKind.PETROL_TRIM]
        val gas = both[GuidedKind.GAS_TRIM]
        return if (petrol != null && gas != null) GuidedTests.gas(petrol, gas)
        else CarChecks.make(CarChecks.GAS, CheckStatus.NOT_CHECKED, "${if (petrol != null) "Petrol" else "Gas"} measured: %+.0f%%. Now switch the fuel and measure the other one.".format(petrol ?: gas))
    }

    private fun parkedAndWarm(car: Long?) {
        if ((now(0x0D, car) ?: 0.0) > 2) throw Stop("The car is moving. This test is only for a parked car.")
        if (now(0x0C, car)?.let { it < 300 } == true) throw Stop("Start the engine first.")
        val coolant = session.readings.value[0x05]?.takeIf { it.status.isUsable }?.value
        if (coolant != null && coolant < 70) throw Stop("The engine is at %.0f °C. Let it warm up to at least 70 °C first.".format(coolant))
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
