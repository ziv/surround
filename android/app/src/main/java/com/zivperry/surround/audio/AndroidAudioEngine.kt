package com.zivperry.surround.audio

import android.Manifest
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * [AudioEngine] on `AudioTrack` and `AudioRecord`.
 *
 * Playback and capture are separate streams with an unknown offset between them. That is
 * acceptable because the processing core measures range from the direct loudspeaker-to-microphone
 * arrival inside the captured signal itself. What must hold is that neither stream loses or
 * inserts a sample, which the counters here and the direct-path check in the core watch.
 */
class AndroidAudioEngine(context: Context) : AudioEngine {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var track: AudioTrack? = null
    private var record: AudioRecord? = null
    private var captureThread: Thread? = null
    private var processThread: Thread? = null
    private var writerThread: Thread? = null
    private val effects = ArrayList<android.media.audiofx.AudioEffect>()
    private var previousVolume: Int? = null
    private var granted: (() -> AudioGrant)? = null

    @Volatile private var running = false
    @Volatile private var framesCaptured = 0L
    @Volatile private var blocksCaptured = 0L
    @Volatile private var clippedSamples = 0L
    @Volatile private var overflowBlocks = 0L
    @Volatile private var silentBlocks = 0L
    @Volatile private var readError: Int? = null

    // Audio timestamps of each stream: frame position and boot-time clock in nanoseconds.
    private val captureTiming = CopyOnWriteArrayList<LongArray>()
    private val playbackTiming = CopyOnWriteArrayList<LongArray>()

