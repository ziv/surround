package com.zivperry.surround

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.zivperry.surround.audio.CaptureSource
import com.zivperry.surround.audio.DiagnosticConfig
import com.zivperry.surround.audio.DiagnosticSession
import com.zivperry.surround.audio.OutputChannel
import com.zivperry.surround.audio.PlaybackMode
import com.zivperry.surround.core.Check
import com.zivperry.surround.core.ExperimentInfo
import com.zivperry.surround.core.SelfTestReport
import com.zivperry.surround.core.SignalKind
import com.zivperry.surround.core.SignalSpec
import com.zivperry.surround.recording.RecorderSession
import com.zivperry.surround.recording.RecordingRequest
import com.zivperry.surround.ui.theme.SurroundTheme

class MainActivity : ComponentActivity() {
    private lateinit var diagnostic: DiagnosticSession
    private lateinit var recorder: RecorderSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        diagnostic = DiagnosticSession(applicationContext)
        recorder = RecorderSession(applicationContext)
        val fresh = savedInstanceState == null
        val autoDiagnostic = if (fresh) diagnosticFrom(intent) else null
        val autoRecording = if (fresh) recordingFrom(intent) else null
        setContent {
            SurroundTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    var page by remember { mutableStateOf(if (autoRecording != null) Page.RECORD else Page.AUDIO) }
                    val diagnosticState by diagnostic.state.collectAsState()
                    val recorderState by recorder.state.collectAsState()
                    // Android replaces the microphone signal with zeros a few seconds after the screen goes off.
                    LocalView.current.keepScreenOn = diagnosticState.running || recorderState.running
                    Column(modifier = Modifier.padding(innerPadding)) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 16.dp, top = 8.dp, end = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (p in Page.entries) {
                                FilterChip(selected = page == p, onClick = { page = p }, label = { Text(p.title) })
                            }
                        }
                        when (page) {
                            Page.AUDIO -> DiagnosticScreen(diagnostic, autoDiagnostic)
                            Page.RECORD -> RecordScreen(recorder, autoRecording)
                            Page.RECORDINGS -> RecordingsScreen(recorder)
                            Page.SELF_TEST -> SelfTestScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        diagnostic.stop()
        recorder.stop()
        super.onDestroy()
    }

    /**
     * A scripted run, started over USB without touching the phone:
     *
     *     adb shell am start -S -n com.zivperry.surround/.MainActivity --es run diag --ei seconds 60
     *
     * Optional extras: channel (left, right, both), source (unprocessed, voice, camcorder, mic,
     * default), playback (static, stream), lowLatency (true, false), float (true, false) and
     * volume (media volume index). The result is one "diag done" line in the log.
     */
    private fun diagnosticFrom(intent: Intent?): DiagnosticConfig? {
        if (intent?.getStringExtra("run") != "diag") return null
        val base = DiagnosticConfig()
        return base.copy(
            seconds = intent.getIntExtra("seconds", 60),
            channel = channelFrom(intent, base.channel),
            source = sourceFrom(intent, base.source),
            playback = playbackFrom(intent),
            lowLatency = intent.getBooleanExtra("lowLatency", false),
            floatCapture = intent.getBooleanExtra("float", true),
            mediaVolumeIndex = intent.getIntExtra("volume", DiagnosticConfig.DEFAULT_VOLUME_INDEX),
        )
    }

    /**
     * A scripted recording:
     *
     *     adb shell am start -S -n com.zivperry.surround/.MainActivity --es run record --ei seconds 60 --es experiment M3
     *
     * Takes the extras of the diagnostic run, and: experiment (id), note, target, distance (true
     * distance in metres), walking (true applies the privacy filter), signal (chirp, silence) and
     * vibrateAtMs (one vibration pulse that long after the start, for the clock check). The result
     * is one "rec done" line in the log.
     */
    private fun recordingFrom(intent: Intent?): RecordingRequest? {
        if (intent?.getStringExtra("run") != "record") return null
        val base = RecordingRequest()
        return base.copy(
            experiment = ExperimentInfo(
                id = intent.getStringExtra("experiment") ?: "scripted",
                target = intent.getStringExtra("target") ?: "",
                trueDistanceM = intent.getFloatExtra("distance", Float.NaN).takeUnless { it.isNaN() }?.toDouble(),
                walking = intent.getBooleanExtra("walking", false),
                note = intent.getStringExtra("note") ?: "",
            ),
            spec = when (intent.getStringExtra("signal")) {
                "silence" -> SignalSpec(kind = SignalKind.SILENCE, periodSamples = base.spec.periodSamples)
                else -> base.spec
            },
            seconds = intent.getIntExtra("seconds", 60),
            channel = channelFrom(intent, base.channel),
            source = sourceFrom(intent, base.source),
            playback = playbackFrom(intent),
            lowLatency = intent.getBooleanExtra("lowLatency", false),
            floatCapture = intent.getBooleanExtra("float", true),
            mediaVolumeIndex = intent.getIntExtra("volume", DiagnosticConfig.DEFAULT_VOLUME_INDEX),
            vibrateAtMs = intent.getIntExtra("vibrateAtMs", -1).takeIf { it >= 0 },
        )
    }

    private fun channelFrom(intent: Intent, fallback: OutputChannel) = when (intent.getStringExtra("channel")) {
        "left" -> OutputChannel.LEFT
        "both" -> OutputChannel.BOTH
        "right" -> OutputChannel.RIGHT
        else -> fallback
    }

    private fun sourceFrom(intent: Intent, fallback: CaptureSource) = when (intent.getStringExtra("source")) {
        "voice" -> CaptureSource.VOICE_RECOGNITION
        "camcorder" -> CaptureSource.CAMCORDER
        "mic" -> CaptureSource.MIC
        "default" -> CaptureSource.DEFAULT
        "unprocessed" -> CaptureSource.UNPROCESSED
        else -> fallback
    }

    private fun playbackFrom(intent: Intent) =
        if (intent.getStringExtra("playback") == "stream") PlaybackMode.STREAM else PlaybackMode.STATIC_LOOP
}

private enum class Page(val title: String) {
    AUDIO("Audio"), RECORD("Record"), RECORDINGS("Recordings"), SELF_TEST("Self-test")
}

@Preview(showBackground = true)
@Composable
fun SelfTestPreview() {
    SurroundTheme {
        SelfTestContent(
            SelfTestReport(
                checks = listOf(
                    Check("fft: matches the direct transform", true, "largest difference 1.1e-15"),
                    Check("range: wall at 0.5002 m within 2 mm", false, "nothing found"),
                ),
                digest = "0123456789abcdef",
            ),
        )
    }
}
