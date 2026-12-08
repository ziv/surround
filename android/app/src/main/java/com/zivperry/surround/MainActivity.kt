package com.zivperry.surround

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.zivperry.surround.audio.CaptureSource
import com.zivperry.surround.audio.DiagnosticConfig
import com.zivperry.surround.audio.DiagnosticSession
import com.zivperry.surround.audio.OutputChannel
import com.zivperry.surround.audio.PlaybackMode
import com.zivperry.surround.core.Check
import com.zivperry.surround.core.SelfTestReport
import com.zivperry.surround.ui.theme.SurroundTheme

class MainActivity : ComponentActivity() {
    private lateinit var session: DiagnosticSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        session = DiagnosticSession(applicationContext)
        val autoRun = if (savedInstanceState == null) autoRunFrom(intent) else null
        setContent {
            SurroundTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    var page by remember { mutableStateOf(Page.AUDIO) }
                    Column(modifier = Modifier.padding(innerPadding)) {
                        Row(
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (p in Page.entries) {
                                FilterChip(selected = page == p, onClick = { page = p }, label = { Text(p.title) })
                            }
                        }
                        when (page) {
                            Page.AUDIO -> DiagnosticScreen(session, autoRun)
                            Page.SELF_TEST -> SelfTestScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        session.stop()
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
    private fun autoRunFrom(intent: Intent?): DiagnosticConfig? {
        if (intent?.getStringExtra("run") != "diag") return null
        val base = DiagnosticConfig()
        return base.copy(
            seconds = intent.getIntExtra("seconds", 60),
            channel = when (intent.getStringExtra("channel")) {
                "left" -> OutputChannel.LEFT
                "both" -> OutputChannel.BOTH
                "right" -> OutputChannel.RIGHT
                else -> base.channel
            },
            source = when (intent.getStringExtra("source")) {
                "voice" -> CaptureSource.VOICE_RECOGNITION
                "camcorder" -> CaptureSource.CAMCORDER
                "mic" -> CaptureSource.MIC
                "default" -> CaptureSource.DEFAULT
                "unprocessed" -> CaptureSource.UNPROCESSED
                else -> base.source
            },
            playback = if (intent.getStringExtra("playback") == "stream") PlaybackMode.STREAM else PlaybackMode.STATIC_LOOP,
            lowLatency = intent.getBooleanExtra("lowLatency", false),
            floatCapture = intent.getBooleanExtra("float", true),
            mediaVolumeIndex = intent.getIntExtra("volume", DiagnosticConfig.DEFAULT_VOLUME_INDEX),
        )
    }
}

private enum class Page(val title: String) { AUDIO("Audio"), SELF_TEST("Self-test") }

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
