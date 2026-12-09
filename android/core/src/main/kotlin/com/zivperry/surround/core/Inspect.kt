package com.zivperry.surround.core

class SensorSummary(
    val name: String,
    val events: Int,
    val rateHz: Double,
    val largestGapMs: Double,
    val firstNs: Long,
    val lastNs: Long,
)

/**
 * Share of the recording's power below and above the privacy filter's transition band,
 * in dB relative to the total.
 */
class BandLevels(val belowDb: Double, val aboveDb: Double, val rmsDbfs: Double) {
    companion object {
        const val BELOW_HZ = 5500.0
        const val ABOVE_HZ = 6500.0
    }
}

/**
 * What `inspect` found in a recording.
 *
 * @param tracker the integrity measures, computed again from the stored samples.
 * @param range the range analysis, computed again from the stored samples; null for a signal
 * that gives no echo profile.
 * @param agreement that analysis against the one the phone stored; null if the phone stored none.
 * @param problems disagreements between the files and the metadata; empty for a sound recording.
 */
class Inspection(
    val rx: WavInfo,
    val tx: WavInfo?,
    val tracker: IntegrityTracker,
    val sensors: List<SensorSummary>,
    val clock: FrameClock,
    val bands: BandLevels,
    val range: RangeAnalyser?,
    val agreement: Agreement?,
    val problems: List<String>,
)

object Inspector {
    fun inspect(recording: Recording): Inspection {
        val meta = recording.meta
        val stored = meta.integrity
        val problems = ArrayList<String>()
        val spec = meta.signal

        val rxData = recording.rx()
        val rx = rxData.info
        if (!rx.complete) problems.add("rx.wav was never closed; its length comes from the file size")
        if (rx.frames != stored.framesRecorded) {
            problems.add("rx.wav holds ${rx.frames} frames but the metadata says ${stored.framesRecorded}")
        }
        if (rx.sampleRate != meta.sampleRate) {
            problems.add("rx.wav is at ${rx.sampleRate} Hz but the metadata says ${meta.sampleRate} Hz")
        }

        val tx = if (recording.txFile.isFile) Wav.info(recording.txFile) else null
        if (tx == null) {
            problems.add("tx.wav is missing")
        } else if (tx.frames != spec.periodSamples.toLong()) {
            problems.add("tx.wav holds ${tx.frames} frames but the period is ${spec.periodSamples}")
        }

        val x = rxData.channel(0)
        val tracker = IntegrityTracker(spec, rx.sampleRate, keepHistory = true)
        val n = spec.periodSamples
        val range = RangeAnalyser.forTracker(tracker, stored.warmupFrames / n)
        val block = FloatArray(n)
        var offset = 0
        while (offset + n <= x.size) {
            System.arraycopy(x, offset, block, 0, n)
            tracker.push(block)?.let { range?.push(tracker.blocks, tracker.gainDb, it) }
            offset += n
        }
        val phonePings = recording.pings()
        val agreement = if (range != null && phonePings != null) {
            Ranging.compare(phonePings, range.pings, recording.profile(), range.meanLevelDb())
        } else {
            null
        }
        if (range != null && meta.schema >= 2 && phonePings == null) problems.add("${RecordingFiles.PINGS} is missing")
        // After the privacy filter the stored samples are no longer the ones the phone analysed.
        if (agreement != null && !meta.privacyFilter && !agreement.withinTolerance) {
            problems.add(
                String.format(
                    java.util.Locale.ROOT,
                    "the phone's range analysis differs from the one computed here: %.4f mm, %.4f dB, %d detections, %d pings unmatched",
                    agreement.distanceM * 1000, maxOf(agreement.levelDb, agreement.noiseDb), agreement.detectionDiffers, agreement.unmatched,
                ),
            )
        }
        if (tracker.shifts != stored.shifts) {
            problems.add("the stored samples show ${tracker.shifts} direct-path shifts but the phone counted ${stored.shifts}")
        }
        // The phone saw the samples before the privacy filter, so the levels may differ slightly.
        if (tracker.profiler != null && Math.abs(tracker.gainDb - stored.directGainDb) > 0.5) {
            problems.add(
                String.format(
                    java.util.Locale.ROOT, "the direct path is at %.2f dB in the stored samples but the phone saw %.2f dB",
                    tracker.gainDb, stored.directGainDb,
                ),
            )
        }

        val events = recording.motion()
        if (!recording.motionFile.isFile) problems.add("motion.csv is missing")
        val sensors = events.groupBy { it.sensor }.map { (name, list) ->
            var gap = 0L
            for (i in 1 until list.size) gap = maxOf(gap, list[i].tNs - list[i - 1].tNs)
            val span = list.last().tNs - list.first().tNs
            SensorSummary(
                name, list.size, if (span > 0) (list.size - 1) * 1e9 / span else Double.NaN, gap / 1e6,
                list.first().tNs, list.last().tNs,
            )
        }
        if (recording.motionFile.isFile && sensors.isEmpty()) problems.add("motion.csv holds no sensor events")

        val clock = FrameClock(meta.captureTiming)
        if (!clock.valid) problems.add("the metadata holds no usable audio timestamps")

        return Inspection(rx, tx, tracker, sensors, clock, bandLevels(x, rx.sampleRate), range, agreement, problems)
    }

