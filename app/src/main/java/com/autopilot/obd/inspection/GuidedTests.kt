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

    /**
     * The front sensor should swing and the rear one should stay steady, because a good catalyst evens the mixture out.
     * Both are read in turn at the same pace, so counting their changes is a fair comparison even on a slow adapter.
     * [front] is empty on cars with a wide-band front sensor, which does not swing.
     */
    fun sensors(front: List<Point>, rear: List<Point>): List<Check> {
        val out = mutableListOf<Check>()
        val frontFlips = flips(front)
        val frontSwing = swing(front)
        val frontOk = front.size >= MIN_POINTS && frontSwing >= 0.3 && frontFlips >= 6
        out += when {
            front.isEmpty() -> CarChecks.make(CarChecks.FRONT_O2, CheckStatus.NOT_AVAILABLE, "This car has no swinging (narrow-band) front sensor to test this way.")
            front.size < MIN_POINTS -> CarChecks.make(CarChecks.FRONT_O2, CheckStatus.NOT_CHECKED, TOO_SLOW)
            frontSwing < 0.3 -> CarChecks.make(CarChecks.FRONT_O2, CheckStatus.WATCH, "It moved only %.2f V at a steady 2,500 rpm.".format(frontSwing),
                "It should swing between lean and rich. The sensor may be worn, or the mixture may be wrong.")
            frontFlips < 6 -> CarChecks.make(CarChecks.FRONT_O2, CheckStatus.WATCH, "It changed only $frontFlips times in 25 seconds.", "A slow sensor raises fuel use. Have it tested.")
            else -> CarChecks.make(CarChecks.FRONT_O2, CheckStatus.GOOD, "Swings %.2f V and reacts quickly.".format(frontSwing))
        }

        fun cat(s: CheckStatus, t: String, a: String = "") = CarChecks.make(CarChecks.CATALYST, s, t, a)
        val rearSwing = swing(rear)
        val rearFlips = flips(rear)
        val copies = "A worn catalyst is expensive to replace. Have a workshop confirm it, and check for misfires or oil burning, which destroy catalysts."
        out += when {
            rear.isEmpty() -> cat(CheckStatus.NOT_AVAILABLE, "This car does not report a rear oxygen sensor.")
            rear.size < MIN_POINTS -> cat(CheckStatus.NOT_CHECKED, TOO_SLOW)
            rear.map { it.v }.average() < 0.1 -> cat(CheckStatus.WATCH, "The rear sensor stayed near 0 V, so the catalyst could not be judged.", "Can be a failed sensor, its wiring or an exhaust leak. Have it checked.")
            front.isEmpty() -> if (rearFlips >= 8) cat(CheckStatus.WATCH, "The rear sensor changed $rearFlips times at steady speed. It should stay steady.", copies)
                else cat(CheckStatus.NOT_AVAILABLE, "The rear sensor was steady, but with this type of front sensor that does not prove the catalyst is good.")
            !frontOk -> cat(CheckStatus.NOT_CHECKED, "The front sensor did not swing properly, so the rear one proves nothing.")
            rearFlips >= frontFlips * 0.5 && rearSwing > 0.4 -> cat(CheckStatus.PROBLEM, "The rear sensor copies the front one ($rearFlips changes against $frontFlips).", copies)
            // One slow drift from lean to rich is normal, so the size of the movement alone is not held against it.
            rearFlips >= max(3.0, frontFlips * 0.2) -> cat(CheckStatus.WATCH, "The rear sensor moved more than expected (%.2f V, $rearFlips changes against $frontFlips).".format(rearSwing), "The catalyst may be ageing. Repeat after a 15-minute drive. $copies")
            else -> cat(CheckStatus.GOOD, "The rear sensor changed $rearFlips times while the front one changed $frontFlips times.")
        }
        return out
    }

    /** [pedalSensor] is false when only the throttle plate could be read; on many cars that does not move with the engine off. */
    fun pedal(p: List<Point>, pedalSensor: Boolean): Check {
        fun r(s: CheckStatus, t: String, a: String = "") = CarChecks.make(CarChecks.PEDAL, s, t, a)
        val range = if (p.isEmpty()) 0.0 else p.maxOf { it.v } - p.minOf { it.v }
        val steps = p.zipWithNext { a, b -> b.v - a.v }
        val moving = steps.map { abs(it) }.filter { it > 1 }.sorted()
        val jumps = steps.zipWithNext().count { (a, b) -> abs(a) > 15 && abs(b) > 15 && a * b < 0 }
        return when {
            !pedalSensor && range < 5 -> r(CheckStatus.NOT_AVAILABLE, "This car's throttle does not move with the engine off, so it cannot be tested this way.")
            p.size < MIN_POINTS -> r(CheckStatus.NOT_CHECKED, TOO_SLOW)
            range < 40 -> r(CheckStatus.NOT_CHECKED, "It moved only ${range.roundToInt()}%. Press it all the way down and repeat.")
            moving.isNotEmpty() && moving[moving.size / 2] > 10 -> r(CheckStatus.NOT_CHECKED, "Pressed too quickly to judge. Repeat it slowly.")
            jumps >= 2 -> r(CheckStatus.PROBLEM, "The signal jumped $jumps times during a slow press.", "A worn sensor makes the car hesitate or lose power. Have it tested.")
            jumps == 1 -> r(CheckStatus.WATCH, "One jump was seen during a slow press.", "Repeat the test. If it comes back, have the sensor tested.")
            else -> r(CheckStatus.GOOD, "Smooth over ${range.roundToInt()}% of its travel.")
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
