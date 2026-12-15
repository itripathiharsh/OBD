package com.autopilot.obd.obd.services

/**
 * What the connected adapter is good enough for, worked out from what it has actually done in this session.
 *
 * The inputs cost nothing extra on the link: the firmware banner and the setup commands it accepted when
 * connecting, the speed and failure rate of ordinary polling, and the adapter check if the user ran it.
 *
 * Why each feature needs what it needs:
 *  - Harsh braking and starting are worked out from speed changes over about one second, so speed must be read
 *    at least every 2.5 s ([DrivingCoach] skips the check otherwise).
 *  - Maker codes are read by addressing one control unit with a header (AT SH). An adapter that refused header
 *    commands at connect cannot do it at all; a confirmed clone often drops the long multi-part replies.
 *  - Smooth live graphs and recordings need several readings a second; slower adapters still work but
 *    the lines are coarse.
 *  - Gear changes last about a second. Catching one, and its rpm before and after, needs speed and rpm read
 *    at least every 1.5 s; seeing the engine between gears (rev-matching) needs about every 0.7 s.
 *  - On-board monitor results (Mode 06) come back as long multi-part replies, the thing clones fumble most.
 */
object AdapterCapability {
    enum class Tier(val label: String) { HIGH("High-end"), STANDARD("Standard"), BASIC("Basic"), UNKNOWN("Checking") }

    enum class Feature(val title: String) {
        DRIVING_EVENTS("Harsh braking and starts"),
        MAKER_CODES("Maker codes"),
        SMOOTH_LIVE("Smooth live graphs and recordings"),
        MONITOR_TESTS("Monitor test results (Mode 06)"),
        GEAR_SHIFTS("Gear change timing"),
    }

    enum class Level { ON, LIMITED, OFF }

    data class FeatureState(val feature: Feature, val level: Level, val why: String)

    data class Input(
        val firmware: String?,
        val initWarnings: List<String>,
        /** Successful and failed polls so far in this session. */
        val polls: Long,
        val failedPolls: Long,
        /** Average time per request on the link, ms. */
        val averageLatencyMs: Long?,
        /** Typical gap between two speed readings, ms. Null if speed is not being read. */
        val speedGapMs: Long?,
        val benchmark: AdapterBenchmark.Result? = null,
    )

    data class Report(val tier: Tier, val summary: String, val features: List<FeatureState>) {
        fun state(f: Feature): FeatureState = features.first { it.feature == f }
        fun allows(f: Feature): Boolean = state(f).level != Level.OFF
    }

    /** Polls needed before speed and failure rate say anything. */
    const val MIN_POLLS = 30

