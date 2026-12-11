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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * UI section for Spike 5 / 5b: GBNF tool-calling gate (held-out + original),
 * repack ON vs OFF + KV eviction cost, and combined LLM + 12 MP Passport in the same process.
 */
@Composable
fun ToolCallingSpikeSection(
    isBusy: Boolean,
    selectedEvictMode: String,
    repackEnabled: Boolean,
    q3Available: Boolean,
    q4Available: Boolean,
    reportText: String,
    onSelectEvictMode: (String) -> Unit,
    onToggleRepack: (Boolean) -> Unit,
    onRunHeldOutAndOrig: () -> Unit,
    onRunRepackAndEviction: () -> Unit,
    onRunCombinedQ4: () -> Unit,
    onRunCombinedQ3: () -> Unit,
    onRunSealed5c: () -> Unit = {},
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
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Models staged: Q3_K_M=$q3Available | Q4_K_M=$q4Available",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
                Button(
                    onClick = onRunSealed5c,
                    enabled = !isBusy && q3Available && q4Available,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isBusy) "Running..." else "Run 5c: Sealed 29 (Q4 & Q3, repack=OFF)")
                }
                Button(
                    onClick = onRunHeldOutAndOrig,
                    enabled = !isBusy && q3Available && q4Available,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isBusy) "Running..." else "Run 5b.1-2: Held-Out + Orig (Q3 & Q4)")
                }
                OutlinedButton(
                    onClick = onRunRepackAndEviction,
                    enabled = !isBusy && q4Available,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Run 5b.4-5: Repack ON/OFF & Evict Cost")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(
                        checked = repackEnabled,
                        onCheckedChange = onToggleRepack,
                        enabled = !isBusy
                    )
                    Text("Enable Weight Repacking (use_extra_bufts)", fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("NONE", "CLEAR_KV", "FREE_CTX").forEach { mode ->
                        FilterChip(
                            selected = selectedEvictMode == mode,
                            onClick = { onSelectEvictMode(mode) },
                            enabled = !isBusy,
                            label = { Text(mode) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRunCombinedQ4,
                        enabled = !isBusy && q4Available,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Combined Q4+12MP")
                    }
                    OutlinedButton(
                        onClick = onRunCombinedQ3,
                        enabled = !isBusy && q3Available,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Combined Q3+12MP")
                    }
                }
            }
        }

        if (reportText.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = reportText,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
