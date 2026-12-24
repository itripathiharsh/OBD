package com.autopilot.obd.inspection

import android.content.Context
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.database.dao.InspectionDao
import com.autopilot.obd.database.entities.InspectionEntity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.obd.services.ObdSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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

private const val BUSY = "Another test is using the car. Finish or cancel it first."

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
    private val live: LiveTests = LiveTests(session),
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
            if (!live.claim()) { _message.value = BUSY; return@launch }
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
                live.release()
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
            if (!live.claim()) { _message.value = BUSY; return@launch }
            val car = session.session.value.vehicle?.id
            val before = session.session.value.lastScan?.takeIf { it.storedRead == CodeRead.OK }?.let { s -> (s.stored + s.pending).map { it.code }.toSet() }
            val t = TestDrive(System.currentTimeMillis(), before, i.gearbox?.let { it == "MANUAL" })
            testDrive = t
            _drive.value = t.progress(id)
            driveJob = scope.launch { live.watch(t, car) { _drive.value = t.progress(id) } }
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
                live.release()
            }
        }
    }

    fun cancelDrive() {
        if (testDrive == null || _drive.value.finishing) return
        driveJob?.cancel()
        testDrive = null
        _drive.value = DriveProgress()
        live.release()
    }

    // ------------------------------------------------------------------ short guided tests

    /** Warm-idle fuel corrections per inspection, kept until both fuels were measured. */
    private val gasTrims = java.util.concurrent.ConcurrentHashMap<Long, Map<GuidedKind, Double>>()

    fun startGuided(id: Long, kind: GuidedKind) {
        if (_guided.value.active || _drive.value.active || _scanning.value) return
        if (!live.claim()) { _message.value = BUSY; return }
        _guided.value = GuidedProgress(id, kind, "Starting…")
        // Started at once, so that a very early cancel still reaches the finally below.
        guidedJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val i = dao.find(id) ?: return@launch
                if (!connected()) throw LiveTests.Stop("Connect to the car first.")
                blockedReason(i)?.let { throw LiveTests.Stop(it) }
                val show = { hint: String, done: Float -> _guided.value = GuidedProgress(id, kind, hint, done.coerceIn(0f, 1f)) }
                val found = when (kind) {
                    GuidedKind.PEDAL -> listOf(live.pedal(show).let { if (it.points == 0 && !it.ownSensor) CarChecks.make(CarChecks.PEDAL, CheckStatus.NOT_AVAILABLE, "This car does not report its pedal or throttle position.") else GuidedTests.pedalCheck(it) })
                    GuidedKind.SENSORS -> live.sensors(show).let { v -> GuidedTests.sensors(v).filter { v.rearN > 0 || v.frontN > 0 || it.id == CarChecks.CATALYST || !offers(0x14) } }
                    GuidedKind.PETROL_TRIM, GuidedKind.GAS_TRIM -> listOf(trimTest(id, kind, show))
                }
                edit(id) { it.copy(carChecks = InspectionJson.writeCar(CarChecks.merge(InspectionJson.carChecks(it.carChecks), found))) }
            } catch (s: LiveTests.Stop) {
                _message.value = s.message
            } finally {
                live.release()
                _guided.value = GuidedProgress()
            }
        }
    }

    fun cancelGuided() {
        guidedJob?.cancel()
    }

    /** Some cars never send their sensor list. */
    private fun offers(pid: Int) = session.session.value.supportedPids.let { it.isEmpty() || pid in it }

    private suspend fun trimTest(id: Long, kind: GuidedKind, show: (String, Float) -> Unit): Check {
        val measured = live.trim(show) ?: return CarChecks.make(CarChecks.GAS, CheckStatus.NOT_AVAILABLE, "This car does not report its fuel corrections.")
        val both = gasTrims.merge(id, mapOf(kind to measured)) { old, new -> old + new }!!
        val petrol = both[GuidedKind.PETROL_TRIM]
        val gas = both[GuidedKind.GAS_TRIM]
        return if (petrol != null && gas != null) GuidedTests.gas(petrol, gas)
        else CarChecks.make(CarChecks.GAS, CheckStatus.NOT_CHECKED, "${if (petrol != null) "Petrol" else "Gas"} measured: %+.0f%%. Now switch the fuel and measure the other one.".format(petrol ?: gas))
    }

    // ------------------------------------------------------------------ photos

    private fun root() = File(context.filesDir, "inspections")
    private fun folder(id: Long) = File(root(), id.toString())
    fun photo(id: Long, name: String) = File(folder(id), name)

    /** An empty file for the camera app to fill. */
    fun newPhotoFile(id: Long, itemId: String): File = File(folder(id).apply { mkdirs() }, "$itemId-${System.currentTimeMillis()}.jpg").apply { createNewFile() }

    /** Shrinks the picture and saves it again, which also drops the location the camera may have added. */
    suspend fun keepPhoto(id: Long, itemId: String, file: File) {
        val ok = withContext(Dispatchers.IO) { runCatching { PhotoFiles.shrink(file) }.getOrDefault(false) }
        if (ok) answer(id, itemId) { it.copy(photos = it.photos + file.name) }
        else { withContext(Dispatchers.IO) { file.delete() }; _message.value = "The photo could not be saved." }
    }

    suspend fun removePhoto(id: Long, itemId: String, name: String) {
        answer(id, itemId) { it.copy(photos = it.photos - name) }
        withContext(Dispatchers.IO) { photo(id, name).delete() }
    }
}
