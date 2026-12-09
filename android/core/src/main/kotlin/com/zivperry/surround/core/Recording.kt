package com.zivperry.surround.core

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Names and conventions of a recording folder. The format is described in the implementation plan. */
object RecordingFiles {
    /**
     * Schema 2 added the app's own range analysis: the files [PINGS] and [PROFILE] and the range
     * group of `meta.json`. A recording of schema 1 holds none of them and is read as before.
     */
    const val SCHEMA = 2
    const val RX = "rx.wav"
    const val TX = "tx.wav"
    const val MOTION = "motion.csv"
    const val META = "meta.json"
    const val PINGS = "pings.csv"
    const val PROFILE = "profile.csv"

    /** A folder still being written carries this suffix; it is renamed when the recording is complete. */
    const val PARTIAL_SUFFIX = ".partial"
    const val MOTION_HEADER = "t_ns,sensor,x,y,z,w"

    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm-ss'Z'").withZone(ZoneOffset.UTC)

    /** For example `2026-12-14T10-32-05Z_E1.2`. */
    fun folderName(startEpochMs: Long, experimentId: String): String {
        val safe = experimentId.trim().replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifEmpty { "untitled" }
        return "${stamp.format(Instant.ofEpochMilli(startEpochMs))}_$safe"
    }

    fun isRecording(dir: File): Boolean =
        dir.isDirectory && !dir.name.endsWith(PARTIAL_SUFFIX) && File(dir, META).isFile
}

/**
 * What the experimenter enters before the recording starts. It cannot change afterwards, so the
 * sonar result cannot influence the ground truth.
 *
 * @param set "development" or "held-out", fixed when the recording is made.
 * @param walking true for walking and outdoor recordings, which pass through the privacy filter.
 */
data class ExperimentInfo(
    val id: String = "",
    val site: String = "",
    val target: String = "",
    val trueDistanceM: Double? = null,
    val distanceMethod: String = "",
    val tiltDeg: Double? = null,
    val grip: String = "",
    val temperatureC: Double? = null,
    val set: String = "development",
    val walking: Boolean = false,
    val note: String = "",
) {
    fun toJson(): Map<String, Any?> = linkedMapOf(
        "id" to id,
        "site" to site,
        "target" to target,
        "true_distance_m" to trueDistanceM,
        "distance_method" to distanceMethod,
        "tilt_deg" to tiltDeg,
        "grip" to grip,
        "temperature_c" to temperatureC,
        "set" to set,
        "walking" to walking,
        "note" to note,
    )

    companion object {
        fun fromJson(j: Map<String, Any?>) = ExperimentInfo(
            id = j.str("id") ?: "",
            site = j.str("site") ?: "",
            target = j.str("target") ?: "",
            trueDistanceM = j.num("true_distance_m"),
            distanceMethod = j.str("distance_method") ?: "",
            tiltDeg = j.num("tilt_deg"),
            grip = j.str("grip") ?: "",
            temperatureC = j.num("temperature_c"),
            set = j.str("set") ?: "development",
            walking = j.bool("walking") ?: false,
            note = j.str("note") ?: "",
        )
    }
}

fun SignalSpec.toJson(): Map<String, Any?> = linkedMapOf(
    "kind" to kind.name.lowercase(),
    "f0_hz" to f0Hz,
    "f1_hz" to f1Hz,
    "duration_s" to durationS,
    "window" to if (kind == SignalKind.CHIRP) "hann" else "raised-cosine fades",
    "period_samples" to periodSamples,
    "amplitude_dbfs" to amplitudeDbfs,
    "repeats" to repeats,
)

fun signalSpecFromJson(j: Map<String, Any?>): SignalSpec = SignalSpec(
    kind = SignalKind.valueOf((j.str("kind") ?: "silence").uppercase()),
    f0Hz = j.num("f0_hz") ?: 0.0,
    f1Hz = j.num("f1_hz") ?: 0.0,
    durationS = j.num("duration_s") ?: 0.0,
    periodSamples = j.int("period_samples") ?: throw IllegalArgumentException("the signal has no period"),
    amplitudeDbfs = j.num("amplitude_dbfs") ?: 0.0,
    repeats = j.int("repeats") ?: 0,
)

/**
 * The integrity group of `meta.json`: what the phone counted while it recorded.
 *
 * @param framesExpected frames that the capture stream handed over for storage. [framesRecorded]
 * equals it; anything else is a fault.
 * @param warmupFrames frames at the start that analyses should skip: the loudspeaker amplifier
 * has not reached its level yet.
 * @param voidReasons why the recording must not be used; empty for a good recording.
 */
