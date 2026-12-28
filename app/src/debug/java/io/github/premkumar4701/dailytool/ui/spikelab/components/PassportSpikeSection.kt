package io.github.premkumar4701.dailytool.ui.spikelab.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.premkumar4701.dailytool.engine.image.SegmentationModelState
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoResult
import io.github.premkumar4701.dailytool.engine.image.model.PassportStageTimings

/**
 * Minimal benchmark UI for Spike 3 (End-to-End US Passport Photo pipeline).
 */
@Composable
fun PassportSpikeSection(
    selectedTargetKb: Int,
    isBusy: Boolean,
    modelState: SegmentationModelState,
    result: PassportPhotoResult?,
    errorSummary: String?,
    sourceLabel: String?,
    canRerunLast: Boolean,
    exportStatus: String?,
    onSelectTargetKb: (Int) -> Unit,
    onPickPhoto: () -> Unit,
    onRerunLast: () -> Unit,
    onExportResult: () -> Unit,
    onRun12MpBenchmark: () -> Unit,
    modifier: Modifier = Modifier
) {
    val preset = PassportPhotoPreset.US_PASSPORT.copy(maxFileSizeKb = selectedTargetKb)

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Preset: ${preset.name} | ${preset.targetWidthPx}x${preset.targetHeightPx}px | White BG | <= ${preset.maxFileSizeKb} KB",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )

            val modelStatusText = when (modelState) {
                SegmentationModelState.Unknown -> "Model: checking..."
                is SegmentationModelState.Ready ->
                    "Model Ready: ${modelState.sourceDescription} (load=${modelState.loadMs}ms, mmap=${modelState.zeroCopyMmap})"
                is SegmentationModelState.Missing ->
                    "Model Missing (${modelState.packName}/${modelState.assetPath}): ${modelState.reason}"
                is SegmentationModelState.Error ->
                    "Model Error: ${modelState.reason}"
            }
            Text(
                text = modelStatusText,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = if (modelState is SegmentationModelState.Missing || modelState is SegmentationModelState.Error) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(240, 30).forEach { targetKb ->
                    FilterChip(
                        selected = selectedTargetKb == targetKb,
                        onClick = { onSelectTargetKb(targetKb) },
                        enabled = !isBusy,
                        label = { Text("Target <= $targetKb KB") }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onPickPhoto,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Pick Photo")
                }
                OutlinedButton(
                    onClick = onRun12MpBenchmark,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Bench 12 MP")
                }
            }

            if (canRerunLast || result != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canRerunLast) {
                        OutlinedButton(
                            onClick = onRerunLast,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Re-run Last")
                        }
                    }
                    if (result != null) {
                        Button(
                            onClick = onExportResult,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Export 600x600")
                        }
                    }
                }
            }

            if (!sourceLabel.isNullOrBlank()) {
                Text(
                    text = "Source: $sourceLabel",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            if (!exportStatus.isNullOrBlank()) {
                Text(
                    text = exportStatus,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (!errorSummary.isNullOrBlank()) {
                Text(
                    text = errorSummary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (result != null) {
                PassportTimingSummaryCard(result = result, targetMaxKb = selectedTargetKb)
                PassportBeforeAfterPreview(result = result)
            }
        }
    }
}

@Composable
private fun PassportTimingSummaryCard(
    result: PassportPhotoResult,
    targetMaxKb: Int
) {
    val t = result.timings
    val budgetLabel = if (t.meetsSpikeLatencyBudget) "PASS (< 2000ms)" else "OVER BUDGET (>= 2000ms)"
    val sizeBudgetLabel = if (result.compression.withinTargetBudget) {
        "MET (<= $targetMaxKb KB)"
    } else {
        "EXCEEDED (> $targetMaxKb KB, clamped to Q=${result.compression.quality})"
    }
    val summaryText = buildString {
        appendLine("Latency: $budgetLabel | Size Budget: $sizeBudgetLabel")
        appendLine("Runtime: ${result.runtimeLabel} (init=${result.modelInitMs}ms, load=${result.modelLoadMs}ms, mmap=${result.zeroCopyMmap})")
        if (result.modelLoadSource.isNotBlank()) {
            appendLine("Model Source: ${result.modelLoadSource}")
        }
        appendLine("Input: ${result.inputWidth}x${result.inputHeight} (${String.format("%.2f", result.inputMegapixels)} MP)")
        appendLine("Output: ${result.outputWidth}x${result.outputHeight} | ${String.format("%.1f", result.compression.sizeKb)} KB (Q=${result.compression.quality}, ${result.compression.iterations} iters)")
        appendLine("Head: ${result.headFractionMessage} | padded=${result.wasPadded} | scale=${String.format("%.2f", result.scaleFactor)}x | specksRemoved=${result.removedSpeckPixels}")
        result.qualityMetrics?.let { qm ->
            appendLine("Quality (approx): luma=${String.format("%.0f", qm.meanLuminance)}/255, lapVar=${String.format("%.0f", qm.laplacianVariance)}")
        }
        if (result.warnings.isNotEmpty()) {
            result.warnings.forEach { w ->
                val approx = if (w.isApproximate) " [approx]" else ""
                appendLine("WARN ${w.code}$approx: ${w.message}")
            }
        }
        appendLine("FG Mask Coverage: ${(result.foregroundCoverage * 100).toInt()}%")
        append("Timings: decode=${t.decodeMs}ms, seg=${t.segmentMs}ms, bg=${t.bgReplaceMs}ms, crop=${t.cropScaleMs}ms, jpeg=${t.compressMs}ms | TOTAL=${t.totalMs}ms (limit ${PassportStageTimings.SPIKE_3_LATENCY_BUDGET_MS}ms)")
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFF1E1E1E)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = summaryText,
            color = if (t.meetsSpikeLatencyBudget) Color(0xFF81C784) else Color(0xFFFFB74D),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(10.dp)
        )
    }
}

@Composable
private fun PassportBeforeAfterPreview(result: PassportPhotoResult) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = "Before", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(Color.LightGray)
            ) {
                Image(
                    bitmap = result.beforePreviewBitmap.asImageBitmap(),
                    contentDescription = "Original photo preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = "After (US 1:1)", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(Color.White)
            ) {
                Image(
                    bitmap = result.afterBitmap.asImageBitmap(),
                    contentDescription = "Processed passport photo preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                )
            }
        }
    }
}