    @Volatile private var volumeStart: Int? = null
    @Volatile private var volumeMin: Int? = null
    @Volatile private var volumeMax: Int? = null
    private var owner = false

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override fun start(request: AudioRequest, onBlock: (FloatArray) -> Unit): AudioGrant {
        check(!running) { "the engine is already running" }
        check(busy.compareAndSet(false, true)) { "audio is already running on another screen" }
        owner = true
        resetCounters()
        try {
            val maxIndex = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            request.mediaVolumeIndex?.let {
                previousVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it.coerceIn(0, maxIndex), 0)
            }
            volumeStart = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            sampleVolume()

            val (rec, floatGranted) = openRecord(request)
            record = rec
            val effectsState = switchOffEffects(rec.audioSessionId)
            val trk = openTrack(request)
            track = trk

            running = true
            rec.startRecording()
            startCapture(rec, request.period.size, floatGranted, onBlock)
            trk.play()
            if (request.playback == PlaybackMode.STREAM) startWriter(trk, request.stereo())

            val read = { grant(request, rec, floatGranted, effectsState, trk, maxIndex) }
            granted = read
            return read()
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    override fun grant(): AudioGrant? = runCatching { granted?.invoke() }.getOrNull()

    override fun stats(): EngineStats = EngineStats(
        framesCaptured = framesCaptured,
        blocksCaptured = blocksCaptured,
        clippedSamples = clippedSamples,
        overflowBlocks = overflowBlocks,
        silentBlocks = silentBlocks,
        underruns = runCatching { track?.underrunCount ?: 0 }.getOrDefault(0),
        captureRateHz = rate(captureTiming),
        playbackRateHz = rate(playbackTiming),
        readError = readError,
        volumeStart = volumeStart,
        volumeMin = volumeMin,
        volumeMax = volumeMax,
    )

    override fun timing(): EngineTiming = EngineTiming(captureTiming.toList(), playbackTiming.toList())

    override fun stop(): EngineStats {
        running = false
        granted = null
        sampleTimestamps()
        val underruns = runCatching { track?.underrunCount ?: 0 }.getOrDefault(0)
        runCatching { track?.pause() }
        runCatching { record?.stop() }
        for (t in listOf(writerThread, captureThread, processThread)) runCatching { t?.join(2_000) }
        writerThread = null
        captureThread = null
        processThread = null
        for (e in effects) runCatching { e.release() }
        effects.clear()
        runCatching { track?.release() }
        runCatching { record?.release() }
        track = null
        record = null
        previousVolume?.let { runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) } }
        previousVolume = null
        if (owner) {
            owner = false
            busy.set(false)
        }
        return EngineStats(
            framesCaptured, blocksCaptured, clippedSamples, overflowBlocks, silentBlocks, underruns,
            rate(captureTiming), rate(playbackTiming), readError, volumeStart, volumeMin, volumeMax,
        )
    }

    private fun resetCounters() {
        framesCaptured = 0
        blocksCaptured = 0
        clippedSamples = 0
        overflowBlocks = 0
        silentBlocks = 0
        readError = null
        captureTiming.clear()
        playbackTiming.clear()
        volumeStart = null
        volumeMin = null
        volumeMax = null
    }

    /** Opens capture with float samples if asked and granted, otherwise with 16-bit samples. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun openRecord(request: AudioRequest): Pair<AudioRecord, Boolean> {
        val encodings = if (request.floatCapture) {
            listOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)
        } else {
            listOf(AudioFormat.ENCODING_PCM_16BIT)
        }
        var failure: Exception? = null
        for (encoding in encodings) {
            try {
                val bytesPerSample = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                val minBytes = AudioRecord.getMinBufferSize(request.sampleRate, AudioFormat.CHANNEL_IN_MONO, encoding)
                check(minBytes > 0) { "the phone refuses ${request.sampleRate} Hz capture (code $minBytes)" }
                // Room for several periods, so a late read loses nothing.
                val bytes = maxOf(minBytes, request.period.size * bytesPerSample * CAPTURE_BUFFER_PERIODS)
                val rec = AudioRecord.Builder()
                    .setAudioSource(request.source.id)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(encoding)
                            .setSampleRate(request.sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(bytes)
                    .build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return Pair(rec, encoding == AudioFormat.ENCODING_PCM_FLOAT)
                }
                rec.release()
                failure = IllegalStateException("capture did not initialise")
            } catch (e: Exception) {
                failure = e
            }
        }
        throw IllegalStateException(
            "cannot open the ${request.source.label} source at ${request.sampleRate} Hz: ${failure?.message}", failure,
        )
    }

    /** Creates the three platform effects where they exist, switches them off, and says what it found. */
    private fun switchOffEffects(session: Int): String {
        fun one(name: String, available: Boolean, create: () -> android.media.audiofx.AudioEffect?): String {
            if (!available) return "$name not present"
            return try {
                val effect = create() ?: return "$name present, cannot be controlled"
                effects.add(effect)
                val was = effect.enabled
                effect.setEnabled(false)
                "$name ${if (was) "was on, now" else "was off, now"} ${if (effect.enabled) "on" else "off"}"
            } catch (e: Exception) {
                "$name error ${e.javaClass.simpleName}"
            }
        }
        return listOf(
            one("echo canceller", AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(session) },
            one("noise suppressor", NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(session) },
            one("gain control", AutomaticGainControl.isAvailable()) { AutomaticGainControl.create(session) },
        ).joinToString("; ")
    }

    private fun openTrack(request: AudioRequest): AudioTrack {
        val data = request.stereo()
        val frames = request.period.size
        val static = request.playback == PlaybackMode.STATIC_LOOP
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(request.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setTransferMode(if (static) AudioTrack.MODE_STATIC else AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(frames * 2 * 4 * if (static) 1 else STREAM_BUFFER_PERIODS)
            .setPerformanceMode(
                if (request.lowLatency) AudioTrack.PERFORMANCE_MODE_LOW_LATENCY else AudioTrack.PERFORMANCE_MODE_NONE,
            )
            .build()
        try {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let { track.setPreferredDevice(it) }
            if (static) {
                val written = track.write(data, 0, data.size, AudioTrack.WRITE_BLOCKING)
                check(written == data.size) { "the static buffer took $written of ${data.size} samples" }
                val loop = track.setLoopPoints(0, frames, -1)
                check(loop == AudioTrack.SUCCESS) { "the phone refuses to loop the buffer (code $loop)" }
            }
            check(track.state == AudioTrack.STATE_INITIALIZED) { "playback did not initialise" }
        } catch (e: Exception) {
            track.release()
            throw e
        }
        return track
    }

    private fun startWriter(track: AudioTrack, data: FloatArray) {
        writerThread = thread(name = "surround-playback") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            while (running) {
                val written = track.write(data, 0, data.size, AudioTrack.WRITE_BLOCKING)
                if (written < 0) break
            }
        }
    }

    private fun startCapture(record: AudioRecord, period: Int, float: Boolean, onBlock: (FloatArray) -> Unit) {
        // Blocks travel from the capture thread to the processing thread and back, so nothing is
        // allocated while recording.
        val free = ArrayBlockingQueue<FloatArray>(POOL_BLOCKS)
        val ready = ArrayBlockingQueue<FloatArray>(POOL_BLOCKS)
        repeat(POOL_BLOCKS) { free.add(FloatArray(period)) }

        captureThread = thread(name = "surround-capture") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val spare = FloatArray(period)
            val shorts = if (float) null else ShortArray(period)
            var sinceTimestamp = TIMESTAMP_EVERY_BLOCKS - 2
            while (running) {
                val pooled = free.poll()
                val block = pooled ?: spare
                var got = 0
                while (got < period && running) {
                    val n = if (shorts == null) {
                        record.read(block, got, period - got, AudioRecord.READ_BLOCKING)
                    } else {
                        record.read(shorts, got, period - got, AudioRecord.READ_BLOCKING)
                    }
                    if (n < 0) {
                        readError = n
                        running = false
                        break
                    }
                    got += n
                }
                if (got < period) {
                    pooled?.let { free.offer(it) }
                    break
                }
                if (shorts != null) for (i in 0 until period) block[i] = shorts[i] / 32768f

                var clipped = 0
                var peak = 0f
                for (v in block) {
                    val magnitude = if (v < 0f) -v else v
                    if (magnitude > peak) peak = magnitude
                    if (magnitude >= CLIP_LEVEL) clipped++
                }
                clippedSamples += clipped
                if (peak == 0f) silentBlocks++
                framesCaptured += period
                blocksCaptured++
                if (pooled == null) overflowBlocks++ else ready.put(pooled)

                if (++sinceTimestamp >= TIMESTAMP_EVERY_BLOCKS) {
                    sinceTimestamp = 0
                    sampleTimestamps()
                }
            }
        }

        processThread = thread(name = "surround-process") {
            while (running || ready.isNotEmpty()) {
                val block = ready.poll(100, TimeUnit.MILLISECONDS) ?: continue
                try {
                    onBlock(block)
                } finally {
                    free.offer(block)
                }
            }
        }
    }

    private fun sampleTimestamps() {
        val stamp = AudioTimestamp()
        record?.let {
            val ok = runCatching { it.getTimestamp(stamp, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS }
            if (ok.getOrDefault(false)) captureTiming.add(longArrayOf(stamp.framePosition, stamp.nanoTime))
        }
        track?.let {
            if (runCatching { it.getTimestamp(stamp) }.getOrDefault(false)) {
                // Playback timestamps come on the clock that stops in deep sleep; move them to boot time.
                val toBootTime = SystemClock.elapsedRealtimeNanos() - System.nanoTime()
                playbackTiming.add(longArrayOf(stamp.framePosition, stamp.nanoTime + toBootTime))
            }
        }
        sampleVolume()
    }

    private fun sampleVolume() {
        val v = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: return
        volumeMin = minOf(volumeMin ?: v, v)
        volumeMax = maxOf(volumeMax ?: v, v)
    }

    private fun rate(pairs: List<LongArray>): Double? {
        val first = pairs.firstOrNull() ?: return null
        val last = pairs.last()
        val seconds = (last[1] - first[1]) / 1e9
        return if (seconds < 1.0) null else (last[0] - first[0]) / seconds
    }

    private fun grant(
        request: AudioRequest,
        record: AudioRecord,
        float: Boolean,
        effectsState: String,
        track: AudioTrack,
        volumeMax: Int,
    ): AudioGrant {
        val source = CaptureSource.entries.firstOrNull { it.id == record.audioSource }?.label
            ?: "id ${record.audioSource}"
        // AudioManager.getMicrophones is no help on the Galaxy S21: it lists one remote-submix entry.
        val microphones = runCatching {
            record.activeMicrophones.map { m ->
                val p = m.position
                val place = if (p.x < -1e30f) "position not given" else "position ${p.x}, ${p.y}, ${p.z}"
                "id ${m.id}, type ${m.type}, location ${m.location}, $place, directionality ${m.directionality}"
            }
        }.getOrDefault(emptyList())
        return AudioGrant(
            captureSampleRate = record.sampleRate,
            captureEncoding = if (float) "float" else "16-bit",
            captureSource = source,
            captureChannels = record.channelCount,
            captureBufferFrames = record.bufferSizeInFrames,
            inputDevice = describe(record.routedDevice),
            microphones = microphones,
            effects = effectsState,
            playbackSampleRate = track.sampleRate,
            playbackBufferFrames = track.bufferSizeInFrames,
            playbackMode = request.playback.label,
            playbackPerformance = when (track.performanceMode) {
                AudioTrack.PERFORMANCE_MODE_LOW_LATENCY -> "low latency"
                AudioTrack.PERFORMANCE_MODE_POWER_SAVING -> "power saving"
                else -> "normal"
            },
            outputDevice = describe(track.routedDevice),
            outputChannel = request.channel.label,
            nativeOutputRate = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) ?: "unknown",
            nativeFramesPerBuffer = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER) ?: "unknown",
            declaresUnprocessed = audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) ?: "unknown",
            declaresMicNearUltrasound = audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_MIC_NEAR_ULTRASOUND) ?: "unknown",
            declaresSpeakerNearUltrasound = audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_SPEAKER_NEAR_ULTRASOUND) ?: "unknown",
            mediaVolumeIndex = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC),
            mediaVolumeMax = volumeMax,
        )
    }

    private fun describe(device: AudioDeviceInfo?): String {
        if (device == null) return "not reported"
        val rates = device.sampleRates.joinToString("/").ifEmpty { "any" }
        return "${device.productName} type ${device.type}, rates $rates"
    }

    private companion object {
        /** One microphone, one engine: a second start is refused, not queued. */
        val busy = AtomicBoolean(false)
        const val CAPTURE_BUFFER_PERIODS = 8
        const val STREAM_BUFFER_PERIODS = 4
        const val POOL_BLOCKS = 32
        const val TIMESTAMP_EVERY_BLOCKS = 12
        const val CLIP_LEVEL = 0.9999f
    }
}
