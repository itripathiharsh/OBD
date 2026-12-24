package com.autopilot.obd.inspection

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Short tests in which the person does one thing while the app measures. They work on any make that reports the sensors. */
enum class GuidedKind(val step: InspectionStep, val title: String, val intro: String) {
    PEDAL(InspectionStep.START, "Accelerator sensor",
        "Engine off, ignition on. Press the accelerator slowly all the way down and let it up again, about 5 seconds each way. Do it twice. Finds dead spots and jumps."),
    SENSORS(InspectionStep.IDLE, "Catalyst and oxygen sensors",
        "Warm engine, car parked, neutral or P, handbrake on, in open air. Hold about 2,500 rpm steadily for half a minute. A driver must sit in the car."),
    PETROL_TRIM(InspectionStep.IDLE, "Measure on petrol",
        "Switch to petrol and leave the warm engine idling for a minute."),
    GAS_TRIM(InspectionStep.IDLE, "Measure on gas",
        "Now switch to CNG or LPG and leave it idling for another minute."),
}

data class GuidedProgress(
    val inspectionId: Long = 0,
    val kind: GuidedKind? = null,
    val hint: String = "",
    /** 0..1 of the measuring time. */
    val done: Float = 0f,
) {
    val active: Boolean get() = kind != null
}

/** Judges what the guided tests recorded. Pure functions, so each rule can be tested. */
object GuidedTests {
    data class Point(val t: Long, val v: Double)

    const val SENSOR_SETTLE_MS = 8_000L
    const val SENSOR_MS = 25_000L
    const val TRIM_SETTLE_MS = 15_000L
    const val TRIM_MS = 45_000L
    const val PEDAL_MS = 20_000L
    val HOLD_RPM = 1_900.0..3_200.0

    private const val MIN_POINTS = 25

    /** Range without the most extreme readings, so one glitch does not count as a swing. */
    internal fun swing(p: List<Point>): Double {
        if (p.size < 5) return 0.0
        val s = p.map { it.v }.sorted()
        return s[((s.size - 1) * 0.95).toInt()] - s[((s.size - 1) * 0.05).toInt()]
    }

    /** Changes between clearly lean (under 0.35 V) and clearly rich (over 0.55 V). */
    internal fun flips(p: List<Point>): Int {
        var rich: Boolean? = null
        var n = 0
        for (x in p) {
            val now = if (x.v > 0.55) true else if (x.v < 0.35) false else continue
            if (rich != null && rich != now) n++
            rich = now
        }
        return n
    }

    /** What the catalyst test measured. Raw, so a report can be written in any language later. */
    data class SensorValues(
        val frontN: Int, val frontSwing: Double, val frontFlips: Int,
        val rearN: Int, val rearSwing: Double, val rearFlips: Int, val rearMean: Double,
    )

    enum class Front(val status: CheckStatus) {
        MISSING(CheckStatus.NOT_AVAILABLE), FEW(CheckStatus.NOT_CHECKED), WEAK(CheckStatus.WATCH), SLOW(CheckStatus.WATCH), GOOD(CheckStatus.GOOD)
    }

    enum class Catalyst(val status: CheckStatus) {
        MISSING(CheckStatus.NOT_AVAILABLE), FEW(CheckStatus.NOT_CHECKED), REAR_DEAD(CheckStatus.WATCH),
        /** With a wide-band front sensor there is nothing to compare with. */
        MOVES_ALONE(CheckStatus.WATCH), UNPROVEN(CheckStatus.NOT_AVAILABLE),
        FRONT_BAD(CheckStatus.NOT_CHECKED), COPIES(CheckStatus.PROBLEM), MOVES(CheckStatus.WATCH), GOOD(CheckStatus.GOOD)
    }

    fun values(front: List<Point>, rear: List<Point>) = SensorValues(
        front.size, swing(front), flips(front), rear.size, swing(rear), flips(rear), if (rear.isEmpty()) 0.0 else rear.map { it.v }.average(),
    )

