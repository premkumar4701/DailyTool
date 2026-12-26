package io.github.premkumar4701.dailytool.ui.spikelab.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadDeliveryState

/**
 * Displays Play Asset Delivery pack status, POSIX mmap verification, and direct GGUF loading controls.
 */
@Composable
fun PadStatusSection(
    packName: String,
    padState: PadDeliveryState,
    mmapProbeSummary: String,
    isBusy: Boolean,
    onCheckLocation: () -> Unit,
    onFetchPack: () -> Unit,
    onCancelPack: () -> Unit = {},
    onConfirmDialog: () -> Unit,
    onVerifyMmap: (String) -> Unit,
    onLoadGgufFromPad: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Asset Pack: $packName (fast-follow)",
                fontWeight = FontWeight.SemiBold
            )

            when (padState) {
                PadDeliveryState.Idle,
                PadDeliveryState.Checking -> {
                    Text(
                        text = "Checking Play Asset Delivery pack location...",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                is PadDeliveryState.Downloading -> {
                    Text(
                        text = "Status: ${padState.statusLabel} (${padState.bytesDownloaded / 1024} / ${padState.totalBytes / 1024} KB)",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    LinearProgressIndicator(
                        progress = { padState.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = onCancelPack, enabled = !isBusy) {
                        Text("Cancel Download")
                    }
                }

                is PadDeliveryState.NeedsConfirmation -> {
                    Text(
                        text = padState.message,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Button(onClick = onConfirmDialog, enabled = !isBusy) {
                        Text("Confirm Download")
                    }
                }

                is PadDeliveryState.Canceled -> {
                    Text(
                        text = padState.message,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                is PadDeliveryState.NotAvailable -> {
                    Text(
                        text = padState.reason,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                is PadDeliveryState.Error -> {
                    Text(
                        text = padState.message,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                is PadDeliveryState.Ready -> {
                    Text(
                        text = padState.inspection.diagnosticMessage,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onCheckLocation,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Check Location")
                }
                OutlinedButton(
                    onClick = onFetchPack,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Fetch Pack")
                }
            }

            if (padState is PadDeliveryState.Ready) {
                val targetFile = padState.inspection.preferredMmapTarget
                val firstGguf = padState.inspection.ggufFiles.firstOrNull()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { targetFile?.let { onVerifyMmap(it.absolutePath) } },
                        enabled = !isBusy && targetFile != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Verify POSIX mmap()")
                    }
                    Button(
                        onClick = { firstGguf?.let { onLoadGgufFromPad(it.absolutePath) } },
                        enabled = !isBusy && firstGguf != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Load PAD .gguf")
                    }
                }
            }

            if (mmapProbeSummary.isNotBlank()) {
                HorizontalDivider()
                Text(
                    text = mmapProbeSummary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
