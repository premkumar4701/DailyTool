package io.github.premkumar4701.dailytool.ui.spikelab.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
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
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SuggestedAction
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SuggestedActions
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import kotlin.math.min
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor

data class CommandExecutionPreview(
    val beforeBitmap: Bitmap,
    val afterBitmap: Bitmap,
    val summary: String
)

private val SAMPLE_COMMANDS = listOf(
    "US visa photo white bg under 240kb",
    "resize photo to 120x120 under 50kb",
    "remove background light blue",
    "translate this pdf into tamil",
    "fix the photo"
)

private val EXECUTABLE_IMAGE_SKILLS = setOf(
    SkillRegistry.ID_PASSPORT_PHOTO,
    SkillRegistry.ID_RESIZE_COMPRESS_PHOTO,
    SkillRegistry.ID_REMOVE_BACKGROUND
)

fun canExecuteImageSkill(routing: RoutingResult?): Boolean =
    routing is RoutingResult.Dispatch && routing.skillId in EXECUTABLE_IMAGE_SKILLS

@Composable
fun CommandLabSection(
    commandText: String,
    selectedFileName: String?,
    selectedIsImage: Boolean,
    routingResult: RoutingResult?,
    executionPreview: CommandExecutionPreview?,
    executionError: String?,
    isBusy: Boolean,
    onCommandChange: (String) -> Unit,
    onRouteCommand: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickDocument: () -> Unit,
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

        if (!selectedFileName.isNullOrBlank()) {
            val kind = if (selectedIsImage) "Image" else "Document"
            Text(
                text = "Attached ($kind): $selectedFileName",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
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
            if (canExecuteImageSkill(routingResult) && selectedIsImage && selectedFileName != null) {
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

        if (!executionError.isNullOrBlank()) {
            Text(
                text = executionError,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.error
            )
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

suspend fun executeDispatchedImageSkill(
    context: Context,
    imageUri: Uri,
    dispatch: RoutingResult.Dispatch,
    passportSkill: PassportPhotoSkill,
    segmenterEngine: ImageSegmenterEngine
): Result<CommandExecutionPreview> = runCatching {
    when (dispatch.skillId) {
        SkillRegistry.ID_PASSPORT_PHOTO -> {
            val presetId = dispatch.slots["preset_id"] as? String ?: "us"
            val spec = PassportPresetTable.findById(presetId) ?: PassportPresetTable.US
            val bgHex = dispatch.slots["background_color"] as? String ?: spec.defaultBackgroundHex
            val maxKb = (dispatch.slots["max_kb"] as? Number)?.toInt() ?: spec.maxFileSizeKb ?: 240
            val preset = PassportPhotoPreset(
                name = spec.displayName,
                aspectWidth = spec.aspectWidth,
                aspectHeight = spec.aspectHeight,
                targetWidthPx = spec.targetWidthPx,
                targetHeightPx = spec.targetHeightPx,
                backgroundColor = AndroidColor.parseColor(bgHex),
                maxFileSizeKb = maxKb
            )
            when (val outcome = passportSkill.execute(context, imageUri, preset, requirePersonDetected = false)) {
                is SkillExecutionResult.Success -> CommandExecutionPreview(
                    beforeBitmap = outcome.data.beforePreviewBitmap,
                    afterBitmap = outcome.data.afterBitmap,
                    summary = outcome.summary
                )
                is SkillExecutionResult.PartialFailure -> error(outcome.reason)
                is SkillExecutionResult.Unrecoverable -> error(outcome.userMessage)
            }
        }

        SkillRegistry.ID_RESIZE_COMPRESS_PHOTO -> {
            val startNs = System.nanoTime()
            val decoded = CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
            val before = CanvasTransformTool.createPreviewThumbnail(decoded)
            val bgColorHex = dispatch.slots["background_color"] as? String
            var bgInfo = "seg=no"
            val source = if (bgColorHex != null) {
                val maskResult = segmenterEngine.segmentForegroundMask(decoded)
                val replaced = CanvasTransformTool.replaceBackground(
                    source = decoded,
                    alphaMask = maskResult.maskBitmap,
                    backgroundColor = AndroidColor.parseColor(bgColorHex)
                )
                decoded.recycle()
                maskResult.maskBitmap.recycle()
                bgInfo = "seg=yes($bgColorHex, fg=${(maskResult.foregroundCoverage * 100).toInt()}%)"
                replaced
            } else {
                decoded
            }
            val targetW = (dispatch.slots["width"] as? String)?.removeSuffix("px")?.toIntOrNull()
            val targetH = (dispatch.slots["height"] as? String)?.removeSuffix("px")?.toIntOrNull()
            val ratio = (dispatch.slots["aspect_ratio"] as? String)?.split(":")?.mapNotNull { it.toIntOrNull() }
            val fitMode = (dispatch.slots["fit_mode"] as? String) ?: FitMode.CROP_TO_FILL.wireName
            val padColorHex = (dispatch.slots["pad_color"] as? String) ?: "#FFFFFF"
            val maxKb = (dispatch.slots["max_kb"] as? Number)?.toInt()

            val outW = targetW ?: source.width
            val outH = targetH ?: source.height
            val transformed = when {
                targetW != null && targetH != null && fitMode == FitMode.STRETCH.wireName -> {
                    Bitmap.createScaledBitmap(source, outW, outH, true)
                }
                targetW != null && targetH != null && fitMode == FitMode.PAD.wireName -> {
                    padAndScale(source, outW, outH, AndroidColor.parseColor(padColorHex))
                }
                ratio != null && ratio.size == 2 -> {
                    val crop = CanvasTransformTool.calculateCenterCropRect(source.width, source.height, ratio[0], ratio[1])
                    val w = targetW ?: crop.width
                    val h = targetH ?: crop.height
                    CanvasTransformTool.cropAndScale(source, ratio[0], ratio[1], w, h)
                }
                targetW != null && targetH != null -> {
                    CanvasTransformTool.cropAndScale(source, outW, outH, outW, outH)
                }
                else -> source.copy(Bitmap.Config.ARGB_8888, false)
            }
            if (transformed !== source) source.recycle()

            val summary = if (maxKb != null) {
                val compressed = CanvasTransformTool.compressJpegBinarySearch(transformed, maxKb)
                val ms = (System.nanoTime() - startNs) / 1_000_000L
                "Resize/Compress: ${transformed.width}x${transformed.height} | $bgInfo (${String.format("%.1f", compressed.sizeKb)} KB @ Q=${compressed.quality}, ${compressed.iterations} iters, budget<=${maxKb}KB=${compressed.withinTargetBudget}) in ${ms}ms"
            } else {
                val ms = (System.nanoTime() - startNs) / 1_000_000L
                "Resize: ${transformed.width}x${transformed.height} ($fitMode) | $bgInfo in ${ms}ms"
            }
            CommandExecutionPreview(
                beforeBitmap = before,
                afterBitmap = transformed,
                summary = summary
            )
        }

        SkillRegistry.ID_REMOVE_BACKGROUND -> {
            val startNs = System.nanoTime()
            val bgHex = dispatch.slots["replacement_color"] as? String ?: "#FFFFFF"
            val source = CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
            val before = CanvasTransformTool.createPreviewThumbnail(source)
            val maskResult = segmenterEngine.segmentForegroundMask(source)
            val replaced = CanvasTransformTool.replaceBackground(source, maskResult.maskBitmap, AndroidColor.parseColor(bgHex))
            val after = CanvasTransformTool.createPreviewThumbnail(replaced)
            source.recycle()
            maskResult.maskBitmap.recycle()
            replaced.recycle()
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            CommandExecutionPreview(
                beforeBitmap = before,
                afterBitmap = after,
                summary = "Remove BG -> $bgHex (fg=${(maskResult.foregroundCoverage * 100).toInt()}%) in ${ms}ms"
            )
        }

        else -> error("Executor not wired yet for ${dispatch.skillId}")
    }
}

private fun padAndScale(source: Bitmap, targetW: Int, targetH: Int, padColor: Int): Bitmap {
    val output = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    canvas.drawColor(padColor)
    val scale = min(targetW.toFloat() / source.width, targetH.toFloat() / source.height)
    val drawW = (source.width * scale).roundToInt().coerceAtLeast(1)
    val drawH = (source.height * scale).roundToInt().coerceAtLeast(1)
    val left = (targetW - drawW) / 2
    val top = (targetH - drawH) / 2
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(source, Rect(0, 0, source.width, source.height), Rect(left, top, left + drawW, top + drawH), paint)
    return output
}
