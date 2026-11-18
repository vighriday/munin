package app.munin.diagnostic

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Debug-only control to arm diagnostic capture. Renders NOTHING in a release build (the ViewModel's
 * [DiagnosticControlViewModel.isAvailable] is false), so a real user never sees it. When armed it
 * shows a loud banner making clear only STRUCTURE is captured, never text.
 */
@Composable
fun DiagnosticBar(viewModel: DiagnosticControlViewModel = hiltViewModel()) {
    if (!viewModel.isAvailable) return
    val remaining by viewModel.armedRemaining.collectAsStateWithLifecycle()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            if (remaining > 0) {
                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            } else {
                CardDefaults.cardColors()
            },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (remaining > 0) {
                Text("DIAGNOSTIC — structure only, no text", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Dumping the next $remaining screens' view-ids. Open the surfaces you want proven.",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = viewModel::disarm) { Text("Stop") }
            } else {
                Text("Diagnostic capture (debug)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Dump the redacted structure of the next 10 screens to prove the surface gate.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = viewModel::arm) { Text("Arm") }
            }
        }
    }
}
