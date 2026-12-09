package com.zivperry.surround.core

/** What the matched filter saw in one ping period. */
class PeriodRecord(
    val period: Int,
    val directIndex: Int,
    val position: Double,
    val gainDb: Double,
    val resynced: Boolean,
)

/**
 * Watches a stream of ping periods for lost or inserted samples. The app runs it while it
 * records and the command-line tool runs it again over the stored file, so the two can be compared.
 *
 * The direct loudspeaker-to-microphone arrival must sit at the same place in every period. A jump
 * of more than two samples is a shift: audio was lost or inserted. Signals without a sharp
 * matched-filter peak (tone, silence) get no such check, only the input level.
 *
 * @param keepHistory keep one [PeriodRecord] per profile, for the per-period table of `inspect`.
 */
class IntegrityTracker(val spec: SignalSpec, val sampleRate: Int, private val keepHistory: Boolean = false) {
    val profiler: EchoProfiler? =
        if (usesMatchedFilter(spec)) {
            EchoProfiler(Signals.reference(spec, sampleRate), spec.periodSamples, sampleRate)
        } else {
            null
        }

    var blocks = 0
        private set
    var profiles = 0
        private set
    val shifts: Int get() = profiler?.resyncs ?: 0
    val directIndex: Int get() = profiler?.directIndex ?: -1

    /** Level of the direct path relative to what was sent, for the last profile. */
    var gainDb = Double.NaN
        private set
    var gainMinDb = Double.NaN
        private set
    var gainMaxDb = Double.NaN
        private set

    /** Position of the direct path relative to where it was after the warm-up, in samples. */
    var drift = 0.0
        private set
    var driftMin = 0.0
        private set
    var driftMax = 0.0
        private set

    /** Largest absolute input sample of the last block, and of the whole run. */
    var lastInputPeak = 0.0
        private set
    var inputPeak = 0.0
        private set
    var clippedSamples = 0L
        private set
    var silentBlocks = 0L
        private set

    val history = ArrayList<PeriodRecord>()

    private var reference = Double.NaN

    /** True when no sample was lost as far as this tracker can tell. */
    val clean: Boolean
        get() = shifts == 0 && silentBlocks == 0L && driftMax - driftMin < DRIFT_LIMIT_SAMPLES &&
            (profiler == null || profiles > 0)

    /** Takes one period of microphone samples and returns its echo profile, if it has one. */
    fun push(block: FloatArray): EchoProfile? {
        blocks++
        var peak = 0f
        var clipped = 0
        for (v in block) {
            val m = if (v < 0f) -v else v
            if (m > peak) peak = m
            if (m >= CLIP_LEVEL) clipped++
        }
        lastInputPeak = peak.toDouble()
        if (lastInputPeak > inputPeak) inputPeak = lastInputPeak
        clippedSamples += clipped
        if (peak == 0f) silentBlocks++

        val p = profiler ?: return null
        val profile = p.push(block) ?: return null
        profiles++
        gainDb = 20 * StrictMath.log10(p.directGain)
        if (profiles > WARMUP_PROFILES) {
            if (reference.isNaN()) {
                reference = p.peakPosition
                gainMinDb = gainDb
                gainMaxDb = gainDb
            }
            gainMinDb = minOf(gainMinDb, gainDb)
            gainMaxDb = maxOf(gainMaxDb, gainDb)
            drift = wrap(p.peakPosition - reference, spec.periodSamples)
            driftMin = minOf(driftMin, drift)
            driftMax = maxOf(driftMax, drift)
        }
        if (keepHistory) history.add(PeriodRecord(p.periods, p.directIndex, p.peakPosition, gainDb, profile.resynced))
        return profile
    }

    private fun wrap(delta: Double, period: Int): Double {
        var d = delta % period
        if (d > period / 2.0) d -= period
        if (d < -period / 2.0) d += period
        return d
    }

    companion object {
        /**
         * Profiles left out of the level and drift statistics: the loudspeaker amplifier takes a
         * moment to reach its level, and the first arrivals are up to 2 dB low and half a sample
         * off on the Galaxy S21. Shifts are counted from the first profile regardless.
         */
        const val WARMUP_PROFILES = 12

        /**
         * Leaves room for the half sample by which the direct path's fitted position moves when
         * something near the phone moves. A clock difference between playback and capture of one
         * part in a million would pass it within a minute.
         */
        const val DRIFT_LIMIT_SAMPLES = 1.5

        const val CLIP_LEVEL = 0.9999f

        fun usesMatchedFilter(spec: SignalSpec): Boolean =
            (spec.kind == SignalKind.CHIRP || spec.kind == SignalKind.SWEEP) && Fft.isPowerOfTwo(spec.periodSamples)
    }
}