    fun assess(i: Input): Report {
        val version = AdapterBenchmark.parseVersion(i.firmware)
        val stn = i.benchmark?.stnChip != null || (i.firmware?.contains("STN", true) == true) || (i.firmware?.contains("OBDLink", true) == true)
        val fakeVersion = version == 1.5
        val clone = when {
            stn -> false
            i.benchmark?.clone != null -> i.benchmark.clone
            fakeVersion -> true
            else -> null
        }
        val headersRefused = i.initWarnings.any { it.contains("ATH0") || it.contains("headers", true) }
        val enough = i.polls >= MIN_POLLS
        val failRate = if (i.polls + i.failedPolls > 0) i.failedPolls.toDouble() / (i.polls + i.failedPolls) else 0.0
        val latency = i.benchmark?.averageMs ?: i.averageLatencyMs?.takeIf { it > 0 }

        val tier = when {
            !enough && i.benchmark == null -> if (stn) Tier.HIGH else Tier.UNKNOWN
            stn && failRate < 0.1 -> Tier.HIGH
            latency != null && latency <= 80 && failRate < 0.05 && clone != true && !headersRefused -> Tier.HIGH
            latency != null && latency <= 250 && failRate < 0.15 -> Tier.STANDARD
            else -> Tier.BASIC
        }

        val features = buildList {
            val gap = i.speedGapMs
            add(
                when {
                    gap == null -> FeatureState(Feature.DRIVING_EVENTS, Level.OFF, "The car is not reporting road speed.")
                    !enough -> FeatureState(Feature.DRIVING_EVENTS, Level.ON, "Checking how often speed is read.")
                    gap <= 1_200 -> FeatureState(Feature.DRIVING_EVENTS, Level.ON, "Speed is read about every ${roundGap(gap)}.")
                    gap <= 2_500 -> FeatureState(Feature.DRIVING_EVENTS, Level.LIMITED, "Speed is read only every ${roundGap(gap)}, so short hard stops can be missed.")
                    else -> FeatureState(Feature.DRIVING_EVENTS, Level.OFF, "Speed is read only every ${roundGap(gap)}; that is too slow to tell a hard stop from a normal one, so none are counted.")
                },
            )
            add(
                when {
                    headersRefused -> FeatureState(Feature.MAKER_CODES, Level.OFF, "This adapter refused the header commands needed to talk to one control unit.")
                    clone == true -> FeatureState(Feature.MAKER_CODES, Level.LIMITED, "Clone adapter: it may drop long replies, so some maker codes can come back empty.")
                    else -> FeatureState(Feature.MAKER_CODES, Level.ON, if (stn) "Genuine STN chip." else "Header commands accepted.")
                },
            )
            add(
                when {
                    latency == null || !enough && i.benchmark == null -> FeatureState(Feature.SMOOTH_LIVE, Level.ON, "Measuring speed of the adapter.")
                    latency <= 80 -> FeatureState(Feature.SMOOTH_LIVE, Level.ON, "About ${perSecond(latency)} readings a second.")
                    latency <= 250 -> FeatureState(Feature.SMOOTH_LIVE, Level.LIMITED, "About ${perSecond(latency)} readings a second, shared between all values, so graphs are coarse.")
                    else -> FeatureState(Feature.SMOOTH_LIVE, Level.LIMITED, "Slow adapter, about ${perSecond(latency)} readings a second. Pin only the values you need.")
                },
            )
            add(
                when {
                    gap == null -> FeatureState(Feature.GEAR_SHIFTS, Level.OFF, "The car is not reporting road speed, so gears cannot be worked out.")
                    !enough -> FeatureState(Feature.GEAR_SHIFTS, Level.ON, "Checking how often speed and rpm are read.")
                    gap <= 700 -> FeatureState(Feature.GEAR_SHIFTS, Level.ON, "Speed and rpm about every ${roundGap(gap)}: every change and rev-matching can be timed.")
                    gap <= 1_500 -> FeatureState(Feature.GEAR_SHIFTS, Level.LIMITED, "Speed is read every ${roundGap(gap)}: gear changes are timed, but rev-matching needs faster readings and is off.")
                    else -> FeatureState(Feature.GEAR_SHIFTS, Level.OFF, "Speed is read only every ${roundGap(gap)}, slower than a gear change, so changes are not judged. The current gear is still shown.")
                },
            )
            add(
                when {
                    failRate >= 0.15 && enough -> FeatureState(Feature.MONITOR_TESTS, Level.LIMITED, "${(failRate * 100).toInt()} % of requests fail on this link; long replies are likely to break.")
                    clone == true -> FeatureState(Feature.MONITOR_TESTS, Level.LIMITED, "Clone adapter: long multi-part replies may come back cut short.")
                    else -> FeatureState(Feature.MONITOR_TESTS, Level.ON, "No problems seen with long replies.")
                },
            )
        }

        val summary = when (tier) {
            Tier.HIGH -> "Fast, reliable adapter: every feature is available."
            Tier.STANDARD -> "Works well for codes and live data. Some extras are limited, listed below."
            Tier.BASIC -> "Slow or unreliable link. Codes and basic live data work; extras that need fast, clean replies are limited or off."
            Tier.UNKNOWN -> "Still measuring the adapter. This settles after about half a minute of live data."
        } + when (clone) {
            true -> if (fakeVersion) " It reports firmware v1.5, which Elm Electronics never made: a clone." else " The adapter check found a clone chip."
            else -> ""
        }
        return Report(tier, summary, features)
    }

    private fun roundGap(ms: Long) = if (ms < 1_000) "$ms ms" else "%.1f s".format(ms / 1000.0)
    private fun perSecond(latencyMs: Long) = (1000.0 / latencyMs.coerceAtLeast(1)).let { if (it >= 10) "%.0f".format(it) else "%.1f".format(it) }
}