    /** Averaged power spectrum over the whole signal, summed below and above the filter's transition band. */
    fun bandLevels(x: FloatArray, sampleRate: Int): BandLevels {
        val n = 4096
        if (x.size < n) return BandLevels(Double.NaN, Double.NaN, Double.NaN)
        val window = DoubleArray(n) { 0.5 - 0.5 * StrictMath.cos(2 * Math.PI * it / n) }
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        val segments = (x.size - n) / (n / 2) + 1
        val step = maxOf(1, segments / 2000)
        var below = 0.0
        var above = 0.0
        var total = 0.0
        var s = 0
        while (s < segments) {
            val start = s * (n / 2)
            for (i in 0 until n) {
                re[i] = x[start + i] * window[i]
                im[i] = 0.0
            }
            Fft.transform(re, im)
            for (k in 1 until n / 2) {
                val p = re[k] * re[k] + im[k] * im[k]
                val f = k.toDouble() * sampleRate / n
                total += p
                if (f < BandLevels.BELOW_HZ) below += p else if (f >= BandLevels.ABOVE_HZ) above += p
            }
            s += step
        }
        var sum = 0.0
        for (v in x) sum += v.toDouble() * v
        return BandLevels(
            10 * StrictMath.log10(below / total + 1e-30),
            10 * StrictMath.log10(above / total + 1e-30),
            10 * StrictMath.log10(sum / x.size + 1e-30),
        )
    }
}

/**
 * @param offsetMs accelerometer time minus microphone time of the same mechanical event. Zero
 * means that audio frames and motion samples sit on one clock.
 * @param audioContrastDb how far the event stands above the rest of the recording; a low value
 * means that no clear event was found.
 */
class TapResult(
    val audioFrame: Long,
    val audioNs: Double,
    val motionNs: Long,
    val offsetMs: Double,
    val sensorIntervalMs: Double,
    val audioContrastDb: Double,
    val motionContrastDb: Double,
)

/**
 * Finds one mechanical event, a tap on the phone or a pulse of its vibration motor, in both the
 * microphone signal and the accelerometer, and compares the two times. This is the check that
 * audio and motion share a clock.
 */
object TapSync {
    private const val SKIP_S = 0.5
    private const val FRACTION = 0.2
    private const val BEFORE_NS = 250_000_000L
    private const val AFTER_NS = 750_000_000L

