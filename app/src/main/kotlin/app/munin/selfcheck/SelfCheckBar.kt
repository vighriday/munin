package app.munin.selfcheck

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Debug-only on-device self-checks. Renders NOTHING in a release build. Runs the real-SQLCipher /
 * real-Keystore invariants (otherwise only in the instrumented suite, which a locked device's Play
 * verifier blocks from sideloading) through the normal app APK, and shows PASS/FAIL per check.
 */
@Composable
fun SelfCheckBar(viewModel: SelfCheckViewModel = hiltViewModel()) {
    if (!viewModel.isAvailable) return
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("On-device self-checks (debug)", style = MaterialTheme.typography.titleSmall)
            Text(
                "Real SQLCipher + Keystore invariants, run through the app (no test APK needed).",
                style = MaterialTheme.typography.bodySmall,
            )

            state.results.forEach { r ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(if (r.passed) "PASS" else "FAIL", fontFamily = FontFamily.Monospace)
                    Column {
                        Text(r.name, style = MaterialTheme.typography.bodyMedium)
                        Text(r.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (state.results.isNotEmpty()) {
                Text(
                    if (state.allPassed) "All checks passed" else "Some checks FAILED",
                    style = MaterialTheme.typography.titleSmall,
                )
            }

            Button(onClick = viewModel::run, enabled = !state.running) {
                Text(if (state.running) "Running…" else "Run self-checks")
            }
        }
    }
}