data class IntegrityRecord(
    val framesRecorded: Long,
    val framesExpected: Long,
    val periods: Int,
    val profiles: Int,
    val shifts: Int,
    val driftMin: Double,
    val driftMax: Double,
    val directIndex: Int,
    val directGainDb: Double,
    val directGainMinDb: Double,
    val directGainMaxDb: Double,
    val inputPeakDbfs: Double,
    val clippedSamples: Long,
    val overflowBlocks: Long,
    val silentBlocks: Long,
    val underruns: Int,
    val readError: Int?,
    val volumeStart: Int?,
    val volumeMin: Int?,
    val volumeMax: Int?,
    val warmupFrames: Int,
    val voidReasons: List<String>,
    val warnings: List<String>,
) {
    val isVoid: Boolean get() = voidReasons.isNotEmpty()

    fun toJson(): Map<String, Any?> = linkedMapOf(
        "void" to isVoid,
        "void_reasons" to voidReasons,
        "warnings" to warnings,
        "frames_recorded" to framesRecorded,
        "frames_expected" to framesExpected,
        "warmup_frames" to warmupFrames,
        "periods" to periods,
        "profiles" to profiles,
        "direct_path_shifts" to shifts,
        "direct_path_drift_samples" to listOf(driftMin, driftMax),
        "direct_path_index" to directIndex,
        "direct_path_gain_db" to directGainDb,
        "direct_path_gain_range_db" to listOf(directGainMinDb, directGainMaxDb),
        "input_peak_dbfs" to inputPeakDbfs,
        "clipped_samples" to clippedSamples,
        "dropped_blocks" to overflowBlocks,
        "silenced_blocks" to silentBlocks,
        "underruns" to underruns,
        "read_error" to readError,
        "media_volume_start" to volumeStart,
        "media_volume_range" to listOf(volumeMin, volumeMax),
    )

    companion object {
        fun fromJson(j: Map<String, Any?>): IntegrityRecord {
            fun pair(key: String, i: Int): Double = (j.list(key).getOrNull(i) as? Number)?.toDouble() ?: Double.NaN
            fun strings(key: String) = j.list(key).map { it.toString() }
            return IntegrityRecord(
                framesRecorded = j.long("frames_recorded") ?: 0,
                framesExpected = j.long("frames_expected") ?: 0,
                periods = j.int("periods") ?: 0,
                profiles = j.int("profiles") ?: 0,
                shifts = j.int("direct_path_shifts") ?: 0,
                driftMin = pair("direct_path_drift_samples", 0),
                driftMax = pair("direct_path_drift_samples", 1),
                directIndex = j.int("direct_path_index") ?: -1,
                directGainDb = j.num("direct_path_gain_db") ?: Double.NaN,
                directGainMinDb = pair("direct_path_gain_range_db", 0),
                directGainMaxDb = pair("direct_path_gain_range_db", 1),
                inputPeakDbfs = j.num("input_peak_dbfs") ?: Double.NaN,
                clippedSamples = j.long("clipped_samples") ?: 0,
                overflowBlocks = j.long("dropped_blocks") ?: 0,
                silentBlocks = j.long("silenced_blocks") ?: 0,
                underruns = j.int("underruns") ?: 0,
                readError = j.int("read_error"),
                volumeStart = j.int("media_volume_start"),
                volumeMin = (j.list("media_volume_range").getOrNull(0) as? Number)?.toInt(),
                volumeMax = (j.list("media_volume_range").getOrNull(1) as? Number)?.toInt(),
                warmupFrames = j.int("warmup_frames") ?: 0,
                voidReasons = strings("void_reasons"),
                warnings = strings("warnings"),
            )
        }
    }
}

/** `meta.json`, with typed access to the parts that analyses need. Everything else is in [json]. */
class RecordingMeta(val json: Map<String, Any?>) {
    val schema: Int get() = json.int("schema") ?: 0
    val id: String get() = json.str("id") ?: ""
    val startedUtc: String get() = json.str("started_utc") ?: ""
    val durationS: Double get() = json.num("duration_s") ?: Double.NaN
    val experiment: ExperimentInfo get() = ExperimentInfo.fromJson(json.obj("experiment"))
    val signal: SignalSpec get() = signalSpecFromJson(json.obj("signal"))

    /** The rate the microphone stream really ran at. */
    val sampleRate: Int get() = json.obj("input").int("granted_sample_rate") ?: 0
    val integrity: IntegrityRecord get() = IntegrityRecord.fromJson(json.obj("integrity"))
    val privacyFilter: Boolean get() = json.obj("privacy_filter").bool("applied") ?: false

    /** The range that the phone computed while it recorded, if it stored one. */
    val range: RangeSummary? get() = (json["range"] as? Map<*, *>)?.let { RangeSummary.fromJson(json.obj("range")) }

    /** Pairs of frame position in the microphone stream and boot-time clock in nanoseconds. */
    val captureTiming: List<LongArray> get() = pairs(json.obj("timing").list("capture"))
    val playbackTiming: List<LongArray> get() = pairs(json.obj("timing").list("playback"))

    /** Boot-time clock of scripted events during the recording, such as the vibration of the clock check. */
    val events: Map<String, Any?> get() = json.obj("timing").obj("events")

