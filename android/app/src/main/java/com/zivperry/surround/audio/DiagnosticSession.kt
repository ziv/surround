package com.zivperry.surround.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.zivperry.surround.core.EchoProfiler
import com.zivperry.surround.core.PrototypeRange
import com.zivperry.surround.core.SignalSpec
import com.zivperry.surround.core.Signals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

private const val TAG = "Surround"
private const val TRACE_EVERY_PROFILES = 12

/**
 * Profiles left out of the level and drift statistics: the loudspeaker amplifier takes a moment to
 * reach its level, and the first arrivals are up to 2 dB low and half a sample off on the Galaxy S21.
 * Shifts are counted from the first profile regardless.
 */
private const val WARMUP_PROFILES = 12
private const val DRIFT_LIMIT_SAMPLES = 1.5
private const val WATCHDOG_EXTRA_S = 3

/** One diagnostic run: which signal, through which path, and for how long. */
data class DiagnosticConfig(
    val spec: SignalSpec = SignalSpec.PROTOTYPE,
    val sampleRate: Int = 48_000,
    val source: CaptureSource = CaptureSource.UNPROCESSED,
    val channel: OutputChannel = OutputChannel.RIGHT,
    val playback: PlaybackMode = PlaybackMode.STATIC_LOOP,
    val lowLatency: Boolean = false,
    val floatCapture: Boolean = true,
    val mediaVolumeIndex: Int? = DEFAULT_VOLUME_INDEX,
    val seconds: Int? = null,
) {
    companion object {
        /** About two thirds of the Galaxy S21's 15 steps, close to the level of the browser calibration. */
        const val DEFAULT_VOLUME_INDEX = 10
    }
}

/**
 * What the diagnostic screen shows. Levels of the direct path are relative to what was sent;
 * the input peak is relative to full scale.
 *
 * @param shifts times the direct path jumped by more than two samples: lost or inserted audio.
 * @param driftMin smallest and [driftMax] largest position of the direct path relative to where
 * it was after the first second, in samples. Both stay near zero when playback and capture share a clock.
 */
data class DiagnosticState(
    val running: Boolean = false,
    val finished: Boolean = false,
    val error: String? = null,
    val config: DiagnosticConfig? = null,
    val grant: AudioGrant? = null,
    val elapsedS: Double = 0.0,
    val periods: Int = 0,
    val profiles: Int = 0,
    val directIndex: Int = -1,
    val directGainDb: Double = Double.NaN,
    val directGainMinDb: Double = Double.NaN,
    val directGainMaxDb: Double = Double.NaN,
    val inputPeakDbfs: Double = Double.NaN,
    val shifts: Int = 0,
    val driftMin: Double = 0.0,
    val driftMax: Double = 0.0,
    val clippedSamples: Long = 0,
    val overflowBlocks: Long = 0,
    val silentBlocks: Long = 0,
    val underruns: Int = 0,
    val captureRateHz: Double? = null,
    val playbackRateHz: Double? = null,
    val nearestM: Double? = null,
    val nearestDb: Double? = null,
    val noiseDb: Double = Double.NaN,
) {
    /**
     * The M2 criterion: audio ran and not one sample was lost in either direction.
     *
     * The drift limit leaves room for the half sample by which the direct path's fitted position
     * moves when something near the phone moves. A clock difference between playback and capture
     * of one part in a million would pass it within a minute.
     */
    val clean: Boolean
        get() = error == null && profiles > 0 && shifts == 0 && underruns == 0 && overflowBlocks == 0L &&
            silentBlocks == 0L && driftMax - driftMin < DRIFT_LIMIT_SAMPLES
}

/**
 * Runs the audio engine with the processing core behind it and publishes what it sees.
 * The app's only signal processing is the call into the core.
 */
