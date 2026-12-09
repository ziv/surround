package com.zivperry.surround.core

import java.io.File

/**
 * Writes a synthetic recording folder: what the app would store if the phone heard exactly the
 * given echoes. The answer is known, so the offline tools can be checked without a phone, and
 * anyone without the recorded data can still try them.
 *
 * A simulated recording says so in its metadata: the device model is "simulation". It must never
 * be counted as a measurement.
 */
object Simulator {
    const val MODEL = "simulation"

    /** The range of a wall whose echo arrives a whole number of samples after the direct path, nearest to [distanceM]. */
    fun delayFor(distanceM: Double, sampleRate: Int): Int =
        Math.round(distanceM * 2 * sampleRate / Acoustics.SPEED_OF_SOUND).toInt()

    fun rangeOf(delaySamples: Int, sampleRate: Int): Double =
        delaySamples * Acoustics.SPEED_OF_SOUND / (2.0 * sampleRate)

    /**
     * @param dir the recording folder to create; its name becomes the recording's name.
     * @param experiment stored as given; its `walking` flag applies the privacy filter, as in the app.
     * @param echoes what the phone hears besides the direct path and its own ringing.
     * @param startedEpochMs the start time written into the metadata.
     */
    fun write(
        dir: File,
        experiment: ExperimentInfo,
        echoes: List<Arrival>,
        periods: Int,
        startedEpochMs: Long,
        seed: Long = 1,
        spec: SignalSpec = SignalSpec.PROTOTYPE,
        sampleRate: Int = 48_000,
    ): Recording {
        require(!dir.exists()) { "${dir.path} exists already" }
        require(periods > IntegrityTracker.WARMUP_PROFILES + 3) { "a recording needs more than the warm-up" }
        check(dir.mkdirs()) { "cannot create ${dir.path}" }
        val n = spec.periodSamples
        val synthetic = Synthetic(Signals.reference(spec, sampleRate), n, seed)
        val tracker = IntegrityTracker(spec, sampleRate)
        val analyser = RangeAnalyser.forTracker(tracker, IntegrityTracker.WARMUP_PROFILES)
        val filter = if (experiment.walking) PrivacyFilter(sampleRate) else null

        var frames = 0L
        WavWriter(File(dir, RecordingFiles.RX), sampleRate, 1, WavEncoding.FLOAT32).use { w ->
            val filtered = FloatArray(n)
            for (p in 0 until periods) {
                val block = synthetic.period(echoes)
                // As in the app: the analysis sees the samples before the privacy filter.
                tracker.push(block)?.let { analyser?.push(tracker.blocks, tracker.gainDb, it) }
                if (filter == null) w.write(block) else w.write(filtered, 0, filter.process(block, n, filtered))
            }
            if (filter != null) w.write(filtered, 0, filter.finish(filtered))
            frames = w.framesWritten
        }

        val period = Signals.render(spec, sampleRate)
        val stereo = FloatArray(2 * n) { if (it % 2 == 1) period[it / 2] else 0f }
        Wav.write(File(dir, RecordingFiles.TX), stereo, sampleRate, 2, WavEncoding.FLOAT32)

        // A phone at rest: frame f was captured f / sampleRate seconds after an arbitrary start.
        val t0 = 1_000_000_000_000L
        fun nanos(frame: Long) = t0 + frame * 1_000_000_000L / sampleRate
        val timing = (0..periods step IntegrityTracker.WARMUP_PROFILES).map { longArrayOf(it.toLong() * n, nanos(it.toLong() * n)) }
        File(dir, RecordingFiles.MOTION).bufferedWriter().use { w ->
            w.write(RecordingFiles.MOTION_HEADER + "\n")
            var t = t0
            while (t < nanos(frames)) {
                w.write("$t,accelerometer,0.0,0.0,9.81\n")
                w.write("$t,gyroscope,0.0,0.0,0.0\n")
                t += 10_000_000
            }
        }

        if (analyser != null) {
            RangeFiles.writePings(File(dir, RecordingFiles.PINGS), analyser.pings)
            RangeFiles.writeProfile(File(dir, RecordingFiles.PROFILE), analyser.binM, analyser.meanLevelDb())
        }
        val integrity = IntegrityRecord(
            framesRecorded = frames,
            framesExpected = periods.toLong() * n,
            periods = periods,
            profiles = tracker.profiles,
            shifts = tracker.shifts,
            driftMin = tracker.driftMin,
            driftMax = tracker.driftMax,
            directIndex = tracker.directIndex,
            directGainDb = tracker.gainDb,
            directGainMinDb = tracker.gainMinDb,
            directGainMaxDb = tracker.gainMaxDb,
            inputPeakDbfs = 20 * StrictMath.log10(tracker.inputPeak),
            clippedSamples = tracker.clippedSamples,
            overflowBlocks = 0,
            silentBlocks = tracker.silentBlocks,
            underruns = 0,
            readError = null,
            volumeStart = null,
            volumeMin = null,
            volumeMax = null,
            warmupFrames = IntegrityTracker.WARMUP_PROFILES * n,
            voidReasons = emptyList(),
            warnings = emptyList(),
        )
        val meta = RecordingMeta.build(
            id = dir.name,
            startedUtc = java.time.Instant.ofEpochMilli(startedEpochMs).toString(),
            durationS = frames.toDouble() / sampleRate,
            experiment = experiment,
            signal = spec,
            output = linkedMapOf("requested_sample_rate" to sampleRate, "granted_sample_rate" to sampleRate, "channel" to MODEL),
            input = linkedMapOf(
                "requested_source" to MODEL,
                "requested_sample_rate" to sampleRate,
                "granted_sample_rate" to sampleRate,
                "granted_encoding" to "float",
            ),
            device = linkedMapOf("maker" to "none", "model" to MODEL),
            integrity = integrity,
            captureTiming = timing,
            playbackTiming = emptyList(),
            events = emptyMap(),
            privacyFilter = filter,
            motion = emptyMap(),
            range = analyser?.summary(),
        )
        File(dir, RecordingFiles.META).writeText(Json.write(meta))
        return Recording(dir)
    }
}