    private fun pairs(list: List<Any?>): List<LongArray> = list.mapNotNull { item ->
        val p = item as? List<*> ?: return@mapNotNull null
        if (p.size < 2) null else longArrayOf((p[0] as Number).toLong(), (p[1] as Number).toLong())
    }

    companion object {
        fun parse(text: String) = RecordingMeta(Json.parseObject(text))

        /**
         * Assembles `meta.json`. The groups that only describe the phone ([output], [input],
         * [device], [motion]) are passed as they are; [input] must hold `granted_sample_rate`.
         * [range] is null for a signal that gives no echo profile.
         */
        fun build(
            id: String,
            startedUtc: String,
            durationS: Double,
            experiment: ExperimentInfo,
            signal: SignalSpec,
            output: Map<String, Any?>,
            input: Map<String, Any?>,
            device: Map<String, Any?>,
            integrity: IntegrityRecord,
            captureTiming: List<LongArray>,
            playbackTiming: List<LongArray>,
            events: Map<String, Any?>,
            privacyFilter: PrivacyFilter?,
            motion: Map<String, Any?>,
            range: RangeSummary?,
        ): Map<String, Any?> = linkedMapOf(
            "schema" to RecordingFiles.SCHEMA,
            "id" to id,
            "started_utc" to startedUtc,
            "duration_s" to durationS,
            "experiment" to experiment.toJson(),
            "signal" to signal.toJson(),
            "output" to output,
            "input" to input,
            "device" to device,
            "integrity" to integrity.toJson(),
            "timing" to linkedMapOf(
                "clock" to "boot time, nanoseconds",
                "capture" to captureTiming,
                "playback" to playbackTiming,
                "events" to events,
            ),
            "privacy_filter" to linkedMapOf(
                "applied" to (privacyFilter != null),
                "kind" to if (privacyFilter != null) "linear-phase high-pass, Kaiser window, delay removed" else null,
                "cutoff_hz" to privacyFilter?.cutoffHz,
                "taps" to privacyFilter?.coefficients?.size,
            ),
            "motion" to motion,
            "range" to range?.toJson(),
        )
    }
}

class MotionEvent(val tNs: Long, val sensor: String, val values: DoubleArray)

/** A recording folder on disk. Reading is lazy: nothing is loaded until it is asked for. */
class Recording(val dir: File) {
    val metaFile = File(dir, RecordingFiles.META)
    val rxFile = File(dir, RecordingFiles.RX)
    val txFile = File(dir, RecordingFiles.TX)
    val motionFile = File(dir, RecordingFiles.MOTION)
    val pingsFile = File(dir, RecordingFiles.PINGS)
    val profileFile = File(dir, RecordingFiles.PROFILE)

    val meta: RecordingMeta by lazy { RecordingMeta.parse(metaFile.readText()) }

    fun rx(): WavData = Wav.read(rxFile)

    fun tx(): WavData = Wav.read(txFile)

    /** The phone's own range per ping period, or null if it stored none. */
    fun pings(): List<PingRange>? = if (pingsFile.isFile) RangeFiles.readPings(pingsFile) else null

    /** The phone's own mean echo profile in dB, one value per profile sample, or null if it stored none. */
    fun profile(): DoubleArray? = if (profileFile.isFile) RangeFiles.readProfile(profileFile) else null

    fun motion(): List<MotionEvent> {
        if (!motionFile.isFile) return emptyList()
        val out = ArrayList<MotionEvent>()
        motionFile.useLines { lines ->
            for (line in lines.drop(1)) {
                val f = line.split(',')
                if (f.size < 3) continue
                val t = f[0].toLongOrNull() ?: continue
                val values = DoubleArray(f.size - 2) { f[it + 2].toDoubleOrNull() ?: Double.NaN }
                out.add(MotionEvent(t, f[1], values.filterNot { it.isNaN() }.toDoubleArray()))
            }
        }
        return out
    }
}

/**
 * Maps frame positions of the microphone stream to the boot-time clock, from the timestamp pairs
 * that the phone gave during the recording. A straight line through the first and last pair is
 * exact as long as the stream's rate is constant; [maxResidualMs] says how far the pairs between
 * them fall from it.
 */
class FrameClock(pairs: List<LongArray>) {
    val valid: Boolean = pairs.size >= 2 && pairs.last()[0] > pairs.first()[0]
    private val f0 = if (valid) pairs.first()[0] else 0L
    private val t0 = if (valid) pairs.first()[1] else 0L
    private val nsPerFrame = if (valid) (pairs.last()[1] - t0).toDouble() / (pairs.last()[0] - f0) else Double.NaN

    val rateHz: Double = 1e9 / nsPerFrame
    val maxResidualMs: Double =
        if (valid) pairs.maxOf { Math.abs(nanosAt(it[0].toDouble()) - it[1]) } / 1e6 else Double.NaN

    fun nanosAt(frame: Double): Double = t0 + (frame - f0) * nsPerFrame

    fun frameAt(nanos: Double): Double = f0 + (nanos - t0) / nsPerFrame
}
