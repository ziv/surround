package com.zivperry.surround.audio

import android.media.MediaRecorder

/** Android capture sources that the research compares. The value is the platform constant. */
enum class CaptureSource(val id: Int, val label: String) {
    UNPROCESSED(MediaRecorder.AudioSource.UNPROCESSED, "unprocessed"),
    VOICE_RECOGNITION(MediaRecorder.AudioSource.VOICE_RECOGNITION, "voice recognition"),
    CAMCORDER(MediaRecorder.AudioSource.CAMCORDER, "camcorder"),
    MIC(MediaRecorder.AudioSource.MIC, "microphone"),
    DEFAULT(MediaRecorder.AudioSource.DEFAULT, "default"),
}

/**
 * Which channel of the stereo output carries the signal. On a phone with two loudspeakers the
 * channels are the two loudspeakers; which is which is found by test, per phone model.
 */
enum class OutputChannel(val label: String) { LEFT("left"), RIGHT("right"), BOTH("both") }

enum class PlaybackMode(val label: String) {
    /** The system repeats one buffer itself: the period is exact and the app cannot underrun. */
    STATIC_LOOP("static loop"),

    /** The app writes the period again and again from its own thread. */
    STREAM("stream"),
}

/**
 * What the app asks of the audio system. Every field is explicit, because the research needs
 * to know the whole path; nothing is left to a platform default.
 *
 * @param period one loop of mono samples to play, as [com.zivperry.surround.core.Signals.render] gives it.
 * @param mediaVolumeIndex media volume to set for the run, or null to leave it as it is.
 */
class AudioRequest(
    val period: FloatArray,
    val sampleRate: Int = 48_000,
    val source: CaptureSource = CaptureSource.UNPROCESSED,
    val floatCapture: Boolean = true,
    val channel: OutputChannel = OutputChannel.RIGHT,
    val playback: PlaybackMode = PlaybackMode.STATIC_LOOP,
    val lowLatency: Boolean = false,
    val mediaVolumeIndex: Int? = null,
) {
    /** The mono period as interleaved stereo, with the signal on the requested channel only. */
    fun stereo(): FloatArray {
        val out = FloatArray(period.size * 2)
        for (i in period.indices) {
            if (channel != OutputChannel.RIGHT) out[2 * i] = period[i]
            if (channel != OutputChannel.LEFT) out[2 * i + 1] = period[i]
        }
        return out
    }
}

/** What the phone actually gave. Android may substitute silently, so this is read back, not assumed. */
class AudioGrant(
    val captureSampleRate: Int,
    val captureEncoding: String,
    val captureSource: String,
    val captureChannels: Int,
    val captureBufferFrames: Int,
    val inputDevice: String,
    val microphones: List<String>,
    val effects: String,
    val playbackSampleRate: Int,
    val playbackBufferFrames: Int,
    val playbackMode: String,
    val playbackPerformance: String,
    val outputDevice: String,
    val outputChannel: String,
    val nativeOutputRate: String,
    val nativeFramesPerBuffer: String,
    val declaresUnprocessed: String,
    val declaresMicNearUltrasound: String,
    val declaresSpeakerNearUltrasound: String,
    val mediaVolumeIndex: Int,
    val mediaVolumeMax: Int,
) {
    /** Label and value pairs, for the screen and the log. */
    fun lines(): List<Pair<String, String>> = listOf(
        "capture" to "$captureSampleRate Hz, $captureEncoding, $captureChannels ch, source $captureSource",
        "capture buffer" to "$captureBufferFrames frames",
        "input device" to inputDevice,
        "microphones" to if (microphones.isEmpty()) "not reported" else microphones.joinToString("; "),
        "effects" to effects,
        "playback" to "$playbackSampleRate Hz, float, stereo, $playbackMode, $playbackPerformance",
        "playback buffer" to "$playbackBufferFrames frames",
        "output device" to "$outputDevice, channel $outputChannel",
        "native output" to "$nativeOutputRate Hz, $nativeFramesPerBuffer frames per buffer",
        "declared" to "unprocessed source $declaresUnprocessed, near-ultrasound mic " +
            "$declaresMicNearUltrasound, speaker $declaresSpeakerNearUltrasound",
        "media volume" to "$mediaVolumeIndex of $mediaVolumeMax",
    )
}

/**
 * What the engine counted. The fourth integrity measure, shifts of the direct path, needs the
 * matched filter and is therefore counted by the processing core, not here.
 *
 * @param overflowBlocks blocks the processing was too slow to take; they were read and dropped.
 * @param silentBlocks blocks of exact zeros. Android delivers these in place of the microphone a few
 * seconds after the screen turns off or the app leaves the foreground; the stream itself keeps running.
 * @param captureRateHz capture rate measured from the system's audio timestamps, if it gave any.
 * @param volumeStart media volume index when audio started; [volumeMin] and [volumeMax] are the
 * extremes seen while it ran. They differ when somebody pressed a volume key.
 */
class EngineStats(
    val framesCaptured: Long,
    val blocksCaptured: Long,
    val clippedSamples: Long,
    val overflowBlocks: Long,
    val silentBlocks: Long,
    val underruns: Int,
    val captureRateHz: Double?,
    val playbackRateHz: Double?,
    val readError: Int?,
    val volumeStart: Int? = null,
    val volumeMin: Int? = null,
    val volumeMax: Int? = null,
)

/**
 * Pairs of frame position and boot-time clock in nanoseconds, about one a second, for each stream.
 * They tie audio frames to the clock that the motion sensors use.
 */
class EngineTiming(val capture: List<LongArray>, val playback: List<LongArray>)

/**
 * Plays exactly the samples it was given, captures exactly what the microphone produced, and
 * counts what went wrong. It knows nothing about signals or echoes.
 */
interface AudioEngine {
    /**
     * Starts playback and capture. [onBlock] receives one period of microphone samples at a
     * time, on a processing thread; the array is reused after the call returns.
     */
    fun start(request: AudioRequest, onBlock: (FloatArray) -> Unit): AudioGrant

    /**
     * What the phone gives, read again now, or null when stopped. Routing can settle a moment after
     * the start, so the grant returned by [start] may name no device yet.
     */
    fun grant(): AudioGrant?

    /** Counters so far, while running. */
    fun stats(): EngineStats

    /** The timestamp pairs gathered so far; they stay readable after [stop]. */
    fun timing(): EngineTiming

    /** Stops both directions, releases the devices and returns the final counters. */
    fun stop(): EngineStats
}