class DiagnosticSession(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(DiagnosticState())
    val state: StateFlow<DiagnosticState> = mutableState

    private var engine: AndroidAudioEngine? = null

    fun hasMicrophonePermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // The permission is checked through hasMicrophonePermission, which lint does not follow.
    @SuppressLint("MissingPermission")
    fun start(config: DiagnosticConfig) {
        if (engine != null) return
        if (!hasMicrophonePermission()) {
            mutableState.value = DiagnosticState(error = "the microphone permission is not granted", config = config)
            return
        }
        val spec = config.spec
        val reference = Signals.reference(spec, config.sampleRate)
        val profiler = EchoProfiler(reference, spec.periodSamples, config.sampleRate)
        val ranger = PrototypeRange(config.sampleRate, profiler.profileLength)
        val newEngine = AndroidAudioEngine(context)
        val request = AudioRequest(
            period = Signals.render(spec, config.sampleRate),
            sampleRate = config.sampleRate,
            source = config.source,
            floatCapture = config.floatCapture,
            channel = config.channel,
            playback = config.playback,
            lowLatency = config.lowLatency,
            mediaVolumeIndex = config.mediaVolumeIndex,
        )

        var startedNs = 0L
        var firstPosition = Double.NaN
        var driftMin = 0.0
        var driftMax = 0.0
        var gainMin = Double.POSITIVE_INFINITY
        var gainMax = Double.NEGATIVE_INFINITY
        var profiles = 0
        var stopRequested = false

        try {
            mutableState.value = DiagnosticState(running = true, config = config)
            val grant = newEngine.start(request) { block ->
                if (startedNs == 0L) startedNs = SystemClock.elapsedRealtimeNanos()
                val profile = profiler.push(block)
                val elapsed = (SystemClock.elapsedRealtimeNanos() - startedNs) / 1e9
                var nearestM: Double? = null
                var nearestDb: Double? = null
                var noiseDb = Double.NaN
                if (profile != null) {
                    profiles++
                    val gainDb = 20 * Math.log10(profiler.directGain)
                    var drift = 0.0
                    if (profiles > WARMUP_PROFILES) {
                        gainMin = minOf(gainMin, gainDb)
                        gainMax = maxOf(gainMax, gainDb)
                        if (firstPosition.isNaN()) firstPosition = profiler.peakPosition
                        drift = wrap(profiler.peakPosition - firstPosition, spec.periodSamples)
                        driftMin = minOf(driftMin, drift)
                        driftMax = maxOf(driftMax, drift)
                    }
                    val range = ranger.push(profile)
                    nearestM = range.distanceM
                    nearestDb = range.levelDb
                    noiseDb = range.noiseDb
                    if (profiles == WARMUP_PROFILES) {
                        // Read the grant again: by now capture and playback are routed.
                        newEngine.grant()?.let { settled ->
                            mutableState.update { it.copy(grant = settled) }
                            for ((label, value) in settled.lines()) Log.i(TAG, "diag grant $label: $value")
                        }
                    }
                    // One line a second, so a trend can be told from noise after the run.
                    if (profiles % TRACE_EVERY_PROFILES == 0) {
                        Log.i(TAG, String.format(
                            Locale.ROOT, "diag t=%.1f gain=%.2f drift=%.3f peak=%.1f noise=%.1f shifts=%d",
                            elapsed, gainDb, drift, 20 * Math.log10(profiler.inputPeak), noiseDb,
                            profiler.resyncs,
                        ))
                    }
                }
                val stats = newEngine.stats()
                val position = profiler.directIndex
                val gainNow = profiler.directGain
                val peakNow = profiler.inputPeak
                val periodsNow = profiler.periods
                val shiftsNow = profiler.resyncs
                val profilesNow = profiles
                val (lo, hi) = Pair(driftMin, driftMax)
                val (gLo, gHi) = Pair(gainMin, gainMax)
                mutableState.update { current -> current.copy(
                    elapsedS = elapsed,
                    periods = periodsNow,
                    profiles = profilesNow,
                    directIndex = position,
                    directGainDb = if (gainNow > 0) 20 * Math.log10(gainNow) else Double.NaN,
                    directGainMinDb = if (profilesNow > WARMUP_PROFILES) gLo else Double.NaN,
                    directGainMaxDb = if (profilesNow > WARMUP_PROFILES) gHi else Double.NaN,
                    inputPeakDbfs = if (peakNow > 0) 20 * Math.log10(peakNow) else Double.NaN,
                    shifts = shiftsNow,
                    driftMin = lo,
                    driftMax = hi,
                    clippedSamples = stats.clippedSamples,
                    overflowBlocks = stats.overflowBlocks,
                    silentBlocks = stats.silentBlocks,
                    underruns = stats.underruns,
                    captureRateHz = stats.captureRateHz,
                    playbackRateHz = stats.playbackRateHz,
                    nearestM = nearestM,
                    nearestDb = nearestDb,
                    noiseDb = noiseDb,
                ) }
                val limit = config.seconds
                if (limit != null && elapsed >= limit && !stopRequested) {
                    stopRequested = true
                    main.post { stop() }
                }
            }
            engine = newEngine
            mutableState.update { it.copy(grant = grant) }
            // The run normally ends from the audio itself. This ends it when no audio arrives at all.
            config.seconds?.let { main.postDelayed({ stop() }, (it + WATCHDOG_EXTRA_S) * 1000L) }
            if (grant.captureSampleRate != config.sampleRate || grant.playbackSampleRate != config.sampleRate) {
                fail("asked for ${config.sampleRate} Hz, got capture ${grant.captureSampleRate} Hz and " +
                    "playback ${grant.playbackSampleRate} Hz")
            }
        } catch (e: Exception) {
            Log.e(TAG, "diag failed to start", e)
            engine = null
            mutableState.value = DiagnosticState(error = e.message ?: e.javaClass.simpleName, config = config)
        }
    }

    fun stop() {
        val running = engine ?: return
        engine = null
        main.removeCallbacksAndMessages(null)
        val stats = running.stop()
        val last = mutableState.value
        val final = last.copy(
            running = false,
            finished = true,
            clippedSamples = stats.clippedSamples,
            overflowBlocks = stats.overflowBlocks,
            silentBlocks = stats.silentBlocks,
            underruns = stats.underruns,
            captureRateHz = stats.captureRateHz,
            playbackRateHz = stats.playbackRateHz,
            error = last.error
                ?: stats.readError?.let { "capture stopped with error $it" }
                ?: (if (stats.blocksCaptured == 0L) "the microphone delivered no audio" else null)
                ?: if (stats.silentBlocks > 0) "the system silenced the microphone for ${stats.silentBlocks} blocks" else null,
        )
        mutableState.value = final
        Log.i(TAG, summary(final))
    }

    private fun fail(message: String) {
        Log.e(TAG, "diag error: $message")
        mutableState.update { it.copy(error = message) }
        main.post { stop() }
    }

    private fun wrap(delta: Double, period: Int): Double {
        var d = delta % period
        if (d > period / 2.0) d -= period
        if (d < -period / 2.0) d += period
        return d
    }

    private fun summary(s: DiagnosticState): String {
        val c = s.config
        return String.format(
            Locale.ROOT,
            "diag done clean=%b seconds=%.1f periods=%d profiles=%d shifts=%d drift=[%.3f,%.3f] underruns=%d " +
                "overflow=%d silent=%d clipped=%d directIndex=%d directGainDb=%.2f [%.2f,%.2f] inputPeakDbfs=%.1f " +
                "noiseDb=%.1f nearest=%s captureRate=%s playbackRate=%s channel=%s source=%s playback=%s " +
                "lowLatency=%b error=%s",
            s.clean, s.elapsedS, s.periods, s.profiles, s.shifts, s.driftMin, s.driftMax, s.underruns,
            s.overflowBlocks, s.silentBlocks, s.clippedSamples, s.directIndex, s.directGainDb, s.directGainMinDb, s.directGainMaxDb,
            s.inputPeakDbfs, s.noiseDb,
            s.nearestM?.let { String.format(Locale.ROOT, "%.3fm@%.1fdB", it, s.nearestDb) } ?: "none",
            s.captureRateHz?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "unknown",
            s.playbackRateHz?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "unknown",
            c?.channel?.label, c?.source?.label, c?.playback?.label, c?.lowLatency ?: false, s.error ?: "none",
        )
    }
}
