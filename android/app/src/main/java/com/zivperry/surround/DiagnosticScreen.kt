package com.zivperry.surround

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zivperry.surround.audio.CaptureSource
import com.zivperry.surround.audio.DiagnosticConfig
import com.zivperry.surround.audio.DiagnosticSession
import com.zivperry.surround.audio.DiagnosticState
import com.zivperry.surround.audio.OutputChannel
import com.zivperry.surround.audio.PlaybackMode
import java.util.Locale

/**
 * The audio diagnostic of milestone M2: plays the prototype chirp, captures it, and shows
 * whether a single sample was lost. [autoRun], if given, starts once without a tap, so a run
 * can be scripted over USB.
 */
@Composable
fun DiagnosticScreen(session: DiagnosticSession, autoRun: DiagnosticConfig?, modifier: Modifier = Modifier) {
    val state by session.state.collectAsState()
    var config by remember { mutableStateOf(autoRun ?: DiagnosticConfig()) }
    var pending by remember { mutableStateOf<DiagnosticConfig?>(null) }

    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val waiting = pending
        pending = null
        if (granted && waiting != null) session.start(waiting)
    }
    fun start(c: DiagnosticConfig) {
        if (session.hasMicrophonePermission()) {
            session.start(c)
        } else {
            pending = c
            askPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(autoRun) { if (autoRun != null) start(autoRun) }
    LocalView.current.keepScreenOn = state.running

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Audio diagnostic", style = MaterialTheme.typography.titleMedium)
        Text(
            "Plays the 10–18 kHz prototype chirp and checks that no sample is lost.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Choice("Loudspeaker", OutputChannel.entries, config.channel, { it.label }, !state.running) {
            config = config.copy(channel = it)
        }
        Choice("Source", CaptureSource.entries, config.source, { it.label }, !state.running) {
            config = config.copy(source = it)
        }
        Choice("Playback", PlaybackMode.entries, config.playback, { it.label }, !state.running) {
            config = config.copy(playback = it)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.running) {
                Button(onClick = { session.stop() }) { Text("Stop") }
            } else {
                Button(onClick = { start(config.copy(seconds = 60)) }) { Text("Run 60 s") }
                OutlinedButton(onClick = { start(config.copy(seconds = null)) }) { Text("Run until stopped") }
            }
        }

        state.error?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error) }
        if (state.running || state.finished) Readout(state)

        state.grant?.let { grant ->
            Text("What the phone granted", style = MaterialTheme.typography.titleSmall)
            for ((label, value) in grant.lines()) Line(label, value)
        }
    }
}

@Composable
private fun <T> Choice(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    Column {
        Text(title, style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (option in options) {
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(label(option)) },
                    enabled = enabled,
                )
            }
        }
    }
}

@Composable
private fun Readout(s: DiagnosticState) {
    val verdict = when {
        s.running -> "Running"
        s.clean -> "Clean: no sample lost"
        else -> "Not clean"
    }
    Text(
        verdict,
        fontWeight = FontWeight.Bold,
        color = if (!s.running && !s.clean) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
    Line("time", "${num(s.elapsedS, 1)} s, ${s.periods} pings")
    Line("shifts", "${s.shifts}")
    Line("drift", "${num(s.driftMin, 3)} to ${num(s.driftMax, 3)} samples")
    Line("underruns", "${s.underruns}")
    Line("overflow", "${s.overflowBlocks} blocks")
    Line("silenced", "${s.silentBlocks} blocks")
    Line("clipped", "${s.clippedSamples} samples")
    Line("direct path", "${num(s.directGainDb, 1)} dB at sample ${s.directIndex}")
    Line("direct range", "${num(s.directGainMinDb, 2)} to ${num(s.directGainMaxDb, 2)} dB")
    Line("input peak", "${num(s.inputPeakDbfs, 1)} dBFS")
    Line("noise", "${num(s.noiseDb, 1)} dB")
    Line("nearest echo", s.nearestM?.let { "${num(it, 3)} m at ${num(s.nearestDb ?: Double.NaN, 1)} dB" } ?: "none within 1 m")
    Line("capture rate", s.captureRateHz?.let { "${num(it, 2)} Hz" } ?: "not reported")
    Line("playback rate", s.playbackRateHz?.let { "${num(it, 2)} Hz" } ?: "not reported")
}

@Composable
private fun Line(label: String, value: String) {
    Row {
        Text(
            label,
            modifier = Modifier.width(112.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

private fun num(v: Double, digits: Int): String =
    if (v.isNaN()) "–" else String.format(Locale.ROOT, "%.${digits}f", v)
