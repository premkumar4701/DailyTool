package io.github.premkumar4701.dailytool.ui.spikelab.components

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.domain.skills.DocumentSummarySkill
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchOutcome
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchSkill
import io.github.premkumar4701.dailytool.domain.skills.SummaryOutcome
import io.github.premkumar4701.dailytool.domain.skills.SummaryProgress
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.ImageSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.createDocumentSkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.executors.createImageSkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SuggestedAction
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SuggestedActions
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine

data class CommandExecutionPreview(
    val beforeBitmap: Bitmap,
    val afterBitmap: Bitmap,
    val summary: String
)

private val SAMPLE_COMMANDS = listOf(
    "search for force majeure",
    "US visa photo white bg under 240kb",
    "resize photo to 120x120 under 50kb",
    "remove background light blue",
    "change my shirt to maroon",
    "translate this pdf into tamil",
    "fix the photo"
)

fun canExecuteDispatchedSkill(routing: RoutingResult?): Boolean =
    routing is RoutingResult.Dispatch

@Composable
fun CommandLabSection(
    commandText: String,
    selectedFileName: String?,
    selectedIsImage: Boolean,
    routingResult: RoutingResult?,
    executionPreview: CommandExecutionPreview?,
    executionWarnings: List<String>,
    executionError: String?,
    isBusy: Boolean,
    documentInfoSummary: String? = null,
    searchOutput: DocumentSearchSkillOutput? = null,
    summaryOutput: SummaryOutcome.Success? = null,
    summaryProgressText: String? = null,
    isSummarizing: Boolean = false,
    onCancelSummary: () -> Unit = {},
    patchProposal: SmartPatchOutcome.Proposed? = null,
    ocrPatchRefusal: SmartPatchOutcome.RefusedOcrOnly? = null,
    acceptedPatchCount: Int = 0,
    canUndoPatch: Boolean = false,
    canRedoPatch: Boolean = false,
    onAcceptPatch: () -> Unit = {},
    onCopyPatchText: (String) -> Unit = {},
    onUndoPatch: () -> Unit = {},
    onRedoPatch: () -> Unit = {},
    onExportMarkdown: () -> Unit = {},
    onExportTxt: () -> Unit = {},
    onExportPdf: () -> Unit = {},
    isIngesting: Boolean = false,
    onCancelIngest: () -> Unit = {},
    onCommandChange: (String) -> Unit,
    onRouteCommand: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickDocument: () -> Unit,
    onPickPhotoOfDoc: () -> Unit = {},
    onActionChipClick: (SuggestedAction) -> Unit,
    onOptionChipClick: (String) -> Unit,
    onRunExecutor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fileKind = when {
        selectedFileName == null -> FileKind.UNKNOWN
        selectedIsImage -> FileKind.IMAGE
        else -> FileKind.DOCUMENT
    }
    val chips = SuggestedActions.forFileType(fileKind)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = commandText,
            onValueChange = onCommandChange,
            label = { Text("Command (English or Hinglish)") },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isBusy
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SAMPLE_COMMANDS.forEach { sample ->
                AssistChip(
                    onClick = { onCommandChange(sample) },
                    label = { Text(sample, fontSize = 11.sp) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onPickPhoto,
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            ) {
                Text("Pick Photo")
            }
            OutlinedButton(
                onClick = onPickDocument,
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            ) {
                Text("Pick Document")
            }
        }
        OutlinedButton(
            onClick = onPickPhotoOfDoc,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Pick Photo of Document (OCR)")
        }

        if (!selectedFileName.isNullOrBlank()) {
            val kind = if (selectedIsImage) "Image" else "Document"
            Text(
                text = "Attached ($kind): $selectedFileName",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        if (isIngesting) {
            OutlinedButton(
                onClick = onCancelIngest,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel Ingestion")
            }
        }

        if (!documentInfoSummary.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFE3F2FD)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = documentInfoSummary,
                    color = Color(0xFF0D47A1),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onRouteCommand,
                enabled = !isBusy && commandText.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Route Command")
            }
            if (canExecuteDispatchedSkill(routingResult)) {
                Button(
                    onClick = onRunExecutor,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Run Executor")
                }
            }
        }

        Text(
            text = "Action Chips (${fileKind.name}):",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            chips.forEach { action ->
                AssistChip(
                    onClick = { onActionChipClick(action) },
                    enabled = !isBusy,
                    label = { Text(action.label, fontSize = 11.sp) }
                )
            }
        }

        if (routingResult != null) {
            RoutingDecisionCard(
                routingResult = routingResult,
                isBusy = isBusy,
                onActionChipClick = onActionChipClick,
                onOptionChipClick = onOptionChipClick
            )
        }

        if (executionWarnings.isNotEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF8E1)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = executionWarnings.joinToString("\n") { "Warning: $it" },
                    color = Color(0xFF5D4037),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        if (!executionError.isNullOrBlank()) {
            Text(
                text = executionError,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.error
            )
        }

        if (isSummarizing) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = summaryProgressText ?: "Summarizing...",
                        color = Color(0xFFE65100),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    OutlinedButton(onClick = onCancelSummary, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancel Summary")
                    }
                }
            }
        }

        if (summaryOutput != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
                modifier = Modifier.fillMaxWidth()
            ) {
                val txt = buildString {
                    appendLine(summaryOutput.disclosureLabel)
                    appendLine("${summaryOutput.mode.label} | ${summaryOutput.chunkCount} chunk(s) | ${summaryOutput.elapsedMs}ms (est ${summaryOutput.estimatedSeconds}s)")
                    if (summaryOutput.containsOcrText && !summaryOutput.ocrNotice.isNullOrBlank()) {
                        appendLine("⚠ ${summaryOutput.ocrNotice}")
                    }
                    append(summaryOutput.summaryText)
                }
                Text(
                    text = txt,
                    color = Color(0xFF90CAF9),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        if (patchProposal != null) {
            val p = patchProposal.proposal
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val text = buildString {
                        appendLine("Smart Patch Proposal: ${p.locationLabel}")
                        appendLine("Note: ${p.copyNotice}")
                        for (w in p.warnings) appendLine("⚠ $w")
                        appendLine("DIFF: ${p.diffText}")
                        appendLine("BEFORE: ${p.beforeText}")
                        append("AFTER: ${p.afterText}")
                    }
                    Text(
                        text = text,
                        color = Color(0xFFA5D6A7),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = onAcceptPatch, modifier = Modifier.weight(1f)) {
                            Text("Accept")
                        }
                        OutlinedButton(onClick = { onCopyPatchText(p.afterText) }, modifier = Modifier.weight(1f)) {
                            Text("Copy")
                        }
                    }
                }
            }
        }

        if (ocrPatchRefusal != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Patch refused (OCR-only paragraph #${ocrPatchRefusal.paragraphIndex}): ${ocrPatchRefusal.reason}",
                        color = Color(0xFFB71C1C),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    OutlinedButton(
                        onClick = { onCopyPatchText(ocrPatchRefusal.suggestedText) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Copy suggested text")
                    }
                }
            }
        }

        if (!selectedIsImage && selectedFileName != null && (acceptedPatchCount > 0 || canRedoPatch)) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Patch Session: $acceptedPatchCount accepted (edited copy only; original unchanged)",
                        color = Color(0xFF1B5E20),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onUndoPatch, enabled = canUndoPatch, modifier = Modifier.weight(1f)) {
                            Text("Undo")
                        }
                        OutlinedButton(onClick = onRedoPatch, enabled = canRedoPatch, modifier = Modifier.weight(1f)) {
                            Text("Redo")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = onExportMarkdown, modifier = Modifier.weight(1f)) {
                            Text("Export .md")
                        }
                        OutlinedButton(onClick = onExportTxt, modifier = Modifier.weight(1f)) {
                            Text("Export .txt")
                        }
                    }
                    Button(onClick = onExportPdf, modifier = Modifier.fillMaxWidth()) {
                        Text("Export .pdf")
                    }
                }
            }
        }

        if (searchOutput != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
                modifier = Modifier.fillMaxWidth()
            ) {
                val text = buildString {
                    appendLine(searchOutput.summary)
                    if (searchOutput.containsOcrText && !searchOutput.ocrNotice.isNullOrBlank()) {
                        appendLine("⚠ ${searchOutput.ocrNotice}")
                    }
                    for (hit in searchOutput.hits.take(15)) {
                        val ocrTag = if (hit.isOcrDerived) " [OCR]" else ""
                        appendLine("${hit.label}$ocrTag: ${hit.snippet}")
                    }
                    if (searchOutput.hits.size > 15) {
                        appendLine("... +${searchOutput.hits.size - 15} more hit(s)")
                    }
                }.trimEnd()
                Text(
                    text = text,
                    color = Color(0xFF81C784),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        if (executionPreview != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = executionPreview.summary,
                    color = Color(0xFF81C784),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Before", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .background(Color.LightGray)
                    ) {
                        Image(
                            bitmap = executionPreview.beforeBitmap.asImageBitmap(),
                            contentDescription = "Before image",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("After", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .background(Color.White)
                    ) {
                        Image(
                            bitmap = executionPreview.afterBitmap.asImageBitmap(),
                            contentDescription = "After image",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutingDecisionCard(
    routingResult: RoutingResult,
    isBusy: Boolean,
    onActionChipClick: (SuggestedAction) -> Unit,
    onOptionChipClick: (String) -> Unit
) {
    val container = when (routingResult) {
        is RoutingResult.Dispatch -> Color(0xFFE8F5E9)
        is RoutingResult.NeedClarification -> Color(0xFFFFF8E1)
        is RoutingResult.Unsupported -> Color(0xFFFFEBEE)
        is RoutingResult.NoConfidentMatch -> MaterialTheme.colorScheme.surfaceVariant
    }
    val text = when (routingResult) {
        is RoutingResult.Dispatch -> buildString {
            appendLine("DISPATCH: ${routingResult.skillId}")
            appendLine("Matched keyword: \"${routingResult.matchedKeyword}\"")
            append("Slots: ${routingResult.slots}")
        }
        is RoutingResult.NeedClarification -> buildString {
            appendLine("NEED CLARIFICATION${routingResult.skillId?.let { " ($it)" } ?: ""}")
            appendLine("Question: ${routingResult.question}")
            if (routingResult.missingSlots.isNotEmpty()) {
                appendLine("Missing: ${routingResult.missingSlots.joinToString(", ")}")
            }
            if (routingResult.partialSlots.isNotEmpty()) {
                append("Partial slots: ${routingResult.partialSlots}")
            }
        }
        is RoutingResult.Unsupported -> buildString {
            appendLine("UNSUPPORTED (${routingResult.capability.id})")
            appendLine(routingResult.capability.userMessage)
            append("Alternatives: ${routingResult.alternatives.joinToString(" | ")}")
        }
        is RoutingResult.NoConfidentMatch -> buildString {
            appendLine("NO CONFIDENT MATCH")
            append(routingResult.reason)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = text,
                color = Color(0xFF1A1A1A),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
            if (routingResult is RoutingResult.NeedClarification) {
                if (routingResult.suggestedActions.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        routingResult.suggestedActions.forEach { action ->
                            AssistChip(
                                onClick = { onActionChipClick(action) },
                                enabled = !isBusy,
                                label = { Text(action.label, fontSize = 11.sp) }
                            )
                        }
                    }
                } else if (routingResult.options.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        routingResult.options.forEach { opt ->
                            AssistChip(
                                onClick = { onOptionChipClick(opt) },
                                enabled = !isBusy,
                                label = { Text(opt, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            }
        }
    }
}

data class CommandDispatchUiResult(
    val preview: CommandExecutionPreview? = null,
    val searchOutput: DocumentSearchSkillOutput? = null,
    val summaryOutput: SummaryOutcome.Success? = null,
    val patchProposal: SmartPatchOutcome.Proposed? = null,
    val ocrPatchRefusal: SmartPatchOutcome.RefusedOcrOnly? = null,
    val warnings: List<String> = emptyList(),
    val error: String? = null,
    val status: String
)

suspend fun executeDispatchedSkill(
    context: Context,
    imageUri: Uri?,
    imageSelected: Boolean,
    dispatch: RoutingResult.Dispatch,
    passportSkill: PassportPhotoSkill,
    segmenterEngine: ImageSegmenterEngine,
    searchStore: SessionSearchStore? = null,
    docId: String? = null,
    summarySkill: DocumentSummarySkill? = null,
    smartPatchSkill: SmartPatchSkill? = null,
    isSummaryCancelled: () -> Boolean = { false },
    onSummaryProgress: (SummaryProgress) -> Unit = {}
): CommandDispatchUiResult {
    val dispatcher = when {
        imageUri != null && imageSelected ->
            createImageSkillDispatcher(context, imageUri, passportSkill, segmenterEngine)
        !imageSelected && searchStore != null ->
            createDocumentSkillDispatcher(
                searchStore = searchStore,
                docId = docId,
                summarySkill = summarySkill,
                smartPatchSkill = smartPatchSkill,
                isCancelled = isSummaryCancelled,
                onSummaryProgress = onSummaryProgress,
            )
        else -> SkillDispatcher.Builder().build()
    }
    val output = dispatcher.dispatch(dispatch)
    return when (val result = output.result) {
        is SkillExecutionResult.Success -> {
            val imageData = result.data as? ImageSkillOutput
            val searchData = result.data as? DocumentSearchSkillOutput
            val summaryData = result.data as? SummaryOutcome.Success
            val patchData = result.data as? SmartPatchOutcome.Proposed
            val combinedWarnings = output.warnings + (imageData?.warnings ?: emptyList()) + (patchData?.proposal?.warnings ?: emptyList())
            CommandDispatchUiResult(
                preview = imageData?.let {
                    CommandExecutionPreview(
                        beforeBitmap = it.beforePreviewBitmap,
                        afterBitmap = it.afterBitmap,
                        summary = it.summary
                    )
                },
                searchOutput = searchData,
                summaryOutput = summaryData,
                patchProposal = patchData,
                warnings = combinedWarnings,
                status = result.summary
            )
        }
        is SkillExecutionResult.PartialFailure -> CommandDispatchUiResult(
            ocrPatchRefusal = result.rollbackState as? SmartPatchOutcome.RefusedOcrOnly,
            warnings = output.warnings,
            error = result.reason,
            status = result.reason
        )
        is SkillExecutionResult.Unrecoverable -> CommandDispatchUiResult(
            warnings = output.warnings,
            error = result.userMessage,
            status = result.userMessage
        )
    }
}
