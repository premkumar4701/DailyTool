package io.github.premkumar4701.dailytool.ui.spikelab.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SpikeC2PdfiumSection(
    isBusy: Boolean,
    reportText: String,
    onRunPdfiumBench: () -> Unit,
    onRunDocxBench: () -> Unit = {},
    onRunIngestBench: () -> Unit = {},
    onRunSummaryBench: () -> Unit = {},
    onRunPatchBench: () -> Unit = {},
    onRunPdfExportBench: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onRunPdfiumBench,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run PDFium Bench (100p + edge cases)")
        }

        Button(
            onClick = onRunDocxBench,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run Task 4.1 DOCX Bench (35p + edge cases)")
        }

        Button(
            onClick = onRunIngestBench,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run Task 4.2 Ingest Bench (PDF 100p + real DOCX)")
        }

        Button(
            onClick = onRunSummaryBench,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run Task 4.4 Summary Bench (1p + 8p + 30p cap)")
        }

        Button(
            onClick = onRunPatchBench,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run Task 4.5 Smart Patch Bench (DOCX + PDF + OCR)")
        }

        Button(
            onClick = onRunPdfExportBench,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run Task 4.6 PDF Export Bench (DOCX + 100p PDF + Table)")
        }

        if (reportText.isNotBlank()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = reportText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}
