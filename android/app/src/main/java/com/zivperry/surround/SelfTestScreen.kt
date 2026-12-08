package com.zivperry.surround

import android.os.Build
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zivperry.surround.core.SelfTest
import com.zivperry.surround.core.SelfTestReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "Surround"

/**
 * Runs the core's self-test on the phone and shows the result. The digest must equal the one
 * that `surround selftest` prints on the computer: both run the same code on the same input.
 */
@Composable
fun SelfTestScreen(modifier: Modifier = Modifier) {
    val report by produceState<SelfTestReport?>(initialValue = null) {
        value = withContext(Dispatchers.Default) { SelfTest.run() }.also { logReport(it) }
    }
    SelfTestContent(report, modifier)
}

@Composable
fun SelfTestContent(report: SelfTestReport?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Surround", style = MaterialTheme.typography.headlineMedium)
        Text("Core self-test", style = MaterialTheme.typography.titleMedium)

        if (report == null) {
            Text("Running…")
            return@Column
        }

        for (check in report.checks) {
            Row {
                Text(
                    text = if (check.passed) "PASS" else "FAIL",
                    color = if (check.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(56.dp),
                )
                Column {
                    Text(check.name)
                    Text(
                        check.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        val passed = report.checks.count { it.passed }
        Text("$passed of ${report.checks.size} checks passed", fontWeight = FontWeight.Bold)
        Text("digest  ${report.digest}", fontFamily = FontFamily.Monospace)
        Text(
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun logReport(report: SelfTestReport) {
    for (check in report.checks) {
        Log.i(TAG, "selftest ${if (check.passed) "PASS" else "FAIL"} ${check.name}: ${check.detail}")
    }
    Log.i(TAG, "selftest digest=${report.digest} passed=${report.passed} device=${Build.MANUFACTURER} ${Build.MODEL}")
}
