package com.zivperry.surround

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.zivperry.surround.recording.RecorderSession
import com.zivperry.surround.recording.RecordingSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * The recordings on the phone, newest first. The usual way off the phone is `surround pull` over
 * USB; sharing a zip is for when no computer is at hand.
 */
@Composable
fun RecordingsScreen(session: RecorderSession, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by session.state.collectAsState()
    val scope = rememberCoroutineScope()
    var recordings by remember { mutableStateOf<List<RecordingSummary>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // Read again whenever a recording starts or ends.
    LaunchedEffect(state.running, state.finished) {
        recordings = withContext(Dispatchers.IO) { session.list() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Recordings", style = MaterialTheme.typography.titleMedium)
        Text(
            "Stored in ${session.root.path}. Copy them to the computer with the command-line tool: surround pull.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        error?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error) }

        val list = recordings
        when {
            list == null -> Text("Reading…", style = MaterialTheme.typography.bodySmall)
            list.isEmpty() -> Text("No recordings yet.", style = MaterialTheme.typography.bodySmall)
            else -> for (r in list) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(r.id, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        val status = when {
                            !r.complete -> "incomplete"
                            r.void -> "void"
                            else -> "good"
                        }
                        Text(
                            "$status · ${num(r.durationS, 1)} s · ${megabytes(r.bytes)}" + if (r.note.isEmpty()) "" else " · ${r.note}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (status == "good") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                    }
                    OutlinedButton(
                        enabled = busy == null && r.complete,
                        onClick = {
                            busy = r.id
                            error = null
                            scope.launch {
                                try {
                                    val zip = withContext(Dispatchers.IO) { session.zip(r) }
                                    share(context, zip)
                                } catch (e: Exception) {
                                    error = e.message ?: e.javaClass.simpleName
                                } finally {
                                    busy = null
                                }
                            }
                        },
                    ) { Text(if (busy == r.id) "Packing…" else "Share") }
                }
                HorizontalDivider()
            }
        }
    }
}

private fun share(context: Context, zip: java.io.File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", zip)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        // The receiving app may read this one file and nothing else.
        clipData = ClipData.newRawUri(zip.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share ${zip.name}"))
}

private fun megabytes(bytes: Long): String = String.format(Locale.ROOT, "%.1f MB", bytes / 1e6)
