package com.zivperry.surround.recording

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import com.zivperry.surround.BuildConfig
import com.zivperry.surround.audio.AndroidAudioEngine
import com.zivperry.surround.audio.AudioGrant
import com.zivperry.surround.audio.AudioRequest
import com.zivperry.surround.audio.CaptureSource
import com.zivperry.surround.audio.EngineStats
import com.zivperry.surround.audio.OutputChannel
import com.zivperry.surround.audio.PlaybackMode
import com.zivperry.surround.core.ExperimentInfo
import com.zivperry.surround.core.IntegrityRecord
import com.zivperry.surround.core.IntegrityTracker
import com.zivperry.surround.core.Json
import com.zivperry.surround.core.PingRange
import com.zivperry.surround.core.PrivacyFilter
import com.zivperry.surround.core.RangeAnalyser
import com.zivperry.surround.core.RangeFiles
import com.zivperry.surround.core.RangeSummary
import com.zivperry.surround.core.RecordingFiles
import com.zivperry.surround.core.RecordingMeta
import com.zivperry.surround.core.SignalSpec
import com.zivperry.surround.core.Signals
import com.zivperry.surround.core.Wav
import com.zivperry.surround.core.WavEncoding
import com.zivperry.surround.core.WavWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val TAG = "Surround"
private const val TRACE_EVERY_BLOCKS = 12
private const val WATCHDOG_EXTRA_S = 3
private const val VIBRATION_MS = 60L

/**
 * One recording: the experiment's ground truth, the signal, and the audio path.
 *
 * @param seconds length of the recording; null records until stopped.
 * @param vibrateAtMs if set, the vibration motor gives one short pulse this long after the start.
 * The microphone and the accelerometer both register it, which is how the clock check works.
 */
data class RecordingRequest(
    val experiment: ExperimentInfo = ExperimentInfo(),
    val spec: SignalSpec = SignalSpec.PROTOTYPE,
    val sampleRate: Int = 48_000,
    val source: CaptureSource = CaptureSource.UNPROCESSED,
    val channel: OutputChannel = OutputChannel.RIGHT,
    val playback: PlaybackMode = PlaybackMode.STATIC_LOOP,
    val lowLatency: Boolean = false,
    val floatCapture: Boolean = true,
    val mediaVolumeIndex: Int? = 10,
    val seconds: Int? = 60,
    val vibrateAtMs: Int? = null,
)

data class RecorderState(
    val running: Boolean = false,
    val finished: Boolean = false,
    val error: String? = null,
    val id: String? = null,
    val elapsedS: Double = 0.0,
    val frames: Long = 0,
    val profiles: Int = 0,
    val shifts: Int = 0,
    val drift: Double = 0.0,
    val directGainDb: Double = Double.NaN,
    val inputPeakDbfs: Double = Double.NaN,
    val clippedSamples: Long = 0,
    val overflowBlocks: Long = 0,
    val silentBlocks: Long = 0,
    val motionEvents: Int = 0,
    val trueDistanceM: Double? = null,
    val rangeNowM: Double? = null,
    val rangePings: Int = 0,
    val rangeFound: Int = 0,
    val range: RangeSummary? = null,
    val voidReasons: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val path: String? = null,
)

/** A finished recording as the list shows it. */
class RecordingSummary(
    val id: String,
    val dir: File,
    val complete: Boolean,
    val void: Boolean,
    val durationS: Double,
    val bytes: Long,
    val note: String,
)

/**
 * Records one folder per run: the raw microphone samples, the samples that were played, the
 * motion sensors and the metadata. Nothing is processed before storage except the privacy filter
 * of walking and outdoor recordings.
 *
 * The recorder also runs the range analysis of the processing core on what it hears and stores
 * the result beside the samples. The command-line tool repeats that analysis on the computer,
 * which shows whether the phone and the computer compute the same.
 */
