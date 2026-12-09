package com.zivperry.surround

import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.zivperry.surround.audio.CaptureSource
import com.zivperry.surround.audio.OutputChannel
import com.zivperry.surround.core.ExperimentInfo
import com.zivperry.surround.core.SignalKind
import com.zivperry.surround.core.SignalSpec
import com.zivperry.surround.recording.RecorderSession
import com.zivperry.surround.recording.RecorderState
import com.zivperry.surround.recording.RecordingRequest
import java.util.Locale

/**
 * What the experimenter typed, kept as text so that a half-typed number survives. It is saved on
 * every change: the next recording starts from the last one's settings.
 */
class RecordForm(private val values: Map<String, String> = emptyMap()) {
    operator fun get(key: String): String = values[key] ?: DEFAULTS[key] ?: ""

    fun with(key: String, value: String) = RecordForm(values + (key to value))

    fun save(context: Context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit {
            clear()
            for ((k, v) in values) putString(k, v)
        }
    }

    /** The request that these entries describe, or a message that names the entry that is wrong. */
    fun toRequest(): Result<RecordingRequest> = runCatching {
        fun number(key: String, label: String): Double =
            this[key].trim().toDoubleOrNull() ?: throw IllegalArgumentException("$label is not a number")

        fun optional(key: String, label: String): Double? =
            if (this[key].isBlank()) null else number(key, label)

        fun whole(key: String, label: String): Int =
            this[key].trim().toIntOrNull() ?: throw IllegalArgumentException("$label is not a whole number")

        val kind = SignalKind.valueOf(this[KIND])
        val period = whole(PERIOD, "the period")
        val rate = whole(RATE, "the sample rate")
        val amplitude = number(AMPLITUDE, "the amplitude")
        require(amplitude <= 0.0) { "the amplitude is above full scale" }
        val spec = when (kind) {
            SignalKind.SILENCE -> SignalSpec(kind = kind, periodSamples = period)
            SignalKind.TONE -> SignalSpec(
                kind = kind, f0Hz = number(F0, "the frequency"), durationS = period.toDouble() / rate,
                periodSamples = period, amplitudeDbfs = amplitude,
            )
            else -> SignalSpec(
                kind = kind, f0Hz = number(F0, "the start frequency"), f1Hz = number(F1, "the end frequency"),
                durationS = number(DURATION_MS, "the duration") / 1000.0, periodSamples = period,
                amplitudeDbfs = amplitude,
            )
        }
        RecordingRequest(
            experiment = ExperimentInfo(
                id = this[ID].trim(),
                site = this[SITE].trim(),
                target = this[TARGET].trim(),
                trueDistanceM = optional(DISTANCE, "the true distance"),
                distanceMethod = this[METHOD].trim(),
                tiltDeg = optional(TILT, "the tilt"),
                grip = this[GRIP].trim(),
                temperatureC = optional(TEMPERATURE, "the temperature"),
                set = this[SET],
                walking = this[WALKING] == "true",
                note = this[NOTE].trim(),
            ),
            spec = spec,
            sampleRate = rate,
            source = CaptureSource.valueOf(this[SOURCE]),
            channel = OutputChannel.valueOf(this[CHANNEL]),
            mediaVolumeIndex = if (this[VOLUME].isBlank()) null else whole(VOLUME, "the media volume"),
            seconds = if (this[SECONDS].isBlank()) null else whole(SECONDS, "the length"),
            vibrateAtMs = if (this[CLOCK_CHECK] == "true") CLOCK_CHECK_AT_MS else null,
        )
    }

    companion object {
        private const val STORE = "record_form"
        const val CLOCK_CHECK_AT_MS = 3000

        const val KIND = "kind"
        const val F0 = "f0_hz"
        const val F1 = "f1_hz"
        const val DURATION_MS = "duration_ms"
        const val PERIOD = "period_samples"
        const val AMPLITUDE = "amplitude_dbfs"
        const val RATE = "sample_rate"
        const val CHANNEL = "channel"
        const val SOURCE = "source"
        const val VOLUME = "media_volume"
        const val SECONDS = "seconds"
        const val CLOCK_CHECK = "clock_check"
        const val ID = "id"
        const val SITE = "site"
        const val TARGET = "target"
        const val DISTANCE = "true_distance_m"
        const val METHOD = "distance_method"
        const val TILT = "tilt_deg"
        const val GRIP = "grip"
        const val TEMPERATURE = "temperature_c"
        const val SET = "set"
        const val WALKING = "walking"
        const val NOTE = "note"

        private val prototype = SignalSpec.PROTOTYPE
        private val DEFAULTS = mapOf(
            KIND to prototype.kind.name,
            F0 to "10000",
            F1 to "18000",
            DURATION_MS to "30",
            PERIOD to prototype.periodSamples.toString(),
            AMPLITUDE to String.format(Locale.ROOT, "%.2f", prototype.amplitudeDbfs),
            RATE to "48000",
            CHANNEL to OutputChannel.RIGHT.name,
            SOURCE to CaptureSource.UNPROCESSED.name,
            VOLUME to "10",
            SECONDS to "60",
            CLOCK_CHECK to "false",
            SET to "development",
            WALKING to "false",
        )

        fun load(context: Context): RecordForm {
            val stored = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).all
            return RecordForm(stored.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap())
        }
    }
}

