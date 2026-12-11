package io.github.premkumar4701.dailytool.ui.spikelab.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.premkumar4701.dailytool.spike4.Spike4Report

/**
 * UI panel for Spike 4: SQLite FTS5 verification, 100-page benchmark, hard cases, and Room check.
 */
@Composable
fun Fts5SpikeSection(
    isBusy: Boolean,
    report: Spike4Report?,
    customQuery: String,
    useNormalizedAmounts: Boolean,
    customQueryResult: String,
    onCustomQueryChange: (String) -> Unit,
    onToggleNormalizedAmounts: (Boolean) -> Unit,
    onRunSuite: () -> Unit,
    onRunCustomQuery: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Requery SQLite 3.49.0 + FTS5 + Room Compatibility",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Button(
                    onClick = onRunSuite,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isBusy) "Running Spike 4 Suite..." else "Run Spike 4 FTS5 Suite")
                }
            }
        }

        if (report != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = report.formatSummary(),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Ad-hoc MATCH Query (100-page synthetic DB)",
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = customQuery,
                    onValueChange = onCustomQueryChange,
                    label = { Text("FTS5 MATCH or amount (e.g. \$10,000)") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(
                        checked = useNormalizedAmounts,
                        onCheckedChange = onToggleNormalizedAmounts,
                        enabled = !isBusy
                    )
                    Text(
                        text = "Pre-normalize amount queries (\$10,000 -> amt_usd_10000)",
                        fontSize = 12.sp
                    )
                }
                OutlinedButton(
                    onClick = onRunCustomQuery,
                    enabled = !isBusy && customQuery.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Run MATCH Query")
                }
                if (customQueryResult.isNotBlank()) {
                    Text(
                        text = customQueryResult,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