class RecorderSession(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = mutableState

    /** Where recordings live. The command-line tool pulls them from here over USB. */
    val root: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "recordings")

    private class Run(
        val request: RecordingRequest,
        val id: String,
        val dir: File,
        val startedEpochMs: Long,
        val engine: AndroidAudioEngine,
        val motion: MotionCapture,
        val tracker: IntegrityTracker,
        val filter: PrivacyFilter?,
        val analyser: RangeAnalyser?,
    ) {
        val ready = CountDownLatch(1)
        @Volatile var writer: WavWriter? = null
        @Volatile var grant: AudioGrant? = null
        @Volatile var writeError: String? = null
        @Volatile var framesHandled = 0L
        @Volatile var vibrateNs: Long? = null
        @Volatile var stopRequested = false
        @Volatile var lastPing: PingRange? = null
        @Volatile var pingsFound = 0
    }

    private var run: Run? = null

    fun hasMicrophonePermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // The permission is checked through hasMicrophonePermission, which lint does not follow.
    @SuppressLint("MissingPermission")
    fun start(request: RecordingRequest) {
        if (run != null) return
        if (!hasMicrophonePermission()) {
            mutableState.value = RecorderState(error = "the microphone permission is not granted")
            return
        }
        val spec = request.spec
        val startedMs = System.currentTimeMillis()
        val id = RecordingFiles.folderName(startedMs, request.experiment.id)
        val dir = File(root, id + RecordingFiles.PARTIAL_SUFFIX)
        var newRun: Run? = null
        var created = false
        try {
            val period = Signals.render(spec, request.sampleRate)
            val audio = AudioRequest(
                period = period,
                sampleRate = request.sampleRate,
                source = request.source,
                floatCapture = request.floatCapture,
                channel = request.channel,
                playback = request.playback,
                lowLatency = request.lowLatency,
                mediaVolumeIndex = request.mediaVolumeIndex,
            )
            created = dir.mkdirs()
            check(created) { "cannot create ${dir.path}" }
            Wav.write(File(dir, RecordingFiles.TX), audio.stereo(), request.sampleRate, 2, WavEncoding.FLOAT32)

            val tracker = IntegrityTracker(spec, request.sampleRate)
            val r = Run(
                request, id, dir, startedMs, AndroidAudioEngine(context), MotionCapture(context), tracker,
                if (request.experiment.walking) PrivacyFilter(request.sampleRate) else null,
                RangeAnalyser.forTracker(tracker, IntegrityTracker.WARMUP_PROFILES),
            )
            newRun = r
            mutableState.value = RecorderState(running = true, id = id, trueDistanceM = request.experiment.trueDistanceM)
            r.motion.start(File(dir, RecordingFiles.MOTION))

            val limitFrames = request.seconds?.let { it.toLong() * request.sampleRate }
            val filtered = FloatArray(spec.periodSamples)
            val grant = r.engine.start(audio) { block ->
                // The file's encoding follows the grant, which is known only once start has returned.
                r.ready.await(5, TimeUnit.SECONDS)
                // Blocks that arrive after the planned length are neither stored nor counted.
                if (r.stopRequested) return@start
                val frames = r.framesHandled + block.size
                r.framesHandled = frames
                // The analysis sees the samples as captured, before the privacy filter.
                r.tracker.push(block)?.let { profile ->
                    r.analyser?.push(r.tracker.blocks, r.tracker.gainDb, profile)?.let { ping ->
                        r.lastPing = ping
                        if (ping.distanceM != null) r.pingsFound++
                    }
                }
                try {
                    val w = r.writer ?: throw IllegalStateException("the file was not opened")
                    if (r.filter == null) w.write(block) else w.write(filtered, 0, r.filter.process(block, block.size, filtered))
                } catch (e: Exception) {
                    if (r.writeError == null) r.writeError = e.message ?: e.javaClass.simpleName
                }
                publish(r, frames)
                if (r.tracker.blocks == IntegrityTracker.WARMUP_PROFILES) r.engine.grant()?.let { r.grant = it }
                if (limitFrames != null && frames >= limitFrames) {
                    r.stopRequested = true
                    main.post { stop() }
                }
            }
            r.grant = grant
            val encoding = if (grant.captureEncoding == "float") WavEncoding.FLOAT32 else WavEncoding.PCM16
            r.writer = WavWriter(File(dir, RecordingFiles.RX), grant.captureSampleRate, 1, encoding)
            r.ready.countDown()
            run = r

            request.vibrateAtMs?.let { delay -> main.postDelayed({ vibrate(r) }, delay.toLong()) }
            // The recording normally ends from the audio itself. This ends it when no audio arrives.
            request.seconds?.let { main.postDelayed({ stop() }, (it + WATCHDOG_EXTRA_S) * 1000L) }
            Log.i(TAG, "rec start id=$id")
        } catch (e: Exception) {
            Log.e(TAG, "rec failed to start", e)
            newRun?.let {
                it.ready.countDown()
                runCatching { it.engine.stop() }
                runCatching { it.motion.stop() }
                runCatching { it.writer?.close() }
            }
            // Only the folder that this call created; nothing has been recorded into it yet.
            if (created) runCatching { dir.deleteRecursively() }
            run = null
            mutableState.value = RecorderState(error = e.message ?: e.javaClass.simpleName)
        }
    }

    fun stop() {
        val r = run ?: return
        run = null
        main.removeCallbacksAndMessages(null)
        val stats = r.engine.stop()
        val timing = r.engine.timing()
        runCatching {
            // The privacy filter still holds the last few milliseconds.
            r.filter?.let { filter -> FloatArray(filter.delay).let { tail -> r.writer?.write(tail, 0, filter.finish(tail)) } }
            r.writer?.close()
        }.onFailure { if (r.writeError == null) r.writeError = it.message }
        val motion = r.motion.stop()
        val framesRecorded = r.writer?.framesWritten ?: 0L
        val durationS = framesRecorded.toDouble() / r.request.sampleRate
        val integrity = integrity(r, stats, framesRecorded)
        val range = r.analyser?.summary()

        var finalDir = r.dir
        var error: String? = r.writeError?.let { "writing failed: $it" }
        try {
            r.analyser?.let {
                RangeFiles.writePings(File(r.dir, RecordingFiles.PINGS), it.pings)
                RangeFiles.writeProfile(File(r.dir, RecordingFiles.PROFILE), it.binM, it.meanLevelDb())
            }
            val meta = RecordingMeta.build(
                id = r.id,
                startedUtc = Instant.ofEpochMilli(r.startedEpochMs).toString(),
                durationS = durationS,
                experiment = r.request.experiment,
                signal = r.request.spec,
                output = output(r),
                input = input(r),
                device = device(),
                integrity = integrity,
                captureTiming = timing.capture,
                playbackTiming = timing.playback,
                events = buildMap { r.vibrateNs?.let { put("vibration_ns", it) } },
                privacyFilter = r.filter,
                motion = motion,
                range = range,
            )
            File(r.dir, RecordingFiles.META).writeText(Json.write(meta))
            // The folder loses its "partial" suffix only now that every file in it is complete.
            val target = File(root, r.id)
            if (r.dir.renameTo(target)) finalDir = target else error = error ?: "cannot rename the folder to ${target.name}"
        } catch (e: Exception) {
            Log.e(TAG, "rec failed to finish", e)
            error = error ?: (e.message ?: e.javaClass.simpleName)
        }

        mutableState.update {
            it.copy(
                running = false,
                finished = true,
                error = error,
                frames = framesRecorded,
                elapsedS = durationS,
                clippedSamples = stats.clippedSamples,
                overflowBlocks = stats.overflowBlocks,
                silentBlocks = stats.silentBlocks,
                motionEvents = r.motion.eventCount,
                rangeNowM = null,
                rangePings = range?.pings ?: 0,
                rangeFound = range?.found ?: 0,
                range = range,
                voidReasons = integrity.voidReasons,
                warnings = integrity.warnings,
                path = finalDir.path,
            )
        }
        Log.i(
            TAG,
            String.format(
                Locale.ROOT,
                "rec done id=%s void=%b reasons=%s warnings=%s seconds=%.1f frames=%d profiles=%d shifts=%d " +
                    "drift=[%.3f,%.3f] gainDb=%.2f peakDbfs=%.1f clipped=%d dropped=%d silenced=%d underruns=%d " +
                    "volume=%s..%s motionEvents=%d captureRate=%s range=%s found=%d/%d error=%s path=%s",
                r.id, integrity.isVoid, integrity.voidReasons, integrity.warnings, durationS, framesRecorded,
                integrity.profiles, integrity.shifts, integrity.driftMin, integrity.driftMax, integrity.directGainDb,
                integrity.inputPeakDbfs, integrity.clippedSamples, integrity.overflowBlocks, integrity.silentBlocks,
                integrity.underruns, integrity.volumeMin, integrity.volumeMax, r.motion.eventCount,
                stats.captureRateHz?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "unknown",
                range?.distanceM?.let { String.format(Locale.ROOT, "%.4f", it) } ?: "none", range?.found ?: 0, range?.pings ?: 0,
                error ?: "none", finalDir.path,
            ),
        )
    }

    /** Every recording folder, newest first. Reads each `meta.json`, so call it off the main thread. */
    fun list(): List<RecordingSummary> {
        val dirs = root.listFiles { f -> f.isDirectory }?.sortedByDescending { it.name } ?: return emptyList()
        return dirs.map { dir ->
            val bytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
            val complete = RecordingFiles.isRecording(dir)
            val meta = if (complete) runCatching { RecordingMeta.parse(File(dir, RecordingFiles.META).readText()) }.getOrNull() else null
            RecordingSummary(
                id = dir.name.removeSuffix(RecordingFiles.PARTIAL_SUFFIX),
                dir = dir,
                complete = meta != null,
                void = meta?.integrity?.isVoid ?: true,
                durationS = meta?.durationS ?: Double.NaN,
                bytes = bytes,
                note = meta?.experiment?.note ?: "",
            )
        }
    }

    /** Packs one recording into a zip in the cache folder, for sharing without a computer. */
    fun zip(summary: RecordingSummary): File {
        val out = File(File(context.cacheDir, "shared").apply { mkdirs() }, "${summary.id}.zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            for (f in summary.dir.listFiles()?.sortedBy { it.name } ?: emptyList()) {
                zip.putNextEntry(ZipEntry("${summary.id}/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return out
    }

    private fun vibrate(r: Run) {
        if (run !== r) return
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        r.vibrateNs = SystemClock.elapsedRealtimeNanos()
        vibrator.vibrate(VibrationEffect.createOneShot(VIBRATION_MS, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun publish(r: Run, frames: Long) {
        val t = r.tracker
        val stats = r.engine.stats()
        val peak = t.lastInputPeak
        mutableState.update {
            it.copy(
                elapsedS = frames.toDouble() / r.request.sampleRate,
                frames = frames,
                profiles = t.profiles,
                shifts = t.shifts,
                drift = t.drift,
                directGainDb = t.gainDb,
                inputPeakDbfs = if (peak > 0) 20 * Math.log10(peak) else Double.NaN,
                clippedSamples = stats.clippedSamples,
                overflowBlocks = stats.overflowBlocks,
                silentBlocks = stats.silentBlocks,
                motionEvents = r.motion.eventCount,
                rangeNowM = r.lastPing?.distanceM,
                rangePings = r.analyser?.pings?.size ?: 0,
                rangeFound = r.pingsFound,
            )
        }
        if (t.blocks % TRACE_EVERY_BLOCKS == 0) {
            Log.i(
                TAG,
                String.format(
                    Locale.ROOT, "rec t=%.1f gain=%.2f drift=%.3f peak=%.1f shifts=%d motion=%d range=%s",
                    frames.toDouble() / r.request.sampleRate, t.gainDb, t.drift,
                    if (peak > 0) 20 * Math.log10(peak) else Double.NaN, t.shifts, r.motion.eventCount,
                    r.lastPing?.distanceM?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "none",
                ),
            )
        }
    }

    private fun integrity(r: Run, stats: EngineStats, framesRecorded: Long): IntegrityRecord {
        val t = r.tracker
        val request = r.request
        val grant = r.grant
        val reasons = ArrayList<String>()
        val warnings = ArrayList<String>()
        if (stats.blocksCaptured == 0L) reasons.add("the microphone delivered no audio")
        stats.readError?.let { reasons.add("capture stopped with error $it") }
        r.writeError?.let { reasons.add("writing failed: $it") }
        if (t.shifts > 0) reasons.add("${t.shifts} direct-path shifts: samples were lost or inserted")
        if (stats.overflowBlocks > 0) reasons.add("${stats.overflowBlocks} blocks were dropped before storage")
        if (stats.silentBlocks > 0) reasons.add("the system silenced the microphone for ${stats.silentBlocks} blocks")
        if (stats.underruns > 0) reasons.add("${stats.underruns} playback underruns")
        if (t.profiler != null && t.profiles == 0 && stats.blocksCaptured > 2) reasons.add("the direct path was never found")
        if (t.driftMax - t.driftMin >= IntegrityTracker.DRIFT_LIMIT_SAMPLES) {
            reasons.add(String.format(Locale.ROOT, "the direct path drifted by %.2f samples", t.driftMax - t.driftMin))
        }
        if (stats.volumeMin != stats.volumeMax || stats.volumeMin != stats.volumeStart) {
            reasons.add("the media volume changed during the recording (${stats.volumeMin} to ${stats.volumeMax})")
        }
        if (grant != null && grant.captureSampleRate != request.sampleRate) {
            reasons.add("asked for ${request.sampleRate} Hz capture, got ${grant.captureSampleRate} Hz")
        }
        if (grant != null && grant.playbackSampleRate != request.sampleRate) {
            reasons.add("asked for ${request.sampleRate} Hz playback, got ${grant.playbackSampleRate} Hz")
        }
        if (framesRecorded != r.framesHandled) {
            reasons.add("the file holds $framesRecorded frames of the ${r.framesHandled} that were captured")
        }
        if (stats.clippedSamples > 0) warnings.add("${stats.clippedSamples} clipped samples")
        val wanted = request.seconds?.let { it.toLong() * request.sampleRate }
        if (wanted != null && framesRecorded < wanted) {
            warnings.add("stopped before the planned ${request.seconds} s")
        }
        return IntegrityRecord(
            framesRecorded = framesRecorded,
            framesExpected = r.framesHandled,
            periods = t.blocks,
            profiles = t.profiles,
            shifts = t.shifts,
            driftMin = t.driftMin,
            driftMax = t.driftMax,
            directIndex = t.directIndex,
            directGainDb = t.gainDb,
            directGainMinDb = t.gainMinDb,
            directGainMaxDb = t.gainMaxDb,
            inputPeakDbfs = if (t.inputPeak > 0) 20 * Math.log10(t.inputPeak) else Double.NaN,
            clippedSamples = stats.clippedSamples,
            overflowBlocks = stats.overflowBlocks,
            silentBlocks = stats.silentBlocks,
            underruns = stats.underruns,
            readError = stats.readError,
            volumeStart = stats.volumeStart,
            volumeMin = stats.volumeMin,
            volumeMax = stats.volumeMax,
            warmupFrames = IntegrityTracker.WARMUP_PROFILES * request.spec.periodSamples,
            voidReasons = reasons,
            warnings = warnings,
        )
    }

    private fun output(r: Run): Map<String, Any?> {
        val g = r.grant
        return linkedMapOf(
            "requested_sample_rate" to r.request.sampleRate,
            "granted_sample_rate" to g?.playbackSampleRate,
            "device" to g?.outputDevice,
            "channel" to r.request.channel.label,
            "playback_mode" to r.request.playback.label,
            "performance" to g?.playbackPerformance,
            "buffer_frames" to g?.playbackBufferFrames,
            "media_volume_index" to g?.mediaVolumeIndex,
            "media_volume_max" to g?.mediaVolumeMax,
            "native_sample_rate" to g?.nativeOutputRate,
            "native_frames_per_buffer" to g?.nativeFramesPerBuffer,
            "declares_near_ultrasound" to g?.declaresSpeakerNearUltrasound,
        )
    }

    private fun input(r: Run): Map<String, Any?> {
        val g = r.grant
        return linkedMapOf(
            "requested_source" to r.request.source.label,
            "granted_source" to g?.captureSource,
            "requested_sample_rate" to r.request.sampleRate,
            "granted_sample_rate" to (g?.captureSampleRate ?: r.request.sampleRate),
            "requested_encoding" to if (r.request.floatCapture) "float" else "16-bit",
            "granted_encoding" to g?.captureEncoding,
            "channels" to g?.captureChannels,
            "buffer_frames" to g?.captureBufferFrames,
            "device" to g?.inputDevice,
            "microphones" to g?.microphones,
            "effects" to g?.effects,
            "declares_unprocessed" to g?.declaresUnprocessed,
            "declares_near_ultrasound" to g?.declaresMicNearUltrasound,
        )
    }

    private fun device(): Map<String, Any?> = linkedMapOf(
        "maker" to Build.MANUFACTURER,
        "model" to Build.MODEL,
        "device" to Build.DEVICE,
        "android" to Build.VERSION.RELEASE,
        "sdk" to Build.VERSION.SDK_INT,
        "build" to Build.DISPLAY,
        "app_version" to BuildConfig.VERSION_NAME,
        "app_version_code" to BuildConfig.VERSION_CODE,
        "git_commit" to BuildConfig.GIT_COMMIT,
    )
}