/**
 * The recorder. The signal and the ground truth are entered first; the form locks when the
 * recording starts, so nothing measured can influence what is written down as true.
 * [autoRun], if given, starts once without a tap, so a recording can be scripted over USB.
 */
@Composable
fun RecordScreen(session: RecorderSession, autoRun: RecordingRequest?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by session.state.collectAsState()
    var form by remember { mutableStateOf(RecordForm.load(context)) }
    var formError by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<RecordingRequest?>(null) }
    val open = !state.running

    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val waiting = pending
        pending = null
        if (granted && waiting != null) session.start(waiting)
    }
    fun start(request: RecordingRequest) {
        if (session.hasMicrophonePermission()) {
            session.start(request)
        } else {
            pending = request
            askPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    fun set(key: String, value: String) {
        form = form.with(key, value)
        form.save(context)
        formError = null
    }

    LaunchedEffect(autoRun) { if (autoRun != null) start(autoRun) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Record", style = MaterialTheme.typography.titleMedium)
        Text(
            "Stores the raw microphone samples, the samples that were played, the motion sensors and the " +
                "metadata. Enter the ground truth before recording; the form locks when the recording starts.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.running) {
                Button(onClick = { session.stop() }) { Text("Stop") }
            } else {
                Button(onClick = {
                    form.toRequest().fold(onSuccess = { start(it) }, onFailure = { formError = it.message })
                }) { Text("Record") }
            }
        }
        formError?.let { Text("Cannot record: $it", color = MaterialTheme.colorScheme.error) }
        state.error?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error) }
        if (state.running || state.finished) RecorderReadout(state)

        Text("Experiment", style = MaterialTheme.typography.titleSmall)
        Field("Experiment id, for example E1.2", form[RecordForm.ID], open) { set(RecordForm.ID, it) }
        Field("Site", form[RecordForm.SITE], open) { set(RecordForm.SITE, it) }
        Field("Target", form[RecordForm.TARGET], open) { set(RecordForm.TARGET, it) }
        Halves(
            { m -> Field("True distance, m", form[RecordForm.DISTANCE], open, m, true) { set(RecordForm.DISTANCE, it) } },
            { m -> Field("Measured with", form[RecordForm.METHOD], open, m) { set(RecordForm.METHOD, it) } },
        )
        Halves(
            { m -> Field("Tilt, degrees", form[RecordForm.TILT], open, m, true) { set(RecordForm.TILT, it) } },
            { m -> Field("Temperature, °C", form[RecordForm.TEMPERATURE], open, m, true) { set(RecordForm.TEMPERATURE, it) } },
        )
        Field("Grip", form[RecordForm.GRIP], open) { set(RecordForm.GRIP, it) }
        Field("Note", form[RecordForm.NOTE], open) { set(RecordForm.NOTE, it) }
        Choice("Set", listOf("development", "held-out"), form[RecordForm.SET], { it }, open) { set(RecordForm.SET, it) }
        Toggle(
            "Walking or outdoor recording", "Removes everything below 6 kHz before storage, so no speech is kept.",
            form[RecordForm.WALKING] == "true", open,
        ) { set(RecordForm.WALKING, it.toString()) }

        Text("Signal", style = MaterialTheme.typography.titleSmall)
        val kind = SignalKind.valueOf(form[RecordForm.KIND])
        Choice("Kind", SignalKind.entries, kind, { it.name.lowercase() }, open) { set(RecordForm.KIND, it.name) }
        if (kind != SignalKind.SILENCE) {
            Halves(
                { m ->
                    Field(if (kind == SignalKind.TONE) "Frequency, Hz" else "From, Hz", form[RecordForm.F0], open, m, true) {
                        set(RecordForm.F0, it)
                    }
                },
                { m ->
                    if (kind != SignalKind.TONE) Field("To, Hz", form[RecordForm.F1], open, m, true) { set(RecordForm.F1, it) }
                },
            )
        }
        Halves(
            { m ->
                if (kind == SignalKind.CHIRP || kind == SignalKind.SWEEP) {
                    Field("Duration, ms", form[RecordForm.DURATION_MS], open, m, true) { set(RecordForm.DURATION_MS, it) }
                }
            },
            { m -> Field("Period, samples", form[RecordForm.PERIOD], open, m, true) { set(RecordForm.PERIOD, it) } },
        )
        Halves(
            { m -> Field("Amplitude, dBFS", form[RecordForm.AMPLITUDE], open, m, true) { set(RecordForm.AMPLITUDE, it) } },
            { m -> Field("Media volume, index", form[RecordForm.VOLUME], open, m, true) { set(RecordForm.VOLUME, it) } },
        )
        Choice("Sample rate", listOf("44100", "48000", "96000"), form[RecordForm.RATE], { "$it Hz" }, open) {
            set(RecordForm.RATE, it)
        }
        Choice(
            "Loudspeaker", OutputChannel.entries, OutputChannel.valueOf(form[RecordForm.CHANNEL]), { it.label }, open,
        ) { set(RecordForm.CHANNEL, it.name) }
        Choice(
            "Source", CaptureSource.entries, CaptureSource.valueOf(form[RecordForm.SOURCE]), { it.label }, open,
        ) { set(RecordForm.SOURCE, it.name) }
        Field("Length, seconds (empty: until stopped)", form[RecordForm.SECONDS], open, number = true) {
            set(RecordForm.SECONDS, it)
        }
        Toggle(
            "Clock check", "One short vibration three seconds in. The microphone and the accelerometer both " +
                "register it, which shows whether audio and motion share a clock.",
            form[RecordForm.CLOCK_CHECK] == "true", open,
        ) { set(RecordForm.CLOCK_CHECK, it.toString()) }
    }
}

