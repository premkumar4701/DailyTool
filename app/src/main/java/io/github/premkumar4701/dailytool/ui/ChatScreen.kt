package io.github.premkumar4701.dailytool.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipItem
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipRow
import io.github.premkumar4701.dailytool.core.designsystem.component.NoticeBanner
import io.github.premkumar4701.dailytool.core.designsystem.component.PrivacyBadge
import io.github.premkumar4701.dailytool.core.designsystem.component.ProgressCard
import io.github.premkumar4701.dailytool.core.designsystem.component.ResultCardShell
import io.github.premkumar4701.dailytool.core.designsystem.component.WarningBanner
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.feature.studio.ActiveFileInfo
import io.github.premkumar4701.dailytool.feature.studio.ClarificationChip
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioPhase
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Primary chat-first start destination for DailyTool.
 * The user never picks a photo vs document mode; attachment kind is inferred from MIME type.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    uiState: StudioUiState,
    onEvent: (StudioEvent) -> Unit,
    onOpenSettings: () -> Unit,
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    modifier: Modifier = Modifier,
    debugOverflowItems: @Composable ((dismissMenu: () -> Unit) -> Unit)? = null,
) {
    val spacing = DailyToolTheme.spacing
    val context = LocalContext.current
    var composerText by rememberSaveable { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    var reportingReplyText by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val processing = uiState.phase as? StudioPhase.Processing
    val chatting = uiState.phase as? StudioPhase.Chatting
    val totalItemCount = uiState.timeline.size + if (processing != null) 1 else 0
    val streamingTailLength = (uiState.timeline.lastOrNull() as? TimelineItem.AssistantMessage)
        ?.takeIf { it.isStreaming }
        ?.text
        ?.length
        ?: 0

    // Auto-scroll only when the user is already near the bottom of the timeline.
    val isNearBottom by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            layoutInfo.totalItemsCount <= 1 || lastVisible >= layoutInfo.totalItemsCount - 2
        }
    }

    LaunchedEffect(totalItemCount) {
        if (totalItemCount > 0 && (isNearBottom || totalItemCount <= 2)) {
            listState.animateScrollToItem(totalItemCount - 1)
        }
    }

    LaunchedEffect(streamingTailLength) {
        if (streamingTailLength > 0 && totalItemCount > 0 && isNearBottom) {
            listState.scrollToItem(totalItemCount - 1)
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        PrivacyBadge(compact = true)
                    }
                },
                actions = {
                    IconButton(
                        onClick = onToggleTheme,
                        modifier = Modifier.size(spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isDarkTheme) R.drawable.ic_theme_light else R.drawable.ic_theme_dark
                            ),
                            contentDescription = stringResource(
                                if (isDarkTheme) {
                                    R.string.theme_switch_to_light_cd
                                } else {
                                    R.string.theme_switch_to_dark_cd
                                }
                            ),
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(spacing.minTouchTarget),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_chat_more),
                                contentDescription = stringResource(R.string.menu_more_cd),
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(text = stringResource(R.string.menu_new_chat)) },
                                onClick = {
                                    menuExpanded = false
                                    onEvent(StudioEvent.CloseSession(forceDiscard = false))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(text = stringResource(R.string.menu_settings)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenSettings()
                                },
                            )
                            if (debugOverflowItems != null) {
                                HorizontalDivider()
                                debugOverflowItems { menuExpanded = false }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            ChatComposerBar(
                text = composerText,
                onTextChange = { composerText = it },
                activeFile = uiState.activeFile,
                isProcessing = processing != null,
                isGenerating = chatting != null,
                onAttachClick = { onEvent(StudioEvent.PickAnyFile) },
                onRemoveAttachment = { onEvent(StudioEvent.RemoveAttachment) },
                onStopClick = { onEvent(StudioEvent.StopChat) },
                onSendClick = {
                    val trimmed = composerText.trim()
                    if (trimmed.isNotEmpty()) {
                        composerText = ""
                        onEvent(StudioEvent.SendCommand(trimmed))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (uiState.timeline.isEmpty() && processing == null) {
            ChatEmptyState(
                onExampleClick = { example -> composerText = example },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(
                    horizontal = spacing.lg,
                    vertical = spacing.md,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                items(
                    items = uiState.timeline,
                    key = { it.id },
                ) { item ->
                    TimelineItemRow(
                        item = item,
                        onEvent = onEvent,
                        onCopyText = { text ->
                            copyToClipboard(context, "DailyTool reply", text)
                            Toast.makeText(context, R.string.chat_copied_toast, Toast.LENGTH_SHORT).show()
                        },
                        onReportReply = { replyText ->
                            reportingReplyText = replyText
                        },
                    )
                }
                if (processing != null) {
                    item(key = "active_progress_card") {
                        ProgressCard(
                            title = processing.statusLabel,
                            progress = processing.progress,
                            cancellable = processing.cancellable,
                            onCancel = { onEvent(StudioEvent.Cancel) },
                        )
                    }
                }
            }
        }
    }

    // Discard confirmation for "New chat" or attaching a second file with unsaved edits.
    if (uiState.pendingDiscardConfirmation || uiState.pendingNewChatConfirmation != null) {
        val isReplacingFile = uiState.pendingNewChatConfirmation != null
        AlertDialog(
            onDismissRequest = {
                if (isReplacingFile) {
                    onEvent(StudioEvent.DismissReplaceFile)
                } else {
                    onEvent(StudioEvent.DismissDiscardConfirmation)
                }
            },
            title = { Text(text = stringResource(R.string.dialog_new_chat_title)) },
            text = { Text(text = stringResource(R.string.dialog_new_chat_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        if (isReplacingFile) {
                            onEvent(StudioEvent.ConfirmReplaceFile)
                        } else {
                            onEvent(StudioEvent.CloseSession(forceDiscard = true))
                        }
                    },
                ) {
                    Text(text = stringResource(R.string.dialog_new_chat_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (isReplacingFile) {
                            onEvent(StudioEvent.DismissReplaceFile)
                        } else {
                            onEvent(StudioEvent.DismissDiscardConfirmation)
                        }
                    },
                ) {
                    Text(text = stringResource(R.string.dialog_cancel))
                }
            },
        )
    }

    val passwordPrompt = uiState.pendingPasswordPrompt
    if (passwordPrompt != null) {
        var password by remember(passwordPrompt.fileName, passwordPrompt.isWrongPassword) {
            mutableStateOf("")
        }
        AlertDialog(
            onDismissRequest = { onEvent(StudioEvent.DismissPasswordPrompt) },
            title = { Text(text = stringResource(R.string.dialog_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    Text(text = passwordPrompt.fileName, style = MaterialTheme.typography.titleSmall)
                    if (passwordPrompt.isWrongPassword) {
                        WarningBanner(message = stringResource(R.string.dialog_password_wrong))
                    }
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(text = stringResource(R.string.dialog_password_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { onEvent(StudioEvent.EnterPassword(password)) },
                    enabled = password.isNotEmpty(),
                ) {
                    Text(text = stringResource(R.string.dialog_password_submit))
                }
            },
            dismissButton = {
                TextButton(onClick = { onEvent(StudioEvent.DismissPasswordPrompt) }) {
                    Text(text = stringResource(R.string.dialog_cancel))
                }
            },
        )
    }

    val largeFill = uiState.pendingLargeFillConfirmation
    if (largeFill != null) {
        AlertDialog(
            onDismissRequest = { onEvent(StudioEvent.DismissLargeFillConfirmation) },
            title = { Text(text = stringResource(R.string.dialog_large_fill_title)) },
            text = { Text(text = largeFill.areaSummary) },
            confirmButton = {
                Button(onClick = { onEvent(StudioEvent.ConfirmLargeFill) }) {
                    Text(text = stringResource(R.string.dialog_large_fill_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { onEvent(StudioEvent.DismissLargeFillConfirmation) }) {
                    Text(text = stringResource(R.string.dialog_cancel))
                }
            },
        )
    }

    val reportTarget = reportingReplyText
    if (reportTarget != null) {
        ReportReplyDialog(
            replyText = reportTarget,
            onDismiss = { reportingReplyText = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatEmptyState(
    onExampleClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    val examples = listOf(
        stringResource(R.string.chat_example_visa),
        stringResource(R.string.chat_example_compress),
        stringResource(R.string.chat_example_shirt),
        stringResource(R.string.chat_example_summarize),
        stringResource(R.string.chat_example_search),
    )

    Column(
        modifier = modifier.padding(horizontal = spacing.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.chat_empty_greeting),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(spacing.sm))
        Text(
            text = stringResource(R.string.chat_empty_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(spacing.xl))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            modifier = Modifier.fillMaxWidth(),
        ) {
            examples.forEach { example ->
                AssistChip(
                    onClick = { onExampleClick(example) },
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    shape = MaterialTheme.shapes.small,
                    label = {
                        Text(
                            text = example,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ChatComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    activeFile: ActiveFileInfo?,
    isProcessing: Boolean,
    isGenerating: Boolean,
    onAttachClick: () -> Unit,
    onRemoveAttachment: () -> Unit,
    onStopClick: () -> Unit,
    onSendClick: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    Surface(
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = spacing.md, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (activeFile != null) {
                AttachmentPreviewChip(
                    file = activeFile,
                    onRemove = onRemoveAttachment,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                IconButton(
                    onClick = onAttachClick,
                    modifier = Modifier.size(spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chat_attach),
                        contentDescription = stringResource(R.string.chat_attach_cd),
                    )
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.chat_composer_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    shape = MaterialTheme.shapes.extraLarge,
                    maxLines = 4,
                )
                if (isGenerating) {
                    IconButton(
                        onClick = onStopClick,
                        modifier = Modifier.size(spacing.minTouchTarget),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_stop),
                            contentDescription = stringResource(R.string.chat_stop_cd),
                        )
                    }
                } else {
                    IconButton(
                        onClick = onSendClick,
                        enabled = text.isNotBlank() && !isProcessing,
                        modifier = Modifier.size(spacing.minTouchTarget),
                        colors = IconButtonDefaults.filledIconButtonColors(),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_send),
                            contentDescription = stringResource(R.string.chat_send_cd),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentPreviewChip(
    file: ActiveFileInfo,
    onRemove: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = file.thumbnailPath) {
        value = withContext(Dispatchers.IO) {
            val path = file.thumbnailPath ?: return@withContext null
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .padding(start = spacing.sm, top = spacing.xs, bottom = spacing.xs, end = spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (thumbnail != null && file.fileKind == SessionFileKind.IMAGE) {
                Image(
                    bitmap = thumbnail!!.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(MaterialTheme.shapes.small),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(
                            if (file.fileKind == SessionFileKind.IMAGE) {
                                R.drawable.ic_home_photo
                            } else {
                                R.drawable.ic_home_document
                            }
                        ),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.widthIn(max = 220.dp)) {
                Text(
                    text = file.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatFileSize(file.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(spacing.minTouchTarget),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chat_close),
                    contentDescription = stringResource(R.string.chat_remove_attachment_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun TimelineItemRow(
    item: TimelineItem,
    onEvent: (StudioEvent) -> Unit,
    onCopyText: (String) -> Unit,
    onReportReply: (String) -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    when (item) {
        is TimelineItem.UserMessage -> Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 4.dp,
                ),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.widthIn(max = 300.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = spacing.lg, vertical = spacing.md),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    if (item.attachmentName != null) {
                        val kindLabel = stringResource(
                            if (item.attachmentKind == SessionFileKind.IMAGE) {
                                R.string.chat_attachment_photo
                            } else {
                                R.string.chat_attachment_document
                            }
                        )
                        val sizePart = item.attachmentSizeBytes?.let { " • ${formatFileSize(it)}" }.orEmpty()
                        Text(
                            text = "$kindLabel: ${item.attachmentName}$sizePart",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }

        is TimelineItem.AssistantMessage -> Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            if (item.isLoadingModel) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Text(
                        text = stringResource(R.string.chat_loading_model),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            if (item.text.isNotEmpty() || !item.isLoadingModel) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            if (item.contextShifted) {
                NoticeBanner(message = stringResource(R.string.chat_context_shifted))
            }
            if (item.isContextFull) {
                WarningBanner(message = stringResource(R.string.chat_context_full))
            }
            SkillNoticeBanners(item.notices)
            if (item.isChatReply && !item.isStreaming && item.text.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.chat_ai_mistakes_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    TextButton(
                        onClick = { onCopyText(item.text) },
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_copy),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = spacing.xs)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.chat_copy_label))
                    }
                    TextButton(
                        onClick = { onReportReply(item.text) },
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_flag),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = spacing.xs)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.chat_report_action))
                    }
                    if (item.canContinue) {
                        OutlinedButton(
                            onClick = { onEvent(StudioEvent.ContinueChat(item.id)) },
                            modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.chat_continue_label))
                        }
                    }
                }
            }
        }

        is TimelineItem.AttachRequiredCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_attach_title),
            actions = {
                Button(
                    onClick = { onEvent(StudioEvent.PickAnyFile) },
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                ) {
                    Text(text = stringResource(R.string.chat_attach_button))
                }
            },
        ) {
            Text(
                text = item.message,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        is TimelineItem.ModelSetupCard -> {
            val state = item.modelState
            val progressFraction = when (state) {
                is ModelState.Downloading -> state.progress.coerceIn(0f, 1f)
                is ModelState.Importing -> state.progress.coerceIn(0f, 1f)
                else -> null
            }
            val showProgress = state is ModelState.Downloading ||
                state is ModelState.Importing ||
                state is ModelState.Verifying
            ResultCardShell(
                title = stringResource(R.string.chat_card_model_setup_title),
                actions = {
                    if (state is ModelState.Error) {
                        OutlinedButton(
                            onClick = { onEvent(StudioEvent.RetryModelDownload) },
                            modifier = Modifier
                                .padding(end = spacing.sm)
                                .heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.chat_download_retry))
                        }
                    }
                    if (item.canImport && state !is ModelState.Ready) {
                        Button(
                            onClick = { onEvent(StudioEvent.ImportModel) },
                            modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.chat_import_model))
                        }
                    }
                },
            ) {
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (showProgress) {
                    if (progressFraction != null) {
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        // Phase 3A generic result cards (rich before/after, search, summary, and patch cards come in Phase 3C).
        is TimelineItem.ImageResultCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_image_result_title),
            banners = {
                SkillNoticeBanners(item.notices)
                item.warnings.forEach { WarningBanner(message = it) }
            },
        ) {
            Text(text = item.summary, style = MaterialTheme.typography.bodyMedium)
        }

        is TimelineItem.SearchResultCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_search_result_title),
            banners = {
                SkillNoticeBanners(item.notices)
                item.warnings.forEach { WarningBanner(message = it) }
            },
        ) {
            Text(
                text = stringResource(R.string.chat_card_search_summary, item.hits.size, item.query),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        is TimelineItem.SummaryResultCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_summary_result_title),
            banners = {
                SkillNoticeBanners(item.notices)
                item.warnings.forEach { WarningBanner(message = it) }
            },
        ) {
            Text(text = item.summaryText, style = MaterialTheme.typography.bodyMedium)
        }

        is TimelineItem.PatchProposalCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_patch_result_title),
            banners = {
                SkillNoticeBanners(item.notices)
                item.warnings.forEach { WarningBanner(message = it) }
            },
        ) {
            Text(text = item.proposal.locationLabel, style = MaterialTheme.typography.bodyMedium)
        }

        is TimelineItem.ClarificationCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_clarification_title),
        ) {
            Text(text = item.question, style = MaterialTheme.typography.bodyMedium)
            ActionChipRow(
                chips = item.chips.toActionChipItems(),
                onChipClick = { chip ->
                    item.chips.firstOrNull { it.id == chip.id }?.let {
                        onEvent(StudioEvent.TapChip(it))
                    }
                },
            )
        }

        is TimelineItem.UnsupportedCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_unsupported_title),
        ) {
            Text(text = item.reason, style = MaterialTheme.typography.bodyMedium)
            if (item.alternatives.isNotEmpty()) {
                ActionChipRow(
                    chips = item.alternatives.toActionChipItems(),
                    onChipClick = { chip ->
                        item.alternatives.firstOrNull { it.id == chip.id }?.let {
                            onEvent(StudioEvent.TapChip(it))
                        }
                    },
                )
            }
        }

        is TimelineItem.ErrorCard -> ResultCardShell(
            title = stringResource(R.string.chat_card_error_title),
            banners = {
                WarningBanner(message = item.message)
            },
            actions = if (item.canRetry) {
                {
                    OutlinedButton(
                        onClick = { onEvent(item.retryEvent ?: StudioEvent.Retry) },
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Text(text = stringResource(R.string.chat_retry))
                    }
                }
            } else {
                null
            },
        ) {
            if (item.alternativeChips.isNotEmpty()) {
                ActionChipRow(
                    chips = item.alternativeChips.toActionChipItems(),
                    onChipClick = { chip ->
                        item.alternativeChips.firstOrNull { it.id == chip.id }?.let {
                            onEvent(StudioEvent.TapChip(it))
                        }
                    },
                )
            }
        }
    }
}

private enum class ReportReason(val labelRes: Int) {
    OFFENSIVE(R.string.chat_report_reason_offensive),
    INACCURATE(R.string.chat_report_reason_inaccurate),
    OTHER(R.string.chat_report_reason_other),
}

@Composable
private fun ReportReplyDialog(
    replyText: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val spacing = DailyToolTheme.spacing
    var selectedReason by remember { mutableStateOf(ReportReason.INACCURATE) }
    var note by remember { mutableStateOf("") }
    val emailSubject = stringResource(R.string.chat_report_email_subject)
    val selectedReasonLabel = stringResource(selectedReason.labelRes)

    fun buildReportBody(): String = buildString {
        appendLine("Reason: $selectedReasonLabel")
        if (note.isNotBlank()) {
            appendLine("Note: ${note.trim()}")
        }
        appendLine()
        appendLine("Reported reply:")
        append(replyText)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.chat_report_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(
                    text = stringResource(R.string.chat_report_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ReportReason.entries.forEach { reason ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = spacing.minTouchTarget)
                            .clickable { selectedReason = reason },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedReason == reason,
                            onClick = { selectedReason = reason },
                        )
                        Text(
                            text = stringResource(reason.labelRes),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(text = stringResource(R.string.chat_report_note_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                TextButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:")
                            putExtra(Intent.EXTRA_SUBJECT, emailSubject)
                            putExtra(Intent.EXTRA_TEXT, buildReportBody())
                        }
                        runCatching { context.startActivity(intent) }
                            .onFailure {
                                Toast.makeText(context, R.string.chat_report_no_email, Toast.LENGTH_SHORT).show()
                            }
                        onDismiss()
                    },
                ) {
                    Text(text = stringResource(R.string.chat_report_email))
                }
                Button(
                    onClick = {
                        copyToClipboard(context, "DailyTool report", buildReportBody())
                        Toast.makeText(context, R.string.chat_report_copied, Toast.LENGTH_SHORT).show()
                        onDismiss()
                    },
                ) {
                    Text(text = stringResource(R.string.chat_report_copy))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        },
    )
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
private fun SkillNoticeBanners(notices: List<SkillNotice>) {
    for (notice in notices) {
        val message = when (notice) {
            SkillNotice.OcrVerify -> stringResource(R.string.notice_ocr_verify)
            is SkillNotice.AiGeneratedSummary -> stringResource(R.string.notice_ai_summary, notice.range)
            SkillNotice.EditedCopy -> stringResource(R.string.notice_edited_copy)
            SkillNotice.LargeArea -> stringResource(R.string.notice_large_area)
            SkillNotice.OcrCopyOnly -> stringResource(R.string.notice_ocr_copy_only)
        }
        NoticeBanner(message = message)
    }
}

private fun List<ClarificationChip>.toActionChipItems(): List<ActionChipItem> =
    map { ActionChipItem(id = it.id, label = it.label) }

@Composable
private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> stringResource(R.string.chat_file_size_mb, bytes.toDouble() / (1024.0 * 1024.0))
    bytes >= 1024L -> stringResource(R.string.chat_file_size_kb, (bytes / 1024L).toInt())
    else -> stringResource(R.string.chat_file_size_bytes, bytes.coerceAtLeast(0L).toInt())
}

@Preview(name = "ChatScreen Empty - Light", showBackground = true)
@Preview(name = "ChatScreen Empty - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ChatScreenEmptyPreview() {
    DailyToolTheme {
        ChatScreen(
            uiState = StudioUiState(),
            onEvent = {},
            onOpenSettings = {},
        )
    }
}