    fun front(v: SensorValues): Front = when {
        v.frontN == 0 -> Front.MISSING
        v.frontN < MIN_POINTS -> Front.FEW
        v.frontSwing < 0.3 -> Front.WEAK
        v.frontFlips < 6 -> Front.SLOW
        else -> Front.GOOD
    }

    /**
     * The front sensor should swing and the rear one should stay steady, because a good catalyst evens the mixture out.
     * Both are read in turn at the same pace, so counting their changes is a fair comparison even on a slow adapter.
     * There is no front value on cars with a wide-band front sensor, which does not swing.
     */
    fun catalyst(v: SensorValues): Catalyst = when {
        v.rearN == 0 -> Catalyst.MISSING
        v.rearN < MIN_POINTS -> Catalyst.FEW
        v.rearMean < 0.1 -> Catalyst.REAR_DEAD
        v.frontN == 0 -> if (v.rearFlips >= 8) Catalyst.MOVES_ALONE else Catalyst.UNPROVEN
        front(v) != Front.GOOD -> Catalyst.FRONT_BAD
        v.rearFlips >= v.frontFlips * 0.5 && v.rearSwing > 0.4 -> Catalyst.COPIES
        // One slow drift from lean to rich is normal, so the size of the movement alone is not held against it.
        v.rearFlips >= max(3.0, v.frontFlips * 0.2) -> Catalyst.MOVES
        else -> Catalyst.GOOD
    }

    fun sensors(front: List<Point>, rear: List<Point>): List<Check> = sensors(values(front, rear))

    fun sensors(v: SensorValues): List<Check> {
        val f = front(v)
        fun o2(t: String, a: String = "") = CarChecks.make(CarChecks.FRONT_O2, f.status, t, a)
        val c = catalyst(v)
        fun cat(t: String, a: String = "") = CarChecks.make(CarChecks.CATALYST, c.status, t, a)
        val copies = "A worn catalyst is expensive to replace. Have a workshop confirm it, and check for misfires or oil burning, which destroy catalysts."
        return listOf(
            when (f) {
                Front.MISSING -> o2("This car has no swinging (narrow-band) front sensor to test this way.")
                Front.FEW -> o2(TOO_SLOW)
                Front.WEAK -> o2("It moved only %.2f V at a steady 2,500 rpm.".format(v.frontSwing), "It should swing between lean and rich. The sensor may be worn, or the mixture may be wrong.")
                Front.SLOW -> o2("It changed only ${v.frontFlips} times in 25 seconds.", "A slow sensor raises fuel use. Have it tested.")
                Front.GOOD -> o2("Swings %.2f V and reacts quickly.".format(v.frontSwing))
            },
            when (c) {
                Catalyst.MISSING -> cat("This car does not report a rear oxygen sensor.")
                Catalyst.FEW -> cat(TOO_SLOW)
                Catalyst.REAR_DEAD -> cat("The rear sensor stayed near 0 V, so the catalyst could not be judged.", "Can be a failed sensor, its wiring or an exhaust leak. Have it checked.")
                Catalyst.MOVES_ALONE -> cat("The rear sensor changed ${v.rearFlips} times at steady speed. It should stay steady.", copies)
                Catalyst.UNPROVEN -> cat("The rear sensor was steady, but with this type of front sensor that does not prove the catalyst is good.")
                Catalyst.FRONT_BAD -> cat("The front sensor did not swing properly, so the rear one proves nothing.")
                Catalyst.COPIES -> cat("The rear sensor copies the front one (${v.rearFlips} changes against ${v.frontFlips}).", copies)
                Catalyst.MOVES -> cat("The rear sensor moved more than expected (%.2f V, ${v.rearFlips} changes against ${v.frontFlips}).".format(v.rearSwing), "The catalyst may be ageing. Repeat after a 15-minute drive. $copies")
                Catalyst.GOOD -> cat("The rear sensor changed ${v.rearFlips} times while the front one changed ${v.frontFlips} times.")
            },
        )
    }

