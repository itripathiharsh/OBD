package com.autopilot.obd.coaching

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.autopilot.obd.core.logging.DiagnosticLog
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * The phone's own motion sensors, used while a trip runs:
 *  - Gyroscope + gravity: the car's turn rate about the vertical, whichever way the phone is mounted.
 *    Turn rate × road speed (from the car) gives the sideways pull in a bend.
 *  - Air pressure (barometer), where the phone has one: height changes, for hills. GPS height is far too
 *    noisy (±10 m) for the slope of a road, so it is not used.
 *
 * No permission is needed for these sensors. Readings are only used while the adapter is connected and
 * are never stored raw.
 */
class PhoneMotion(context: Context) {
    private val manager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gyro = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravitySensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val pressure = manager?.getDefaultSensor(Sensor.TYPE_PRESSURE)

    val hasGyro: Boolean get() = gyro != null && gravitySensor != null
    val hasBarometer: Boolean get() = pressure != null

    private var thread: HandlerThread? = null
    @Volatile private var running = false

    private val gravity = FloatArray(3)
    private var gravityReady = false
    /** Slow average of the gravity direction: if the live one swings away from it, the phone was moved. */
    private val settled = DoubleArray(3)
    private var unsteadyUntil = 0L
    private var yawSum = 0.0
    private var yawCount = 0
    private var windowStart = 0L
    private var pressureSmooth: Double? = null
    private var lastAltitudeMs = 0L

    private var onYaw: ((Long, Double, Boolean) -> Unit)? = null
    private var onAltitude: ((Long, Double) -> Unit)? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val now = System.currentTimeMillis()
            when (e.sensor.type) {
                Sensor.TYPE_GRAVITY -> setGravity(e.values, 1f, now)
                // Without a gravity sensor, a slow average of the accelerometer is gravity.
                Sensor.TYPE_ACCELEROMETER -> setGravity(e.values, 0.1f, now)
                Sensor.TYPE_GYROSCOPE -> onGyro(e.values, now)
                Sensor.TYPE_PRESSURE -> onPressure(e.values[0].toDouble(), now)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun setGravity(v: FloatArray, alpha: Float, now: Long) {
        for (i in 0..2) gravity[i] = if (gravityReady) gravity[i] + alpha * (v[i] - gravity[i]) else v[i]
        gravityReady = true
        val n = norm(gravity)
        if (n < 5) return
        val unit = DoubleArray(3) { gravity[it] / n }
        val settledNorm = sqrt(settled.sumOf { it * it })
        if (settledNorm < 0.5) { for (i in 0..2) settled[i] = unit[i]; return }
        val cos = (0..2).sumOf { unit[it] * settled[it] } / settledNorm
        // Tilted more than 20° from where it sat: the phone is being handled, not riding in a holder.
        if (acos(cos.coerceIn(-1.0, 1.0)) > Math.toRadians(20.0)) unsteadyUntil = now + 5_000
        for (i in 0..2) settled[i] = settled[i] * 0.995 + unit[i] * 0.005
    }

    private fun onGyro(w: FloatArray, now: Long) {
        if (!gravityReady) return
        val n = norm(gravity)
        if (n < 5) return
        // Rotation about the vertical: the gyro's rates projected on the gravity direction.
        yawSum += (w[0] * gravity[0] + w[1] * gravity[1] + w[2] * gravity[2]) / n
        yawCount++
        if (windowStart == 0L) windowStart = now
        if (now - windowStart >= 200) {
            onYaw?.invoke(now, yawSum / yawCount, now >= unsteadyUntil)
            yawSum = 0.0; yawCount = 0; windowStart = now
        }
    }

    private fun onPressure(hpa: Double, now: Long) {
        val s = pressureSmooth?.let { it + 0.15 * (hpa - it) } ?: hpa
        pressureSmooth = s
        if (now - lastAltitudeMs < 1_000) return
        lastAltitudeMs = now
        onAltitude?.invoke(now, SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, s.toFloat()).toDouble())
    }

    fun start(onYaw: (Long, Double, Boolean) -> Unit, onAltitude: (Long, Double) -> Unit) {
        val m = manager ?: return
        if (running) return
        this.onYaw = onYaw; this.onAltitude = onAltitude
        gravityReady = false; settled.fill(0.0); pressureSmooth = null; yawSum = 0.0; yawCount = 0; windowStart = 0
        val t = HandlerThread("phone-motion").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        runCatching {
            gravitySensor?.let { m.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME, h) }
            gyro?.let { m.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME, h) }
            pressure?.let { m.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL, h) }
            running = true
            DiagnosticLog.i("Motion", "Phone sensors on: gyro=${gyro != null} barometer=${pressure != null}")
        }.onFailure { DiagnosticLog.w("Motion", "Phone sensors unavailable: ${it.message}") }
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { manager?.unregisterListener(listener) }
        thread?.quitSafely(); thread = null
        onYaw = null; onAltitude = null
    }

    private fun norm(v: FloatArray) = sqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble())
}