    /**
     * @param aroundNs boot-time clock at which the event was commanded, if it was: the search then
     * covers only a quarter of a second before it to three quarters after it.
     */
    fun find(recording: Recording, aroundNs: Long? = null): TapResult {
        val meta = recording.meta
        val data = recording.rx()
        val sr = data.info.sampleRate
        val x = data.channel(0).copyOf()
        val spec = meta.signal
        if (spec.kind != SignalKind.SILENCE) removePeriodic(x, spec.periodSamples, meta.integrity.warmupFrames)

        val clock = FrameClock(meta.captureTiming)
        require(clock.valid) { "the recording holds no usable audio timestamps" }

        // Mean square per 2 ms of audio.
        val w = sr / 500
        val env = DoubleArray(x.size / w) { i ->
            var e = 0.0
            for (j in i * w until (i + 1) * w) e += x[j].toDouble() * x[j]
            e / w
        }
        val skip = (SKIP_S * sr / w).toInt()
        require(env.size > 2 * skip + 10) { "the recording is too short for a clock check" }
        var audioFrom = skip
        var audioTo = env.size - skip / 5
        if (aroundNs != null) {
            audioFrom = maxOf(audioFrom, (clock.frameAt((aroundNs - BEFORE_NS).toDouble()) / w).toInt())
            audioTo = minOf(audioTo, (clock.frameAt((aroundNs + AFTER_NS).toDouble()) / w).toInt())
            require(audioTo - audioFrom > 20) { "the commanded event lies outside the recording" }
        }
        val a = onset(env, audioFrom, audioTo, maxGap = 5)
        val audioFrame = a.index.toLong() * w
        val audioNs = clock.nanosAt(audioFrame.toDouble())

        val acc = recording.motion().filter { it.sensor == "accelerometer" && it.values.size >= 3 }
        var from = clock.nanosAt(SKIP_S * sr)
        var to = clock.nanosAt(x.size.toDouble())
        if (aroundNs != null) {
            from = maxOf(from, (aroundNs - BEFORE_NS).toDouble())
            to = minOf(to, (aroundNs + AFTER_NS).toDouble())
        }
        val inside = acc.filter { it.tNs >= from && it.tNs <= to }
        require(inside.size > 20) { "the recording holds too few accelerometer samples for a clock check" }
        val jerk = DoubleArray(inside.size) { i ->
            if (i == 0) {
                0.0
            } else {
                val p = inside[i - 1].values
                val q = inside[i].values
                val dx = q[0] - p[0]
                val dy = q[1] - p[1]
                val dz = q[2] - p[2]
                dx * dx + dy * dy + dz * dz
            }
        }
        val m = onset(jerk, 1, jerk.size, maxGap = 3)
        val motionNs = inside[m.index].tNs
        val interval = (inside.last().tNs - inside.first().tNs) / 1e6 / (inside.size - 1)
        return TapResult(audioFrame, audioNs, motionNs, (motionNs - audioNs) / 1e6, interval, a.contrastDb, m.contrastDb)
    }

    private class Onset(val index: Int, val contrastDb: Double)

    /**
     * The start of the strongest event in [series]: walking back from the maximum, the earliest
     * point still above a fraction of it, allowing dips of up to [maxGap] samples.
     */
    private fun onset(series: DoubleArray, from: Int, to: Int, maxGap: Int): Onset {
        var m = from
        for (i in from until to) if (series[i] > series[m]) m = i
        val sorted = series.copyOfRange(from, to)
        sorted.sort()
        val median = sorted[sorted.size / 2]
        val threshold = median + FRACTION * (series[m] - median)
        var first = m
        var gap = 0
        var i = m
        while (i >= from) {
            if (series[i] > threshold) {
                first = i
                gap = 0
            } else if (++gap > maxGap) {
                break
            }
            i--
        }
        return Onset(first, 10 * StrictMath.log10((series[m] + 1e-30) / (median + 1e-30)))
    }

    /** Subtracts the average ping period, which leaves what is not the sonar signal and its echoes. */
    private fun removePeriodic(x: FloatArray, period: Int, warmupFrames: Int) {
        val first = (warmupFrames + period - 1) / period
        val count = x.size / period - first
        if (count < 4) return
        val mean = DoubleArray(period)
        for (p in first until first + count) for (i in 0 until period) mean[i] += x[p * period + i]
        for (i in 0 until period) mean[i] /= count
        for (i in x.indices) x[i] -= mean[i % period].toFloat()
    }
}