    /** What the pedal test measured. [ownSensor] is false when only the throttle plate could be read; on many cars that does not move with the engine off. */
    data class PedalValues(val ownSensor: Boolean, val points: Int, val range: Double, val step: Double, val jumps: Int)

    enum class Pedal(val status: CheckStatus) {
        STILL(CheckStatus.NOT_AVAILABLE), FEW(CheckStatus.NOT_CHECKED), NOT_PRESSED(CheckStatus.NOT_CHECKED), TOO_QUICK(CheckStatus.NOT_CHECKED),
        JUMPS(CheckStatus.PROBLEM), ONE_JUMP(CheckStatus.WATCH), SMOOTH(CheckStatus.GOOD)
    }

    fun values(p: List<Point>, pedalSensor: Boolean): PedalValues {
        val steps = p.zipWithNext { a, b -> b.v - a.v }
        val moving = steps.map { abs(it) }.filter { it > 1 }.sorted()
        return PedalValues(
            pedalSensor, p.size, if (p.isEmpty()) 0.0 else p.maxOf { it.v } - p.minOf { it.v }, if (moving.isEmpty()) 0.0 else moving[moving.size / 2],
            steps.zipWithNext().count { (a, b) -> abs(a) > 15 && abs(b) > 15 && a * b < 0 },
        )
    }

    fun pedal(v: PedalValues): Pedal = when {
        !v.ownSensor && v.range < 5 -> Pedal.STILL
        v.points < MIN_POINTS -> Pedal.FEW
        v.range < 40 -> Pedal.NOT_PRESSED
        v.step > 10 -> Pedal.TOO_QUICK
        v.jumps >= 2 -> Pedal.JUMPS
        v.jumps == 1 -> Pedal.ONE_JUMP
        else -> Pedal.SMOOTH
    }

    fun pedal(p: List<Point>, pedalSensor: Boolean): Check = pedalCheck(values(p, pedalSensor))

    fun pedalCheck(v: PedalValues): Check {
        val p = pedal(v)
        fun r(t: String, a: String = "") = CarChecks.make(CarChecks.PEDAL, p.status, t, a)
        return when (p) {
            Pedal.STILL -> r("This car's throttle does not move with the engine off, so it cannot be tested this way.")
            Pedal.FEW -> r(TOO_SLOW)
            Pedal.NOT_PRESSED -> r("It moved only ${v.range.roundToInt()}%. Press it all the way down and repeat.")
            Pedal.TOO_QUICK -> r("Pressed too quickly to judge. Repeat it slowly.")
            Pedal.JUMPS -> r("The signal jumped ${v.jumps} times during a slow press.", "A worn sensor makes the car hesitate or lose power. Have it tested.")
            Pedal.ONE_JUMP -> r("One jump was seen during a slow press.", "Repeat the test. If it comes back, have the sensor tested.")
            Pedal.SMOOTH -> r("Smooth over ${v.range.roundToInt()}% of its travel.")
        }
    }

    /** Fuel corrections at warm idle on each fuel. A large difference points to the gas kit, not to the engine. */
    fun gas(petrol: Double, gas: Double): Check {
        val text = "Correction %+.0f%% on petrol, %+.0f%% on gas.".format(petrol, gas)
        val apart = abs(gas - petrol)
        fun r(s: CheckStatus, a: String) = CarChecks.make(CarChecks.GAS, s, text, a)
        val kit = "The gas kit needs calibrating. Check its filter, reducer and injectors too."
        return when {
            apart > 20 || abs(gas) > 25 -> r(CheckStatus.PROBLEM, if (abs(petrol) > 10) "Both fuels are off. Repair the engine fault first, then calibrate the gas kit." else kit)
            apart > 10 || abs(gas) > 10 -> r(CheckStatus.WATCH, if (abs(petrol) > 10 && apart <= 10) "It is off on both fuels, so look at the engine first, not at the kit." else kit)
            else -> r(CheckStatus.GOOD, "")
        }
    }

    private const val TOO_SLOW = "Too few readings arrived. The adapter may be too slow for this test. Try again."
}
