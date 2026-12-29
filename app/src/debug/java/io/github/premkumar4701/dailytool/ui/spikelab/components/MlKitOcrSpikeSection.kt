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
internal fun MlKitOcrSpikeSection(
    isBusy: Boolean,
    reportText: String,
    onRunOcrSamples: () -> Unit,
    onRunTask43OcrBench: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onRunOcrSamples,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run ML Kit OCR (3 Samples)")
        }

        Button(
            onClick = onRunTask43OcrBench,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "Run Task 4.3 OCR Bridge Bench (photos + scanned PDF)")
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
