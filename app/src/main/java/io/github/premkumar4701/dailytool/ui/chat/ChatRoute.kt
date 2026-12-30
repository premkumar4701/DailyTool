package io.github.premkumar4701.dailytool.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioPhase
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem
import io.github.premkumar4701.dailytool.ui.chat.model.ReportReason
import io.github.premkumar4701.dailytool.ui.util.BoundedBitmapCache
import io.github.premkumar4701.dailytool.ui.util.buildReportText
import io.github.premkumar4701.dailytool.ui.util.copyTextToClipboard
import io.github.premkumar4701.dailytool.ui.util.launchReportEmail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Stateful route wrapper that owns ephemeral UI state, auto-scroll behavior,
 * downsampled thumbnail decoding, and Android side effects, keeping [ChatScreen] stateless.
 */
@Composable
fun ChatRoute(
    uiState: StudioUiState,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit,
    onEvent: (StudioEvent) -> Unit,
    modifier: Modifier = Modifier,
    debugOverflowItems: @Composable ((dismissMenu: () -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    var composerText by rememberSaveable { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var reportingReplyText by remember { mutableStateOf<String?>(null) }
    var selectedReportReason by remember { mutableStateOf(ReportReason.INACCURATE) }
    var reportNote by remember { mutableStateOf("") }

    val passwordPrompt = uiState.pendingPasswordPrompt
    var passwordInput by remember(passwordPrompt?.fileName, passwordPrompt?.isWrongPassword) {
        mutableStateOf("")
    }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val processing = uiState.phase as? StudioPhase.Processing
    val totalItemCount = uiState.timeline.size + if (processing != null) 1 else 0
    val streamingTailLength = (uiState.timeline.lastOrNull() as? TimelineItem.AssistantMessage)
        ?.takeIf { it.isStreaming }
        ?.text
        ?.length
        ?: 0

    // Auto-scroll when the user sends a message or stays near the bottom of the timeline.
    val isNearBottom by remember {
        derivedStateOf { !listState.canScrollForward }
    }
    val showScrollToBottom by remember(totalItemCount) {
        derivedStateOf { totalItemCount > 0 && listState.canScrollForward }
    }
    var pendingForceScroll by remember { mutableStateOf(false) }

    LaunchedEffect(totalItemCount) {
        if (totalItemCount > 0 && (pendingForceScroll || isNearBottom || totalItemCount <= 2)) {
            pendingForceScroll = false
            listState.animateScrollToItem(totalItemCount - 1)
        }
    }

    LaunchedEffect(streamingTailLength) {
        if (streamingTailLength > 0 && totalItemCount > 0 && isNearBottom) {
            listState.scrollToItem(totalItemCount - 1)
        }
    }

    val activeFile = uiState.activeFile
    val activeFileThumbnail by produceState<Bitmap?>(
        initialValue = null,
        key1 = activeFile?.thumbnailPath,
        key2 = activeFile?.fileKind,
    ) {
        value = if (activeFile?.fileKind == SessionFileKind.IMAGE) {
            BoundedBitmapCache.loadDownsampled(activeFile.thumbnailPath, targetMaxPx = 144)
        } else {
            null
        }
    }

    // Hoisted per-card ephemeral state for result cards (decoded off main thread via LRU cache).
    val imagePreviews = remember { mutableStateMapOf<String, Pair<Bitmap?, Bitmap?>>() }
    val imageSliderFractions = remember { mutableStateMapOf<String, Float>() }
    val searchVisibleCounts = remember { mutableStateMapOf<String, Int>() }
    var expandedExportMenuCardId by remember { mutableStateOf<String?>(null) }

    val imageCards = remember(uiState.timeline) {
        uiState.timeline.filterIsInstance<TimelineItem.ImageResultCard>()
    }
    LaunchedEffect(imageCards) {
        val activeIds = imageCards.map { it.id }.toSet()
        imagePreviews.keys.toList().filterNot { it in activeIds }.forEach { imagePreviews.remove(it) }
        for (card in imageCards) {
            if (!imagePreviews.containsKey(card.id)) {
                val before = BoundedBitmapCache.loadDownsampled(card.beforePreviewPath, targetMaxPx = 1080)
                val after = BoundedBitmapCache.loadDownsampled(card.afterPreviewPath, targetMaxPx = 1080)
                imagePreviews[card.id] = before to after
            }
        }
    }

    val emailSubject = stringResource(R.string.chat_report_email_subject)
    val selectedReasonLabel = stringResource(selectedReportReason.labelRes)

    ChatScreen(
        uiState = uiState,
        composerText = composerText,
        menuExpanded = menuExpanded,
        activeFileThumbnail = activeFileThumbnail,
        isDarkTheme = isDarkTheme,
        passwordInput = passwordInput,
        showReportDialog = reportingReplyText != null,
        selectedReportReason = selectedReportReason,
        reportNote = reportNote,
        onComposerTextChange = { composerText = it },
        onMenuExpandedChange = { menuExpanded = it },
        onToggleTheme = onToggleTheme,
        onOpenSettings = onOpenSettings,
        onSendClick = {
            val trimmed = composerText.trim()
            if (trimmed.isNotEmpty()) {
                composerText = ""
                pendingForceScroll = true
                onEvent(StudioEvent.SendCommand(trimmed))
            }
        },
        onExampleClick = { example -> composerText = example },
        onCopyReply = { text ->
            copyTextToClipboard(context, "DailyTool reply", text)
            Toast.makeText(context, R.string.chat_copied_toast, Toast.LENGTH_SHORT).show()
        },
        onOpenReportDialog = { replyText ->
            selectedReportReason = ReportReason.INACCURATE
            reportNote = ""
            reportingReplyText = replyText
        },
        onDismissReportDialog = { reportingReplyText = null },
        onReportReasonSelected = { selectedReportReason = it },
        onReportNoteChange = { reportNote = it },
        onCopyReport = {
            val reply = reportingReplyText ?: return@ChatScreen
            val body = buildReportText(selectedReasonLabel, reportNote, reply)
            copyTextToClipboard(context, "DailyTool report", body)
            Toast.makeText(context, R.string.chat_report_copied, Toast.LENGTH_SHORT).show()
            reportingReplyText = null
        },
        onSendReportEmail = {
            val reply = reportingReplyText ?: return@ChatScreen
            val body = buildReportText(selectedReasonLabel, reportNote, reply)
            val launched = launchReportEmail(context, emailSubject, body)
            if (!launched) {
                Toast.makeText(context, R.string.chat_report_no_email, Toast.LENGTH_SHORT).show()
            }
            reportingReplyText = null
        },
        onPasswordInputChange = { passwordInput = it },
        onEvent = { event ->
            if (event == StudioEvent.PickAnyFile) {
                showAttachMenu = true
            } else {
                onEvent(event)
            }
        },
        showScrollToBottom = showScrollToBottom,
        onScrollToBottomClick = {
            if (totalItemCount > 0) {
                coroutineScope.launch {
                    listState.animateScrollToItem(totalItemCount - 1)
                }
            }
        },
        showAttachMenu = showAttachMenu,
        onOpenAttachMenu = { showAttachMenu = true },
        onDismissAttachMenu = { showAttachMenu = false },
        imagePreviews = imagePreviews,
        imageSliderFractions = imageSliderFractions,
        onImageSliderChange = { cardId, fraction -> imageSliderFractions[cardId] = fraction },
        searchVisibleCounts = searchVisibleCounts,
        onSearchShowMore = { cardId ->
            searchVisibleCounts[cardId] = (searchVisibleCounts[cardId] ?: 3) + 5
        },
        expandedExportMenuCardId = expandedExportMenuCardId,
        onExportMenuExpandedChange = { cardId, expanded ->
            expandedExportMenuCardId = if (expanded) cardId else null
        },
        modifier = modifier,
        listState = listState,
        debugOverflowItems = debugOverflowItems,
    )
}