@Composable
private fun RecorderReadout(s: RecorderState) {
    val void = s.voidReasons.isNotEmpty() || s.error != null
    val verdict = when {
        s.running -> if (s.shifts > 0 || s.overflowBlocks > 0 || s.silentBlocks > 0) "Recording, already void" else "Recording"
        void -> "Void: do not use this recording"
        else -> "Good recording"
    }
    val bad = void || (s.running && verdict != "Recording")
    Text(verdict, fontWeight = FontWeight.Bold, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    for (reason in s.voidReasons) Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    for (warning in s.warnings) Text("Note: $warning", style = MaterialTheme.typography.bodySmall)
    s.id?.let { Line("recording", it) }
    Line("time", "${num(s.elapsedS, 1)} s, ${s.frames} frames")
    Line("shifts", "${s.shifts}")
    Line("drift", "${num(s.drift, 3)} samples")
    Line("dropped", "${s.overflowBlocks} blocks")
    Line("silenced", "${s.silentBlocks} blocks")
    Line("clipped", "${s.clippedSamples} samples")
    Line("direct path", "${num(s.directGainDb, 1)} dB")
    Line("input peak", "${num(s.inputPeakDbfs, 1)} dBFS")
    Line("motion", "${s.motionEvents} events")
    RangeReadout(s)
}

/**
 * What the frozen prototype estimator makes of the echoes: ping by ping while recording, and the
 * median over the recording once it has ended. The true distance was entered before the start,
 * so showing the difference here cannot influence it.
 */
@Composable
private fun RangeReadout(s: RecorderState) {
    if (s.running) {
        if (s.rangePings == 0) return
        Line("range now", s.rangeNowM?.let { "${num(it, 3)} m" } ?: "nothing within 1 m")
        Line("range found", "in ${s.rangeFound} of ${s.rangePings} pings")
        return
    }
    // A void recording has no result: nothing may be read from it.
    if (s.voidReasons.isNotEmpty() || s.error != null) return
    val range = s.range ?: return
    val distance = range.distanceM
    Line(
        "range",
        if (distance == null) {
            "nothing within 1 m (${range.found} of ${range.pings} pings found something)"
        } else {
            "${num(distance, 3)} m, median of ${range.found} of ${range.pings} pings"
        },
    )
    if (distance != null && s.trueDistanceM != null) {
        Line("true distance", "${num(s.trueDistanceM, 3)} m, error ${String.format(Locale.ROOT, "%+.1f", (distance - s.trueDistanceM) * 100)} cm")
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    number: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = modifier.fillMaxWidth(),
    )
}

/** Two fields side by side, each given half of the width. */
@Composable
private fun Halves(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        first(Modifier.weight(1f))
        second(Modifier.weight(1f))
    }
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
