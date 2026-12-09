package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecordingFormatTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val sampleRate = 48_000
    private val spec = SignalSpec.PROTOTYPE
    private val chirp = Signals.reference(spec, sampleRate)

    // ---- JSON

    @Test
    fun jsonRoundTripKeepsLongsAndOrder() {
        val big = (1L shl 60) + 7
        val value = linkedMapOf(
            "z" to big,
            "a" to 1.5,
            "text" to "line\n\"quoted\" \\ tab\t",
            "none" to null,
            "flag" to true,
            "pairs" to listOf(longArrayOf(1, big), longArrayOf(2, big + 1)),
            "nested" to linkedMapOf("list" to listOf(1, 2, 3), "empty" to emptyList<Int>()),
        )
        for (pretty in listOf(true, false)) {
            val back = Json.parseObject(Json.write(value, pretty))
            assertEquals(listOf("z", "a", "text", "none", "flag", "pairs", "nested"), back.keys.toList())
            assertEquals(big, back["z"])
            assertEquals(1.5, back["a"])
            assertEquals("line\n\"quoted\" \\ tab\t", back["text"])
            assertNull(back["none"])
            assertEquals(true, back["flag"])
            assertEquals(listOf(listOf(1L, big), listOf(2L, big + 1)), back["pairs"])
            assertEquals(listOf(1L, 2L, 3L), back.obj("nested")["list"])
        }
    }

    @Test
    fun jsonWritesNotANumberAsNullAndRejectsBrokenText() {
        assertEquals("[null,1.0]", Json.write(listOf(Double.NaN, 1.0), pretty = false))
        assertThrows(IllegalArgumentException::class.java) { Json.parse("{\"a\": 1,}") }
        assertThrows(IllegalArgumentException::class.java) { Json.parse("[1, 2] x") }
    }

    // ---- WAV

    @Test
    fun floatWavRoundTripIsExact() {
        val file = temp.newFile("f.wav")
        val x = FloatArray(10_000) { (StrictMath.sin(it * 0.01) * 0.5).toFloat() }
        WavWriter(file, sampleRate, 1, WavEncoding.FLOAT32).use {
            it.write(x, 0, 3_000)
            it.write(x, 3_000, 7_000)
            assertEquals(10_000L, it.framesWritten)
        }
        val back = Wav.read(file)
        assertEquals(sampleRate, back.info.sampleRate)
        assertEquals(WavEncoding.FLOAT32, back.info.encoding)
        assertEquals(10_000L, back.info.frames)
        assertTrue(back.info.complete)
        assertTrue(x.contentEquals(back.samples))
        assertEquals(58L + 40_000L, file.length())
    }

    @Test
    fun pcm16WavKeepsSixteenBitSamplesAndSplitsChannels() {
        val file = temp.newFile("i.wav")
        val shorts = shortArrayOf(0, 1, -1, 32767, -32768, 12345, -12345, 7)
        val x = FloatArray(shorts.size) { shorts[it] / 32768f }
        Wav.write(file, x, 44_100, 2, WavEncoding.PCM16)
        val back = Wav.read(file)
        assertEquals(2, back.info.channels)
        assertEquals(4L, back.info.frames)
        assertTrue(x.contentEquals(back.samples))
        assertTrue(floatArrayOf(x[1], x[3], x[5], x[7]).contentEquals(back.channel(1)))
    }

    @Test
    fun unclosedWavIsReadFromItsLength() {
        val file = temp.newFile("open.wav")
        val writer = WavWriter(file, sampleRate, 1, WavEncoding.FLOAT32)
        writer.write(FloatArray(100_000) { 0.25f })
        // Simulate a crash: copy what reached the disk without closing the writer.
        val crashed = temp.newFile("crashed.wav")
        file.copyTo(crashed, overwrite = true)
        writer.close()
        val info = Wav.info(crashed)
        assertFalse(info.complete)
        assertTrue(info.frames in 1..100_000)
        assertEquals(0.25f, Wav.read(crashed).samples[0])
    }

    // ---- Privacy filter

    @Test
    fun privacyFilterRemovesSpeechBandAndKeepsSonarBand() {
        val f = PrivacyFilter(sampleRate)
        for (hz in 0..5500 step 25) {
            assertTrue("gain at $hz Hz is ${f.responseDb(hz.toDouble())} dB", f.responseDb(hz.toDouble()) < -78.0)
        }
        for (hz in 6500..23_950 step 50) {
            assertEquals("gain at $hz Hz", 0.0, f.responseDb(hz.toDouble()), 0.01)
        }
    }

    @Test
    fun privacyFilterOutputLinesUpWithItsInput() {
        val f = PrivacyFilter(sampleRate)
        val n = 4096
        val x = FloatArray(3 * n) {
            (0.4 * StrictMath.sin(2 * Math.PI * 12_000 * it / sampleRate) +
                0.4 * StrictMath.sin(2 * Math.PI * 800 * it / sampleRate)).toFloat()
        }
        val out = FloatArray(n)
        val y = ArrayList<Float>()
        for (b in 0 until 3) {
            val written = f.process(x.copyOfRange(b * n, (b + 1) * n), n, out)
            assertEquals(if (b == 0) n - f.delay else n, written)
            for (i in 0 until written) y.add(out[i])
        }
        // Past the start-up, the output is the 12 kHz tone alone, at the same sample positions.
        for (i in 0 until f.finish(out)) y.add(out[i])
        assertEquals(x.size, y.size)
        for (i in 2 * f.delay until y.size - 2 * f.delay) {
            val expected = 0.4 * StrictMath.sin(2 * Math.PI * 12_000 * i / sampleRate)
            assertEquals("sample $i", expected, y[i].toDouble(), 2e-4)
        }
    }

    // ---- Integrity tracker

    @Test
    fun trackerIsCleanOnAnUnbrokenStream() {
        val t = IntegrityTracker(spec, sampleRate)
        val s = Synthetic(chirp, spec.periodSamples, 3)
        repeat(40) { t.push(s.period(emptyList())) }
        assertEquals(40, t.blocks)
        assertEquals(38, t.profiles)
        assertEquals(0, t.shifts)
        assertTrue(t.clean)
        assertTrue(t.driftMax - t.driftMin < 0.05)
        assertEquals(20 * StrictMath.log10(Synthetic.DIRECT_GAIN), t.gainDb, 0.3)
    }

    @Test
    fun trackerCountsAShiftWhenSamplesAreLost() {
        val n = spec.periodSamples
        val s = Synthetic(chirp, n, 3)
        val stream = FloatArray(40 * n)
        for (p in 0 until 40) System.arraycopy(s.period(emptyList()), 0, stream, p * n, n)
        // Lose five samples in the middle, as a dropped buffer would.
        val cut = 20 * n + 100
        val broken = stream.copyOfRange(0, cut) + stream.copyOfRange(cut + 5, stream.size)
        val t = IntegrityTracker(spec, sampleRate, keepHistory = true)
        for (p in 0 until broken.size / n) t.push(broken.copyOfRange(p * n, (p + 1) * n))
        assertEquals(1, t.shifts)
        assertFalse(t.clean)
        // The first profile only finds the direct path; the one after the cut is the shift.
        assertEquals(listOf(3, 21), t.history.filter { it.resynced }.map { it.period })
    }

    @Test
    fun trackerWithoutMatchedFilterStillCountsSilencedBlocks() {
        val silence = SignalSpec(kind = SignalKind.SILENCE, periodSamples = 4096)
        val t = IntegrityTracker(silence, sampleRate)
        assertNull(t.push(FloatArray(4096) { 0.01f }))
        assertTrue(t.clean)
        t.push(FloatArray(4096))
        assertEquals(1L, t.silentBlocks)
        assertFalse(t.clean)
    }

    // ---- A whole recording folder

    private fun writeRecording(dir: File, walking: Boolean, tapFrame: Int, clockOffsetNs: Long): Recording {
        dir.mkdirs()
        val n = spec.periodSamples
        val periods = 60
        val s = Synthetic(chirp, n, 5)
        val rx = FloatArray(periods * n)
        for (p in 0 until periods) System.arraycopy(s.period(emptyList()), 0, rx, p * n, n)
        // A click of 3 ms, and low-frequency "speech" that the privacy filter must remove.
        for (i in 0 until 144) rx[tapFrame + i] += (0.3 * StrictMath.sin(i * 1.3)).toFloat()
        if (walking) for (i in rx.indices) rx[i] += (0.2 * StrictMath.sin(2 * Math.PI * 700 * i / sampleRate)).toFloat()

        val filter = if (walking) PrivacyFilter(sampleRate) else null
        var frames = 0L
        WavWriter(File(dir, RecordingFiles.RX), sampleRate, 1, WavEncoding.FLOAT32).use { w ->
            val out = FloatArray(n)
            for (p in 0 until periods) {
                val block = rx.copyOfRange(p * n, (p + 1) * n)
                if (filter == null) w.write(block) else w.write(out, 0, filter.process(block, n, out))
            }
            if (filter != null) w.write(out, 0, filter.finish(out))
            frames = w.framesWritten
        }
        val period = Signals.render(spec, sampleRate)
        val stereo = FloatArray(2 * n) { if (it % 2 == 1) period[it / 2] else 0f }
        Wav.write(File(dir, RecordingFiles.TX), stereo, sampleRate, 2, WavEncoding.FLOAT32)

        // Frame f of the stream was captured at t0 + f / 48000 s on the boot-time clock.
        val t0 = 5_000_000_000_000L
        fun nanos(frame: Long) = t0 + frame * 1_000_000_000L / sampleRate
        val timing = (0..periods step 12).map { longArrayOf(it.toLong() * n, nanos(it.toLong() * n)) }
        File(dir, RecordingFiles.MOTION).bufferedWriter().use { w ->
            w.write(RecordingFiles.MOTION_HEADER + "\n")
            val tapNs = nanos(tapFrame.toLong()) + clockOffsetNs
            var t = t0
            while (t < nanos(rx.size.toLong())) {
                val hit = if (t >= tapNs && t < tapNs + 20_000_000) 3.0 * StrictMath.sin((t - tapNs) / 1e6) else 0.0
                w.write("$t,accelerometer,${0.01 + hit},${9.81 - hit},0.02\n")
                w.write("$t,gyroscope,0.001,0.002,0.003\n")
                t += 2_500_000
            }
        }

        val tracker = IntegrityTracker(spec, sampleRate)
        for (p in 0 until periods) tracker.push(rx.copyOfRange(p * n, (p + 1) * n))
        val integrity = IntegrityRecord(
            framesRecorded = frames, framesExpected = rx.size.toLong(), periods = periods, profiles = tracker.profiles,
            shifts = tracker.shifts, driftMin = tracker.driftMin, driftMax = tracker.driftMax,
            directIndex = tracker.directIndex, directGainDb = tracker.gainDb, directGainMinDb = tracker.gainMinDb,
            directGainMaxDb = tracker.gainMaxDb, inputPeakDbfs = 20 * StrictMath.log10(tracker.inputPeak),
            clippedSamples = 0, overflowBlocks = 0, silentBlocks = 0, underruns = 0, readError = null,
            volumeStart = 10, volumeMin = 10, volumeMax = 10,
            warmupFrames = IntegrityTracker.WARMUP_PROFILES * n, voidReasons = emptyList(), warnings = emptyList(),
        )
        val meta = RecordingMeta.build(
            id = dir.name, startedUtc = "2026-12-09T10:00:00Z", durationS = rx.size.toDouble() / sampleRate,
            experiment = ExperimentInfo(id = "T1", trueDistanceM = 0.5, walking = walking, note = "synthetic"),
            signal = spec, output = mapOf("channel" to "right"),
            input = mapOf("granted_sample_rate" to sampleRate), device = mapOf("model" to "test"),
            integrity = integrity, captureTiming = timing, playbackTiming = emptyList(),
            events = emptyMap(), privacyFilter = filter, motion = emptyMap(), range = null,
        )
        // A recording as milestone M3 made them: schema 1, without the phone's own range analysis.
        val schema1 = LinkedHashMap(meta).apply {
            put("schema", 1)
            remove("range")
        }
        File(dir, RecordingFiles.META).writeText(Json.write(schema1))
        return Recording(dir)
    }

    @Test
    fun recordingFolderReadsBackAndPassesInspection() {
        val dir = File(temp.root, RecordingFiles.folderName(1_797_000_000_000L, "E1.2 wall/0.5"))
        assertTrue(dir.name, dir.name.matches(Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d-\\d\\d-\\d\\dZ_E1\\.2-wall-0\\.5")))
        val rec = writeRecording(dir, walking = false, tapFrame = 100_000, clockOffsetNs = 0)
        assertTrue(RecordingFiles.isRecording(dir))

        val meta = rec.meta
        assertEquals(1, meta.schema)
        assertEquals(spec, meta.signal)
        assertEquals(0.5, meta.experiment.trueDistanceM!!, 0.0)
        assertEquals(sampleRate, meta.sampleRate)
        assertFalse(meta.privacyFilter)
        assertEquals(6, meta.captureTiming.size)
        assertFalse(meta.integrity.isVoid)
        // Schema 1 holds no range analysis by the phone, and inspection does not ask for one.
        assertNull(meta.range)
        assertNull(rec.pings())
        assertNull(rec.profile())

        val report = Inspector.inspect(rec)
        assertEquals(emptyList<String>(), report.problems)
        assertEquals(0, report.tracker.shifts)
        assertEquals(58, report.tracker.history.size)
        assertEquals(48_000.0, report.clock.rateHz, 1e-6)
        assertEquals(400.0, report.sensors.first { it.name == "accelerometer" }.rateHz, 0.01)
        assertEquals(2, report.sensors.size)
    }

    @Test
    fun walkingRecordingHoldsNothingBelowTheFilter() {
        val plain = writeRecording(File(temp.root, "plain"), walking = false, tapFrame = 100_000, clockOffsetNs = 0)
        val walking = writeRecording(File(temp.root, "walking"), walking = true, tapFrame = 100_000, clockOffsetNs = 0)
        assertTrue(walking.meta.privacyFilter)

        val report = Inspector.inspect(walking)
        assertEquals(emptyList<String>(), report.problems)
        assertTrue("below the filter: ${report.bands.belowDb} dB", report.bands.belowDb < -70.0)
        assertEquals(0.0, report.bands.aboveDb, 0.01)
        // The filter does not move the direct path: same index as in the unfiltered recording.
        assertEquals(Inspector.inspect(plain).tracker.directIndex, report.tracker.directIndex)
        assertEquals(0, report.tracker.shifts)
        assertEquals(walking.meta.integrity.framesExpected, report.rx.frames)
        assertEquals(58, report.tracker.profiles)
    }

    @Test
    fun tapIsFoundOnBothClocks() {
        for (offsetMs in listOf(0L, 40L)) {
            val rec = writeRecording(
                File(temp.root, "tap$offsetMs"), walking = false, tapFrame = 120_000, clockOffsetNs = offsetMs * 1_000_000,
            )
            val tap = TapSync.find(rec)
            // The click is found within one 2 ms audio window and one 2.5 ms sensor interval.
            assertEquals(120_000.0, tap.audioFrame.toDouble(), 96.0)
            assertEquals(offsetMs.toDouble(), tap.offsetMs, 5.0)
            assertEquals(2.5, tap.sensorIntervalMs, 0.01)
            assertTrue(tap.audioContrastDb > 10)
        }
    }
}
