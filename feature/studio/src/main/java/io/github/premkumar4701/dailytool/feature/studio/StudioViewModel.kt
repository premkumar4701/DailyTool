package io.github.premkumar4701.dailytool.feature.studio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.arm.aichat.ContextFullException
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.session.SaveResult
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.core.storage.session.SessionSnapshot
import io.github.premkumar4701.dailytool.core.storage.session.StageResult
import io.github.premkumar4701.dailytool.core.storage.session.VersionCommitResult
import io.github.premkumar4701.dailytool.domain.skills.PatchProposal
import io.github.premkumar4701.dailytool.domain.skills.PatchSession
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.router.ChatQuestionDetector
import io.github.premkumar4701.dailytool.domain.skills.registry.router.ReplyLanguageDetector
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SkillPreRouter
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.llm.ChatSession
import io.github.premkumar4701.dailytool.engine.llm.ChatStopReason
import io.github.premkumar4701.dailytool.engine.llm.LlmChatSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Unified MVI state machine for the DailyTool Studio.
 * Coordinates [StudioSessionPort] (SessionCacheManager), [StudioDocumentIngestPort]
 * (DocumentIngestor), [SkillPreRouter], [StudioSkillDispatchPort] (createSkillDispatcher),
 * [ModelState] (ModelRepository), [PatchSession], and [StudioExportPort] under an
 * orchestration [Mutex] (must be distinct from the inner engine inference mutex used by
 * `LlamaCppEngine` / `LiteRtImageSegmenter`, since `Mutex` is non-reentrant).
 */
class StudioViewModel(
    private val sessionPort: StudioSessionPort,
    private val documentIngestPort: StudioDocumentIngestPort,
    private val skillDispatchPort: StudioSkillDispatchPort,
    private val exportPort: StudioExportPort,
    private val modelStateFlow: StateFlow<ModelState>,
    private val sharedMutex: Mutex = Mutex(),
    private val patchSessionFactory: (File?) -> PatchSession = { PatchSession(storageFile = it) },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    externalScope: CoroutineScope? = null,
    private val largeAreaSideFraction: Float = LARGE_AREA_SIDE_FRACTION,
    private val chatSession: ChatSession? = null,
    progressClockMs: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val scope: CoroutineScope = externalScope ?: viewModelScope
    private val modelObserverJob: Job
    private val progressObserverJob: Job
    private val nextId = AtomicInteger(1)
    @Volatile
    private var activeCancelFlag: AtomicBoolean? = null
    private val progressThrottle = ProgressThrottle(
        minIntervalMs = PROGRESS_THROTTLE_MS,
        clockMs = progressClockMs,
    )
    private var activeJob: Job? = null
    private var activeChatJob: Job? = null
    private var currentSnapshot: SessionSnapshot? = null
    private var patchSession: PatchSession? = null
    private var lastIngestUri: String? = null
    private var lastIngestFileKind: SessionFileKind? = null
    private var pendingCommandAfterAttach: String? = null
    private var pendingAttachmentMessageId: String? = null

    private val _uiState = MutableStateFlow(
        StudioUiState(modelState = modelStateFlow.value)
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val _progressState = MutableStateFlow<StudioProgressUpdate?>(null)
    val progressState: StateFlow<StudioProgressUpdate?> = _progressState.asStateFlow()

    private val _effects = MutableSharedFlow<StudioEffect>(extraBufferCapacity = 32)
    val effects: SharedFlow<StudioEffect> = _effects.asSharedFlow()

    init {
        modelObserverJob = scope.launch {
            modelStateFlow.collect { latest ->
                _uiState.update { state ->
                    val updatedTimeline = state.timeline.map { item ->
                        if (item is TimelineItem.ModelSetupCard) {
                            item.copy(
                                modelState = latest,
                                message = modelStatusMessage(latest),
                            )
                        } else {
                            item
                        }
                    }
                    state.copy(
                        modelState = latest,
                        timeline = updatedTimeline,
                    )
                }
            }
        }
        progressObserverJob = scope.launch {
            _progressState.collect { update ->
                if (update == null) return@collect
                _uiState.update { state ->
                    val current = state.phase
                    if (current is StudioPhase.Processing) {
                        state.copy(
                            phase = current.copy(
                                statusLabel = update.statusLabel,
                                progress = update.progress,
                            )
                        )
                    } else {
                        state
                    }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cancelObservers()
    }

    /** Cancels background observers and active jobs when hosted inside a retained container. */
    fun release() {
        cancelObservers()
    }

    internal fun cancelObservers() {
        modelObserverJob.cancel()
        progressObserverJob.cancel()
        activeJob?.cancel()
        activeChatJob?.cancel()
        chatSession?.stop()
    }

    fun onEvent(event: StudioEvent) {
        when (event) {
            StudioEvent.PickAnyFile -> {
                _effects.tryEmit(StudioEffect.OpenAttachMenu)
            }
            StudioEvent.PickPhotos -> {
                _effects.tryEmit(StudioEffect.OpenPhotoPicker)
            }
            StudioEvent.PickCamera -> {
                _effects.tryEmit(StudioEffect.OpenCamera)
            }
            StudioEvent.PickDocuments -> {
                _effects.tryEmit(
                    StudioEffect.OpenFilePicker(
                        fileKind = SessionFileKind.DOCUMENT,
                        mimeTypes = STUDIO_DOCUMENT_MIME_TYPES,
                    )
                )
            }
            is StudioEvent.PickFile -> {
                val mimes = if (event.fileKind == SessionFileKind.IMAGE) {
                    listOf("image/*")
                } else {
                    STUDIO_DOCUMENT_MIME_TYPES
                }
                _effects.tryEmit(StudioEffect.OpenFilePicker(fileKind = event.fileKind, mimeTypes = mimes))
            }
            is StudioEvent.FileSelected -> handleFileSelected(event)
            StudioEvent.ConfirmReplaceFile -> {
                val pending = _uiState.value.pendingNewChatConfirmation ?: return
                _uiState.update { it.copy(pendingNewChatConfirmation = null) }
                // Replacing a file keeps the existing chat timeline and result cards intact.
                closeCurrentSessionInternal(clearTimeline = false)
                stageSelectedFile(
                    uriString = pending.uriString,
                    fileKind = pending.fileKind,
                    displayName = pending.displayName,
                    fromExternalIntent = false,
                )
            }
            StudioEvent.DismissReplaceFile -> {
                _uiState.update { it.copy(pendingNewChatConfirmation = null) }
            }
            StudioEvent.RemovePendingAttachment -> handleRemovePendingAttachment()
            StudioEvent.RemoveAttachment -> handleRemoveActiveFile(forceDiscard = false)
            is StudioEvent.SendCommand -> handleSendCommand(event.text)
            is StudioEvent.AskAiDirect -> handleSendCommand(event.text, forceChat = true)
            StudioEvent.StopChat -> handleStopChat()
            is StudioEvent.ContinueChat -> handleContinueChat(event.messageId)
            is StudioEvent.TapChip -> handleTapChip(event)
            StudioEvent.Accept -> handleAccept(cardId = null)
            is StudioEvent.AcceptCard -> handleAccept(cardId = event.cardId)
            is StudioEvent.RejectPatch -> handleRejectPatch(event.cardId)
            is StudioEvent.SaveImageCopy -> {
                _effects.tryEmit(
                    StudioEffect.OpenSaveFile(
                        sourcePath = event.stagedOutputPath,
                        suggestedFileName = event.suggestedName,
                        mimeType = event.mimeType,
                    )
                )
            }
            is StudioEvent.ShareImage -> {
                _effects.tryEmit(
                    StudioEffect.ShareFile(
                        filePath = event.stagedOutputPath,
                        mimeType = event.mimeType,
                        displayName = event.displayName,
                    )
                )
            }
            is StudioEvent.ShareText -> {
                _effects.tryEmit(
                    StudioEffect.ShareText(
                        text = event.text,
                        subject = event.subject,
                    )
                )
            }
            is StudioEvent.ExportSummary -> {
                _effects.tryEmit(
                    StudioEffect.OpenSaveSummary(
                        text = event.text,
                        suggestedFileName = event.suggestedName,
                        mimeType = event.format.mimeType,
                    )
                )
            }
            StudioEvent.Undo -> handleUndo()
            StudioEvent.Redo -> handleRedo()
            is StudioEvent.Export -> handleExportRequest(event.format)
            is StudioEvent.ExportDestinationSelected -> handleExportDestination(event)
            StudioEvent.Cancel -> handleCancel()
            is StudioEvent.CloseSession -> {
                if (_uiState.value.pendingDiscardConfirmation &&
                    event.forceDiscard &&
                    _uiState.value.pendingDiscardMode == DiscardConfirmationMode.REMOVE_FILE
                ) {
                    handleRemoveActiveFile(forceDiscard = true)
                } else {
                    handleCloseSession(event.forceDiscard)
                }
            }
            StudioEvent.DismissDiscardConfirmation -> {
                _uiState.update {
                    it.copy(
                        pendingDiscardConfirmation = false,
                        pendingDiscardMode = DiscardConfirmationMode.NEW_CHAT,
                    )
                }
            }
            is StudioEvent.EnterPassword -> handleEnterPassword(event.password)
            StudioEvent.DismissPasswordPrompt -> {
                _uiState.update { it.copy(pendingPasswordPrompt = null) }
            }
            StudioEvent.ConfirmLargeFill -> handleConfirmLargeFill()
            StudioEvent.DismissLargeFillConfirmation -> {
                val pending = _uiState.value.pendingLargeFillConfirmation
                _uiState.update { it.copy(pendingLargeFillConfirmation = null) }
                if (pending != null) {
                    appendTimeline(
                        TimelineItem.AssistantMessage(
                            id = newId("msg"),
                            text = "Cancelled large fill.",
                        )
                    )
                }
            }
            StudioEvent.DismissModelSetupPrompt -> {
                _uiState.update { it.copy(pendingModelSetupPrompt = false) }
            }
            StudioEvent.OpenModelSetup -> {
                _uiState.update { it.copy(pendingModelSetupPrompt = false) }
                _effects.tryEmit(StudioEffect.NavigateToSetup)
            }
            StudioEvent.ImportModel -> {
                _effects.tryEmit(StudioEffect.OpenModelImporter)
            }
            StudioEvent.RetryModelDownload -> {
                _effects.tryEmit(StudioEffect.TriggerModelDownload)
            }
            StudioEvent.Retry -> handleRetry()
            StudioEvent.RestoreLastSession -> handleRestoreLastSession()
        }
    }

    private fun handleFileSelected(event: StudioEvent.FileSelected) {
        val resolvedKind = event.fileKind
            ?: resolveSessionFileKind(event.mimeType, event.displayName ?: event.uriString)
        if (resolvedKind == null) {
            appendTimeline(
                TimelineItem.UnsupportedCard(
                    id = newId("unsupported_file"),
                    query = event.displayName ?: event.uriString.substringAfterLast('/'),
                    reason = "That file type is not supported yet. Choose an image, PDF, DOCX, TXT, or MD file.",
                    alternatives = emptyList(),
                )
            )
            return
        }

        // Single-file session guard: confirm ONLY before replacing unsaved edits.
        if (currentSnapshot != null && _uiState.value.hasUnsavedEdits) {
            _uiState.update {
                it.copy(
                    pendingNewChatConfirmation = PendingFileReplacement(
                        uriString = event.uriString,
                        fileKind = resolvedKind,
                        displayName = event.displayName,
                        mimeType = event.mimeType,
                    )
                )
            }
            return
        }

        if (currentSnapshot != null) {
            // File session is separate from the chat timeline: never clear chat on attach/replace.
            closeCurrentSessionInternal(clearTimeline = false)
        }

        stageSelectedFile(
            uriString = event.uriString,
            fileKind = resolvedKind,
            displayName = event.displayName,
            fromExternalIntent = event.fromExternalIntent,
        )
    }

    private fun stageSelectedFile(
        uriString: String,
        fileKind: SessionFileKind,
        displayName: String?,
        fromExternalIntent: Boolean,
    ) {
        activeJob?.cancel()
        activeCancelFlag?.set(true)
        activeCancelFlag = null
        clearProgress()
        lastIngestUri = uriString
        lastIngestFileKind = fileKind
        val hasQueuedCommand = !fromExternalIntent && pendingCommandAfterAttach != null
        val attachmentMsgId = newId("attach_msg")
        val labelName = displayName?.takeIf { it.isNotBlank() } ?: uriString.substringAfterLast('/')
        pendingAttachmentMessageId = if (!fromExternalIntent && !hasQueuedCommand) attachmentMsgId else null

        _uiState.update {
            // Conversation continuity: attaching a file appends a user message and NEVER clears the timeline.
            val attachmentMessage = TimelineItem.UserMessage(
                id = attachmentMsgId,
                text = "",
                attachmentName = labelName,
                attachmentKind = fileKind,
                attachmentSizeBytes = null,
            )
            it.copy(
                phase = StudioPhase.Staging(fileKind, displayName),
                hasPendingAttachmentInComposer = !fromExternalIntent && !hasQueuedCommand,
                pendingDiscardConfirmation = false,
                pendingDiscardMode = DiscardConfirmationMode.NEW_CHAT,
                pendingNewChatConfirmation = null,
                pendingPasswordPrompt = null,
                pendingLargeFillConfirmation = null,
                pendingModelSetupPrompt = false,
                timeline = it.timeline + attachmentMessage,
            )
        }

        activeJob = scope.launch(ioDispatcher) {
            when (val stage = sessionPort.startSessionFromUri(uriString, fileKind)) {
                is StageResult.Failure -> {
                    pendingAttachmentMessageId = null
                    _uiState.update {
                        it.copy(
                            hasPendingAttachmentInComposer = false,
                            phase = StudioPhase.Error(
                                fileInfo = null,
                                message = stage.reason.message,
                                recoveryAction = StudioErrorRecovery.PICK_ANOTHER_FILE,
                                retryEvent = StudioEvent.FileSelected(
                                    uriString = uriString,
                                    fileKind = fileKind,
                                    displayName = displayName,
                                    fromExternalIntent = fromExternalIntent,
                                ),
                            ),
                            timeline = it.timeline.filterNot { item -> item.id == attachmentMsgId },
                        )
                    }
                    appendTimeline(
                        TimelineItem.ErrorCard(
                            id = newId("err"),
                            message = stage.reason.message,
                            recoveryAction = StudioErrorRecovery.PICK_ANOTHER_FILE,
                            canRetry = true,
                        )
                    )
                }
                is StageResult.Success -> {
                    val snapshot = stage.snapshot
                    currentSnapshot = snapshot
                    patchSession = patchSessionFactory(sessionPort.getPatchSessionFile(snapshot.sessionId))
                    val info = buildActiveFileInfo(snapshot)
                    _uiState.update {
                        val updatedTimeline = it.timeline.map { item ->
                            if (item is TimelineItem.UserMessage && item.id == attachmentMsgId) {
                                item.copy(
                                    attachmentName = info.displayName,
                                    attachmentKind = info.fileKind,
                                    attachmentSizeBytes = info.sizeBytes,
                                )
                            } else {
                                item
                            }
                        }
                        it.copy(
                            activeFile = info,
                            canUndo = computeCanUndo(snapshot),
                            canRedo = computeCanRedo(snapshot),
                            hasUnsavedEdits = false,
                            phase = StudioPhase.Ready(info),
                            timeline = updatedTimeline,
                        )
                    }
                    if (snapshot.fileKind == SessionFileKind.DOCUMENT) {
                        ingestActiveDocument(snapshot = snapshot, info = info, password = null)
                    } else {
                        val queued = pendingCommandAfterAttach
                        pendingCommandAfterAttach = null
                        if (queued != null) {
                            pendingAttachmentMessageId = null
                            _uiState.update { it.copy(hasPendingAttachmentInComposer = false) }
                            handleSendCommand(queued, appendUserBubble = false)
                        } else {
                            val greeting = if (fromExternalIntent) {
                                "Photo attached: ${info.displayName}. What would you like to do?"
                            } else {
                                "Photo ready: ${info.displayName}. What would you like to do?"
                            }
                            appendTimeline(
                                TimelineItem.AssistantMessage(
                                    id = newId("msg"),
                                    text = greeting,
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun handleEnterPassword(password: String) {
        val snapshot = currentSnapshot ?: return
        val info = _uiState.value.activeFile ?: buildActiveFileInfo(snapshot)
        _uiState.update { it.copy(pendingPasswordPrompt = null) }
        activeCancelFlag?.set(true)
        activeCancelFlag = null
        activeJob?.cancel()
        activeJob = scope.launch(ioDispatcher) {
            ingestActiveDocument(snapshot = snapshot, info = info, password = password)
        }
    }

    private suspend fun ingestActiveDocument(
        snapshot: SessionSnapshot,
        info: ActiveFileInfo,
        password: String?,
    ) {
        val filePath = sessionPort.getActiveVersionFilePath(snapshot.sessionId)
        if (filePath == null) {
            setErrorState(info, "Staged file is missing.", StudioErrorRecovery.PICK_ANOTHER_FILE, null)
            return
        }

        clearProgress()
        _uiState.update {
            it.copy(
                phase = StudioPhase.Processing(
                    fileInfo = info,
                    skillId = INTERNAL_INGEST_ID,
                    statusLabel = "Reading document…",
                    progress = null,
                    cancellable = true,
                )
            )
        }

        val jobCancelFlag = AtomicBoolean(false)
        activeCancelFlag = jobCancelFlag
        val outcome = try {
            sharedMutex.withLock {
                documentIngestPort.ingest(
                    sessionId = snapshot.sessionId,
                    filePath = filePath,
                    mimeType = snapshot.originalMimeType,
                    fileName = info.displayName,
                    password = password,
                    isCancelled = { jobCancelFlag.get() },
                    onProgress = { update -> emitProgress(update) },
                )
            }
        } catch (_: CancellationException) {
            DocumentIngestResult.Cancelled
        } finally {
            clearProgress()
        }

        when (outcome) {
            is DocumentIngestResult.Success -> {
                val updatedInfo = info.copy(
                    unitCount = outcome.info.unitCount,
                    unitLabel = outcome.info.unitLabel,
                    containsOcrText = outcome.info.containsOcrText,
                )
                val notices = if (outcome.info.containsOcrText) listOf(SkillNotice.OcrVerify) else emptyList()
                _uiState.update {
                    it.copy(
                        activeFile = updatedInfo,
                        phase = StudioPhase.Ready(updatedInfo),
                        pendingPasswordPrompt = null,
                    )
                }
                val queued = pendingCommandAfterAttach
                pendingCommandAfterAttach = null
                if (queued != null) {
                    handleSendCommand(queued, appendUserBubble = false)
                } else {
                    appendTimeline(
                        TimelineItem.AssistantMessage(
                            id = newId("msg"),
                            text = "Document ready: ${updatedInfo.displayName} (${outcome.info.unitCount} ${outcome.info.unitLabel}).",
                            notices = notices,
                        )
                    )
                }
            }
            is DocumentIngestResult.PasswordRequired -> {
                _uiState.update {
                    it.copy(
                        phase = StudioPhase.Error(
                            fileInfo = info,
                            message = outcome.message,
                            recoveryAction = StudioErrorRecovery.ENTER_PASSWORD,
                            retryEvent = null,
                        ),
                        pendingPasswordPrompt = PasswordPromptState(
                            fileName = info.displayName,
                            isWrongPassword = false,
                            message = outcome.message,
                        ),
                    )
                }
                appendTimeline(
                    TimelineItem.ErrorCard(
                        id = newId("err"),
                        message = outcome.message,
                        recoveryAction = StudioErrorRecovery.ENTER_PASSWORD,
                        canRetry = false,
                    )
                )
                _effects.tryEmit(
                    StudioEffect.RequestPassword(
                        fileName = info.displayName,
                        isWrongPassword = false,
                    )
                )
            }
            is DocumentIngestResult.WrongPassword -> {
                _uiState.update {
                    it.copy(
                        phase = StudioPhase.Error(
                            fileInfo = info,
                            message = outcome.message,
                            recoveryAction = StudioErrorRecovery.ENTER_PASSWORD,
                            retryEvent = null,
                        ),
                        pendingPasswordPrompt = PasswordPromptState(
                            fileName = info.displayName,
                            isWrongPassword = true,
                            message = outcome.message,
                        ),
                    )
                }
                appendTimeline(
                    TimelineItem.ErrorCard(
                        id = newId("err"),
                        message = outcome.message,
                        recoveryAction = StudioErrorRecovery.ENTER_PASSWORD,
                        canRetry = false,
                    )
                )
                _effects.tryEmit(
                    StudioEffect.RequestPassword(
                        fileName = info.displayName,
                        isWrongPassword = true,
                    )
                )
            }
            DocumentIngestResult.Cancelled -> {
                val alreadyCancelled = jobCancelFlag.get()
                if (!alreadyCancelled) {
                    _uiState.update { it.copy(phase = StudioPhase.Ready(info)) }
                    appendTimeline(TimelineItem.AssistantMessage(newId("msg"), "Cancelled."))
                }
            }
            is DocumentIngestResult.Error -> {
                setErrorState(
                    fileInfo = info,
                    message = outcome.message,
                    recoveryAction = StudioErrorRecovery.PICK_ANOTHER_FILE,
                    retryEvent = lastIngestUri?.let { uri ->
                        StudioEvent.FileSelected(uri, lastIngestFileKind ?: SessionFileKind.DOCUMENT, info.displayName)
                    },
                )
            }
        }
    }

    private fun handleTapChip(event: StudioEvent.TapChip) {
        val cardId = event.cardId
        if (cardId != null) {
            var alreadyAnswered = false
            _uiState.update { state ->
                val target = state.timeline.firstOrNull { it.id == cardId }
                if (target is TimelineItem.ClarificationCard && target.answered) {
                    alreadyAnswered = true
                    state
                } else {
                    state.copy(
                        timeline = state.timeline.map { item ->
                            if (item is TimelineItem.ClarificationCard && item.id == cardId) {
                                item.copy(answered = true, selectedChipId = event.chip.id)
                            } else {
                                item
                            }
                        }
                    )
                }
            }
            if (alreadyAnswered) return
        }
        handleSendCommand(
            rawText = event.chip.commandText,
            forceChat = event.chip.forceChat,
        )
    }

    private fun handleSendCommand(
        rawText: String,
        appendUserBubble: Boolean = true,
        forceChat: Boolean = false,
    ) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val info = _uiState.value.activeFile

        // Once the user sends a message, the pending attachment chip moves out of the composer
        // into the pinned file bar below the top bar.
        if (_uiState.value.hasPendingAttachmentInComposer) {
            pendingAttachmentMessageId = null
            _uiState.update { it.copy(hasPendingAttachmentInComposer = false) }
        }

        if (appendUserBubble) {
            appendTimeline(
                TimelineItem.UserMessage(
                    id = newId("user"),
                    text = text,
                )
            )
        }

        // Chat never runs a skill: explicit "Ask AI" chip bypasses skill routing directly.
        if (forceChat) {
            launchGeneralChat(text)
            return
        }

        // Explicit reply-language directive ("answer in Tamil", "reply in Hindi", "explain in Tanglish")
        // travels inside the user turn (no KV reset). Tamil/Tanglish honestly falls back to simple English
        // with a fixed one-time notice; Hinglish stays untouched.
        if (!ReplyLanguageDetector.hasExplicitTranslateIntent(text)) {
            val requestedLang = ReplyLanguageDetector.detectRequestedLanguage(text)
            if (requestedLang != null) {
                val isTamil = ReplyLanguageDetector.isTamilOrTanglish(requestedLang)
                val effectiveLang = if (isTamil) SIMPLE_ENGLISH_LANGUAGE else requestedLang
                chatSession?.setReplyLanguage(effectiveLang)
                if (isTamil && ReplyLanguageDetector.isBareLanguageDirective(text)) {
                    val shouldShowNotice = !_uiState.value.hasShownTamilNotice
                    appendTimeline(
                        TimelineItem.AssistantMessage(
                            id = newId("chat"),
                            text = TAMIL_ENGLISH_FALLBACK_REPLY,
                            isChatReply = true,
                            isStreaming = false,
                            tamilAccuracyNotice = shouldShowNotice,
                        )
                    )
                    _uiState.update {
                        it.copy(
                            replyLanguage = effectiveLang,
                            hasShownTamilNotice = it.hasShownTamilNotice || shouldShowNotice,
                            phase = idlePhase(info),
                        )
                    }
                    return
                }
                _uiState.update { it.copy(replyLanguage = effectiveLang) }
                launchGeneralChat(text, forceTamilNotice = isTamil)
                return
            }
        }

        val fileKind = when (info?.fileKind) {
            SessionFileKind.IMAGE -> FileKind.IMAGE
            SessionFileKind.DOCUMENT -> FileKind.DOCUMENT
            SessionFileKind.OTHER, null -> FileKind.UNKNOWN
        }
        when (val routing = SkillPreRouter.route(text, fileKind)) {
            is RoutingResult.Unsupported -> {
                if (routing.capability.id == UNSUPPORTED_WEB_OR_LIVE_ID) {
                    // Fixed offline message; the model is NEVER called for live web info.
                    appendTimeline(
                        TimelineItem.AssistantMessage(
                            id = newId("msg"),
                            text = OFFLINE_LIVE_INFO_MESSAGE,
                            isChatReply = false,
                        )
                    )
                    _uiState.update { it.copy(phase = idlePhase(info)) }
                } else {
                    val alternatives = if (routing.alternatives.isNotEmpty()) {
                        routing.alternatives.mapIndexed { idx, alt ->
                            ClarificationChip("alt_${idx}_${alt.hashCode()}", alt, alt)
                        }
                    } else if (info != null) {
                        defaultAlternativesFor(info.fileKind)
                    } else {
                        emptyList()
                    }
                    appendTimeline(
                        TimelineItem.UnsupportedCard(
                            id = newId("unsupported"),
                            query = text,
                            reason = routing.capability.userMessage,
                            alternatives = alternatives,
                        )
                    )
                    _uiState.update { it.copy(phase = idlePhase(info)) }
                }
            }
            is RoutingResult.NoConfidentMatch -> {
                routeUnmatchedPrompt(text = text, info = info, fallbackQuestion = routing.reason)
            }
            is RoutingResult.NeedClarification -> {
                if (routing.isNoMatchFallback) {
                    routeUnmatchedPrompt(text = text, info = info, fallbackQuestion = routing.question)
                } else if (info == null && routing.skillId != null) {
                    pendingCommandAfterAttach = text
                    appendTimeline(
                        TimelineItem.AttachRequiredCard(
                            id = newId("attach"),
                            message = ATTACH_REQUIRED_MESSAGE,
                            pendingCommand = text,
                        )
                    )
                } else {
                    val chips = routing.options.mapIndexed { idx, opt ->
                        ClarificationChip(
                            id = "chip_${idx}_${opt.hashCode()}",
                            label = opt,
                            commandText = opt,
                        )
                    }
                    appendTimeline(
                        TimelineItem.ClarificationCard(
                            id = newId("clarify"),
                            question = routing.question,
                            chips = chips,
                        )
                    )
                    _uiState.update { it.copy(phase = idlePhase(info)) }
                }
            }
            is RoutingResult.Dispatch -> {
                if (info == null) {
                    pendingCommandAfterAttach = text
                    appendTimeline(
                        TimelineItem.AttachRequiredCard(
                            id = newId("attach"),
                            message = ATTACH_REQUIRED_MESSAGE,
                            pendingCommand = text,
                        )
                    )
                    return
                }
                // Pre-flight 1: summarize requires the local LLM model to be Ready.
                // Show an in-chat ModelSetupCard instead of blocking the session or opening Setup.
                if (routing.skillId == SkillRegistry.ID_SUMMARIZE_DOCUMENT &&
                    _uiState.value.modelState !is ModelState.Ready
                ) {
                    val state = _uiState.value.modelState
                    _uiState.update {
                        it.copy(
                            pendingModelSetupPrompt = true,
                            phase = StudioPhase.Ready(info),
                        )
                    }
                    appendTimeline(
                        TimelineItem.ModelSetupCard(
                            id = newId("model_setup"),
                            modelState = state,
                            message = modelStatusMessage(state),
                            canImport = state !is ModelState.Importing && state !is ModelState.Verifying,
                        )
                    )
                    return
                }

                // Pre-flight 2: large inpaint fill (> 15% of image side) requires explicit confirmation.
                if (routing.skillId == SkillRegistry.ID_INPAINT_BLEMISH) {
                    val largeCheck = checkLargeInpaintBox(info, routing, text)
                    if (largeCheck != null) {
                        _uiState.update {
                            it.copy(pendingLargeFillConfirmation = largeCheck)
                        }
                        _effects.tryEmit(
                            StudioEffect.RequestLargeFillConfirmation(largeCheck.areaSummary)
                        )
                        return
                    }
                }

                launchDispatch(info = info, routing = routing, commandText = text)
            }
        }
    }

    private fun routeUnmatchedPrompt(
        text: String,
        info: ActiveFileInfo?,
        fallbackQuestion: String,
    ) {
        if (info == null) {
            launchGeneralChat(text)
            return
        }
        if (ChatQuestionDetector.looksLikeQuestion(text)) {
            launchGeneralChat(text)
            return
        }
        val askAiChip = ClarificationChip(
            id = "ask_ai_${text.hashCode()}",
            label = ASK_AI_CHIP_LABEL,
            commandText = text,
            forceChat = true,
        )
        appendTimeline(
            TimelineItem.ClarificationCard(
                id = newId("clarify"),
                question = fallbackQuestion,
                chips = defaultAlternativesFor(info.fileKind) + askAiChip,
            )
        )
        _uiState.update { it.copy(phase = StudioPhase.Ready(info)) }
    }

    private fun launchGeneralChat(
        userText: String,
        forceTamilNotice: Boolean = false,
    ) {
        val session = chatSession
        val info = _uiState.value.activeFile
        if (session == null) {
            appendTimeline(
                TimelineItem.AssistantMessage(
                    id = newId("msg"),
                    text = "Offline chat is not available right now.",
                )
            )
            _uiState.update { it.copy(phase = idlePhase(info)) }
            return
        }

        val currentModelState = _uiState.value.modelState
        if (currentModelState !is ModelState.Ready) {
            _uiState.update {
                it.copy(
                    pendingModelSetupPrompt = true,
                    phase = idlePhase(info),
                )
            }
            appendTimeline(
                TimelineItem.ModelSetupCard(
                    id = newId("model_setup"),
                    modelState = currentModelState,
                    message = chatModelStatusMessage(currentModelState),
                    canImport = currentModelState !is ModelState.Importing &&
                        currentModelState !is ModelState.Verifying,
                )
            )
            return
        }

        activeChatJob?.cancel()
        val messageId = newId("chat")
        val needsModelLoad = !session.isModelLoaded
        val isTamilPrompt = forceTamilNotice || ReplyLanguageDetector.containsTamilScript(userText)
        if (isTamilPrompt) {
            session.setReplyLanguage(SIMPLE_ENGLISH_LANGUAGE)
        }
        val shouldShowTamilNotice = !_uiState.value.hasShownTamilNotice && isTamilPrompt
        appendTimeline(
            TimelineItem.AssistantMessage(
                id = messageId,
                text = "",
                isChatReply = true,
                isStreaming = true,
                isLoadingModel = needsModelLoad,
                tamilAccuracyNotice = shouldShowTamilNotice,
            )
        )
        _uiState.update {
            it.copy(
                phase = StudioPhase.Chatting(messageId = messageId, loadingModel = needsModelLoad),
                replyLanguage = if (isTamilPrompt) SIMPLE_ENGLISH_LANGUAGE else it.replyLanguage,
                hasShownTamilNotice = it.hasShownTamilNotice || shouldShowTamilNotice,
            )
        }

        activeChatJob = scope.launch(ioDispatcher) {
            val buffer = StringBuilder()
            try {
                session.send(userText).collect { chunk ->
                    buffer.append(chunk)
                    val currentText = buffer.toString()
                    _uiState.update { state ->
                        val updatedPhase = if (state.phase is StudioPhase.Chatting && state.phase.loadingModel) {
                            state.phase.copy(loadingModel = false)
                        } else {
                            state.phase
                        }
                        state.copy(
                            phase = updatedPhase,
                            timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                                msg.copy(text = currentText, isLoadingModel = false, isStreaming = true)
                            },
                        )
                    }
                }
                val stats = session.lastTurnStats.value
                val truncated = stats?.stopReason == ChatStopReason.MAX_TOKENS
                _uiState.update { state ->
                    state.copy(
                        phase = idlePhase(state.activeFile),
                        timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(
                                text = buffer.toString(),
                                isStreaming = false,
                                isLoadingModel = false,
                                canContinue = truncated,
                                contextShifted = stats?.contextShifted == true,
                                prefillMs = stats?.prefillMs,
                                firstTokenMs = stats?.firstTokenMs,
                                tokensPerSecond = stats?.tokensPerSecond,
                                generatedTokens = stats?.generatedTokens,
                            )
                        },
                    )
                }
            } catch (_: ContextFullException) {
                _uiState.update { state ->
                    state.copy(
                        phase = idlePhase(state.activeFile),
                        timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(
                                text = buffer.toString().ifBlank { LlmChatSession.CONTEXT_FULL_MESSAGE },
                                isStreaming = false,
                                isLoadingModel = false,
                                canContinue = false,
                                isContextFull = true,
                            )
                        },
                    )
                }
            } catch (_: CancellationException) {
                val stats = session.lastTurnStats.value
                _uiState.update { state ->
                    state.copy(
                        phase = idlePhase(state.activeFile),
                        timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(
                                text = buffer.toString(),
                                isStreaming = false,
                                isLoadingModel = false,
                                canContinue = false,
                                prefillMs = stats?.prefillMs,
                                firstTokenMs = stats?.firstTokenMs,
                                tokensPerSecond = stats?.tokensPerSecond,
                                generatedTokens = stats?.generatedTokens,
                            )
                        },
                    )
                }
            } catch (t: Throwable) {
                _uiState.update { state ->
                    val filteredTimeline = if (buffer.isEmpty()) {
                        state.timeline.filterNot { it.id == messageId }
                    } else {
                        updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(isStreaming = false, isLoadingModel = false)
                        }
                    }
                    state.copy(
                        phase = StudioPhase.Error(
                            fileInfo = state.activeFile,
                            message = t.message ?: "Could not generate a reply.",
                            recoveryAction = StudioErrorRecovery.RETRY,
                            retryEvent = StudioEvent.AskAiDirect(userText),
                        ),
                        timeline = filteredTimeline + TimelineItem.ErrorCard(
                            id = newId("err"),
                            message = t.message ?: "Could not generate a reply.",
                            recoveryAction = StudioErrorRecovery.RETRY,
                            canRetry = true,
                            retryEvent = StudioEvent.AskAiDirect(userText),
                        ),
                    )
                }
            } finally {
                activeChatJob = null
            }
        }
    }

    private fun handleContinueChat(messageId: String) {
        val session = chatSession ?: return
        val existing = _uiState.value.timeline
            .filterIsInstance<TimelineItem.AssistantMessage>()
            .firstOrNull { it.id == messageId } ?: return
        if (!session.canContinue) return

        activeChatJob?.cancel()
        val buffer = StringBuilder(existing.text)
        _uiState.update { state ->
            state.copy(
                phase = StudioPhase.Chatting(messageId = messageId, loadingModel = false),
                timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                    msg.copy(isStreaming = true, canContinue = false)
                },
            )
        }

        activeChatJob = scope.launch(ioDispatcher) {
            try {
                session.continueGeneration().collect { chunk ->
                    buffer.append(chunk)
                    val currentText = buffer.toString()
                    _uiState.update { state ->
                        state.copy(
                            timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                                msg.copy(text = currentText, isStreaming = true)
                            },
                        )
                    }
                }
                val stats = session.lastTurnStats.value
                val truncated = stats?.stopReason == ChatStopReason.MAX_TOKENS
                _uiState.update { state ->
                    state.copy(
                        phase = idlePhase(state.activeFile),
                        timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(
                                text = buffer.toString(),
                                isStreaming = false,
                                canContinue = truncated,
                                contextShifted = msg.contextShifted || stats?.contextShifted == true,
                                prefillMs = stats?.prefillMs,
                                firstTokenMs = stats?.firstTokenMs,
                                tokensPerSecond = stats?.tokensPerSecond,
                                generatedTokens = (msg.generatedTokens ?: 0) + (stats?.generatedTokens ?: 0),
                            )
                        },
                    )
                }
            } catch (_: ContextFullException) {
                _uiState.update { state ->
                    state.copy(
                        phase = idlePhase(state.activeFile),
                        timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(isStreaming = false, canContinue = false, isContextFull = true)
                        },
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { state ->
                    state.copy(
                        phase = idlePhase(state.activeFile),
                        timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(isStreaming = false, canContinue = false)
                        },
                    )
                }
            } catch (t: Throwable) {
                _uiState.update { state ->
                    state.copy(
                        phase = idlePhase(state.activeFile),
                        timeline = updateAssistantMessage(state.timeline, messageId) { msg ->
                            msg.copy(isStreaming = false, canContinue = false)
                        } + TimelineItem.ErrorCard(
                            id = newId("err"),
                            message = t.message ?: "Could not continue reply.",
                            recoveryAction = StudioErrorRecovery.NONE,
                            canRetry = false,
                        ),
                    )
                }
            } finally {
                activeChatJob = null
            }
        }
    }

    private fun handleStopChat() {
        chatSession?.stop()
        activeChatJob?.cancel()
        activeChatJob = null
    }

    private fun updateAssistantMessage(
        items: List<TimelineItem>,
        messageId: String,
        transform: (TimelineItem.AssistantMessage) -> TimelineItem.AssistantMessage,
    ): List<TimelineItem> = items.map { item ->
        if (item is TimelineItem.AssistantMessage && item.id == messageId) transform(item) else item
    }

    private fun idlePhase(info: ActiveFileInfo?): StudioPhase =
        if (info != null) StudioPhase.Ready(info) else StudioPhase.NoFile

    private fun handleConfirmLargeFill() {
        val pending = _uiState.value.pendingLargeFillConfirmation ?: return
        val info = _uiState.value.activeFile ?: return
        _uiState.update { it.copy(pendingLargeFillConfirmation = null) }
        launchDispatch(info = info, routing = pending.routing, commandText = pending.commandText)
    }

    private fun launchDispatch(
        info: ActiveFileInfo,
        routing: RoutingResult.Dispatch,
        commandText: String,
    ) {
        val filePath = sessionPort.getActiveVersionFilePath(info.sessionId)
        if (filePath == null) {
            setErrorState(info, "Active file is missing from session cache.", StudioErrorRecovery.PICK_ANOTHER_FILE, null)
            return
        }

        activeCancelFlag?.set(true)
        val jobCancelFlag = AtomicBoolean(false)
        activeCancelFlag = jobCancelFlag
        activeJob?.cancel()
        clearProgress()
        val skillDisplayName = SkillRegistry.findById(routing.skillId)?.displayName ?: routing.skillId
        _uiState.update {
            it.copy(
                phase = StudioPhase.Processing(
                    fileInfo = info,
                    skillId = routing.skillId,
                    statusLabel = "Running $skillDisplayName…",
                    progress = null,
                    cancellable = true,
                )
            )
        }

        activeJob = scope.launch(ioDispatcher) {
            val outcome = try {
                sharedMutex.withLock {
                    skillDispatchPort.dispatch(
                        activeFile = info,
                        filePath = filePath,
                        routing = routing,
                        modelState = _uiState.value.modelState,
                        isCancelled = { jobCancelFlag.get() },
                        onProgress = { update -> emitProgress(update) },
                    )
                }
            } catch (_: CancellationException) {
                StudioDispatchOutcome.Cancelled()
            } catch (t: Throwable) {
                StudioDispatchOutcome.Failed(
                    message = t.message ?: "Unexpected error.",
                    recoveryAction = StudioErrorRecovery.RETRY,
                )
            } finally {
                clearProgress()
            }

            when (outcome) {
                is StudioDispatchOutcome.ImageReady -> {
                    val preview = PendingResultPreview.Image(
                        skillId = outcome.skillId,
                        summary = outcome.summary,
                        beforePreviewPath = outcome.beforePreviewPath,
                        afterPreviewPath = outcome.afterPreviewPath,
                        stagedOutputPath = outcome.stagedOutputPath,
                        outputExtension = outcome.outputExtension,
                        outputMimeType = outcome.outputMimeType,
                        warnings = outcome.warnings,
                        notices = outcome.notices,
                    )
                    appendTimeline(
                        TimelineItem.ImageResultCard(
                            id = newId("img"),
                            skillId = outcome.skillId,
                            summary = outcome.summary,
                            beforePreviewPath = outcome.beforePreviewPath,
                            afterPreviewPath = outcome.afterPreviewPath,
                            stagedOutputPath = outcome.stagedOutputPath,
                            outputExtension = outcome.outputExtension,
                            outputMimeType = outcome.outputMimeType,
                            outputWidthPx = outcome.outputWidthPx,
                            outputHeightPx = outcome.outputHeightPx,
                            outputSizeKb = outcome.outputSizeKb,
                            targetMaxKb = outcome.targetMaxKb,
                            withinTargetBudget = outcome.withinTargetBudget,
                            passportInfo = outcome.passportInfo,
                            refinementChips = imageRefinementChipsFor(outcome.skillId, commandText),
                            warnings = outcome.warnings,
                            notices = outcome.notices,
                            accepted = false,
                        )
                    )
                    _uiState.update {
                        it.copy(phase = StudioPhase.HasResult(info, preview))
                    }
                }
                is StudioDispatchOutcome.SearchReady -> {
                    appendTimeline(
                        TimelineItem.SearchResultCard(
                            id = newId("search"),
                            query = outcome.query,
                            mode = outcome.mode,
                            hits = outcome.hits,
                            truncated = outcome.truncated,
                            warnings = outcome.warnings,
                            notices = outcome.notices,
                        )
                    )
                    _uiState.update { it.copy(phase = StudioPhase.Ready(info)) }
                }
                is StudioDispatchOutcome.SummaryReady -> {
                    appendTimeline(
                        TimelineItem.SummaryResultCard(
                            id = newId("summary"),
                            summaryText = outcome.summaryText,
                            sourceRangeLabel = outcome.sourceRangeLabel,
                            usedMapReduce = outcome.usedMapReduce,
                            refinementChips = summaryRefinementChips(),
                            warnings = outcome.warnings,
                            notices = outcome.notices,
                        )
                    )
                    _uiState.update { it.copy(phase = StudioPhase.Ready(info)) }
                }
                is StudioDispatchOutcome.PatchProposed -> {
                    val preview = PendingResultPreview.Patch(
                        proposal = outcome.proposal,
                        warnings = outcome.warnings,
                        notices = outcome.notices,
                    )
                    appendTimeline(
                        TimelineItem.PatchProposalCard(
                            id = newId("patch"),
                            proposal = outcome.proposal,
                            warnings = outcome.warnings,
                            notices = outcome.notices,
                            accepted = false,
                            rejected = false,
                        )
                    )
                    _uiState.update {
                        it.copy(phase = StudioPhase.HasResult(info, preview))
                    }
                }
                is StudioDispatchOutcome.RefusedOcrOnly -> {
                    appendTimeline(
                        TimelineItem.OcrCopyOnlyCard(
                            id = newId("ocr_copy"),
                            locationLabel = outcome.locationLabel,
                            reason = outcome.reason,
                            suggestedText = outcome.suggestedText,
                            notices = outcome.notices,
                        )
                    )
                    _uiState.update { it.copy(phase = StudioPhase.Ready(info)) }
                }
                is StudioDispatchOutcome.ModelMissing -> {
                    val state = _uiState.value.modelState
                    _uiState.update {
                        it.copy(
                            pendingModelSetupPrompt = true,
                            phase = StudioPhase.Ready(info),
                        )
                    }
                    appendTimeline(
                        TimelineItem.ModelSetupCard(
                            id = newId("model_setup"),
                            modelState = state,
                            message = outcome.message,
                            canImport = state !is ModelState.Importing && state !is ModelState.Verifying,
                        )
                    )
                }
                is StudioDispatchOutcome.Cancelled -> {
                    val alreadyCancelled = jobCancelFlag.get()
                    if (!alreadyCancelled) {
                        _uiState.update { it.copy(phase = StudioPhase.Ready(info)) }
                        appendTimeline(TimelineItem.AssistantMessage(newId("msg"), outcome.message))
                    }
                }
                is StudioDispatchOutcome.Failed -> {
                    setErrorState(
                        fileInfo = info,
                        message = outcome.message,
                        recoveryAction = outcome.recoveryAction,
                        retryEvent = StudioEvent.SendCommand(commandText),
                    )
                }
            }
        }
    }

    private fun handleAccept(cardId: String?) {
        val snapshot = currentSnapshot ?: return
        val fileInfo = _uiState.value.activeFile ?: buildActiveFileInfo(snapshot)
        if (cardId != null) {
            val targetCard = _uiState.value.timeline.firstOrNull { it.id == cardId }
            when (targetCard) {
                is TimelineItem.ImageResultCard -> {
                    val stagedPath = targetCard.stagedOutputPath ?: return
                    acceptImageVersion(
                        snapshot = snapshot,
                        fileInfo = fileInfo,
                        stagedOutputPath = stagedPath,
                        label = targetCard.summary,
                        extension = targetCard.outputExtension,
                        mimeType = targetCard.outputMimeType,
                        cardId = targetCard.id,
                    )
                    return
                }
                is TimelineItem.PatchProposalCard -> {
                    acceptPatchProposal(
                        snapshot = snapshot,
                        fileInfo = fileInfo,
                        proposal = targetCard.proposal,
                        cardId = targetCard.id,
                    )
                    return
                }
                else -> Unit
            }
        }
        val phase = _uiState.value.phase as? StudioPhase.HasResult
        if (phase != null) {
            when (val preview = phase.preview) {
                is PendingResultPreview.Image -> acceptImageVersion(
                    snapshot = snapshot,
                    fileInfo = phase.fileInfo,
                    stagedOutputPath = preview.stagedOutputPath,
                    label = preview.summary,
                    extension = preview.outputExtension,
                    mimeType = preview.outputMimeType,
                    cardId = null,
                )
                is PendingResultPreview.Patch -> acceptPatchProposal(
                    snapshot = snapshot,
                    fileInfo = phase.fileInfo,
                    proposal = preview.proposal,
                    cardId = null,
                )
            }
            return
        }
        // Fallback when phase is Ready (e.g. legacy Accept event after Undo): accept latest unaccepted card.
        val fallback = _uiState.value.timeline.lastOrNull {
            if (fileInfo.fileKind == SessionFileKind.DOCUMENT) {
                it is TimelineItem.PatchProposalCard && !it.accepted && !it.rejected
            } else {
                it is TimelineItem.ImageResultCard && !it.accepted && it.stagedOutputPath != null
            }
        } ?: return
        handleAccept(cardId = fallback.id)
    }

    private fun acceptImageVersion(
        snapshot: SessionSnapshot,
        fileInfo: ActiveFileInfo,
        stagedOutputPath: String,
        label: String,
        extension: String,
        mimeType: String,
        cardId: String?,
    ) {
        val commit = sessionPort.commitVersionFile(
            sessionId = snapshot.sessionId,
            sourcePath = stagedOutputPath,
            label = label,
            extension = extension,
            mimeType = mimeType,
        )
        when (commit) {
            is VersionCommitResult.Success -> {
                currentSnapshot = commit.snapshot
                val updatedInfo = buildActiveFileInfo(commit.snapshot)
                _uiState.update { state ->
                    state.copy(
                        activeFile = updatedInfo,
                        phase = StudioPhase.Ready(updatedInfo),
                        canUndo = computeCanUndo(commit.snapshot),
                        canRedo = computeCanRedo(commit.snapshot),
                        hasUnsavedEdits = true,
                        timeline = if (cardId != null) {
                            markCardAcceptedById(state.timeline, cardId)
                        } else {
                            markLastPendingCardAccepted(state.timeline)
                        },
                    )
                }
                _effects.tryEmit(StudioEffect.ShowMessage("Edit accepted."))
            }
            is VersionCommitResult.Failure -> {
                setErrorState(
                    fileInfo = fileInfo,
                    message = commit.reason.message,
                    recoveryAction = StudioErrorRecovery.RETRY,
                    retryEvent = if (cardId != null) StudioEvent.AcceptCard(cardId) else StudioEvent.Accept,
                )
            }
        }
    }

    private fun acceptPatchProposal(
        snapshot: SessionSnapshot,
        fileInfo: ActiveFileInfo,
        proposal: PatchProposal,
        cardId: String?,
    ) {
        val session = patchSession ?: patchSessionFactory(sessionPort.getPatchSessionFile(snapshot.sessionId)).also {
            patchSession = it
        }
        val accepted = session.accept(proposal)
        if (!accepted) {
            _effects.tryEmit(StudioEffect.ShowMessage("Patch limit reached. Export before adding more edits."))
            return
        }
        _uiState.update { state ->
            state.copy(
                phase = StudioPhase.Ready(fileInfo),
                canUndo = computeCanUndo(snapshot),
                canRedo = computeCanRedo(snapshot),
                hasUnsavedEdits = true,
                timeline = if (cardId != null) {
                    markCardAcceptedById(state.timeline, cardId)
                } else {
                    markLastPendingCardAccepted(state.timeline)
                },
            )
        }
        _effects.tryEmit(StudioEffect.ShowMessage("Patch added to edited copy."))
    }

    private fun handleRejectPatch(cardId: String) {
        val info = _uiState.value.activeFile
        _uiState.update { state ->
            val updatedTimeline = state.timeline.map { item ->
                if (item is TimelineItem.PatchProposalCard && item.id == cardId && !item.accepted) {
                    item.copy(rejected = true)
                } else {
                    item
                }
            }
            val nextPhase = if (state.phase is StudioPhase.HasResult && info != null) {
                StudioPhase.Ready(info)
            } else {
                state.phase
            }
            state.copy(
                phase = nextPhase,
                timeline = updatedTimeline,
            )
        }
        _effects.tryEmit(StudioEffect.ShowMessage("Proposal discarded."))
    }

    private fun imageRefinementChipsFor(
        skillId: String,
        commandText: String = "",
    ): List<ClarificationChip> = when (skillId) {
        SkillRegistry.ID_PASSPORT_PHOTO -> listOf(
            ClarificationChip("ref_blue_bg", "Light blue bg", "passport photo light blue background"),
            ClarificationChip("ref_smaller", "Smaller size", "compress photo under 50kb"),
        )
        SkillRegistry.ID_RECOLOR_GARMENT -> {
            val lower = commandText.lowercase()
            when {
                lower.contains("navy") -> listOf(
                    ClarificationChip("ref_maroon", "Maroon", "change shirt color to maroon"),
                    ClarificationChip("ref_green", "Forest green", "change shirt color to forest green"),
                )
                lower.contains("maroon") -> listOf(
                    ClarificationChip("ref_navy", "Navy blue", "change shirt color to navy blue"),
                    ClarificationChip("ref_green", "Forest green", "change shirt color to forest green"),
                )
                else -> listOf(
                    ClarificationChip("ref_navy", "Navy blue", "change shirt color to navy blue"),
                    ClarificationChip("ref_maroon", "Maroon", "change shirt color to maroon"),
                )
            }
        }
        SkillRegistry.ID_RESIZE_COMPRESS_PHOTO -> listOf(
            ClarificationChip("ref_smaller_50", "Under 50 KB", "compress photo under 50kb"),
            ClarificationChip("ref_passport", "Passport photo", "US visa photo white background"),
        )
        SkillRegistry.ID_REMOVE_BACKGROUND -> listOf(
            ClarificationChip("ref_white_bg", "White bg", "replace background with white"),
            ClarificationChip("ref_grey_bg", "Light grey bg", "replace background with light grey"),
        )
        else -> listOf(
            ClarificationChip("ref_diff_color", "Different colour", "change shirt color to navy blue"),
            ClarificationChip("ref_smaller", "Smaller size", "compress photo under 50kb"),
        )
    }

    private fun summaryRefinementChips(): List<ClarificationChip> = listOf(
        ClarificationChip("sum_detailed", "Detailed summary", "detailed summary"),
        ClarificationChip("sum_range", "Summarize another range", "summarize pages 1-2"),
    )

    private fun handleUndo() {
        val snapshot = currentSnapshot ?: return
        val info = _uiState.value.activeFile ?: return
        if (info.fileKind == SessionFileKind.DOCUMENT && patchSession?.canUndo == true) {
            patchSession?.undo()
            val hasEdits = (patchSession?.acceptedPatches?.isNotEmpty() == true)
            _uiState.update {
                it.copy(
                    canUndo = computeCanUndo(snapshot),
                    canRedo = computeCanRedo(snapshot),
                    hasUnsavedEdits = hasEdits,
                    timeline = markLastAcceptedCard(it.timeline, accepted = false, isDocument = true),
                )
            }
            return
        }
        val updated = sessionPort.undo(snapshot.sessionId) ?: return
        currentSnapshot = updated
        val updatedInfo = buildActiveFileInfo(updated)
        _uiState.update {
            it.copy(
                activeFile = updatedInfo,
                phase = StudioPhase.Ready(updatedInfo),
                canUndo = computeCanUndo(updated),
                canRedo = computeCanRedo(updated),
                hasUnsavedEdits = updated.activeVersionIndex > 0,
                timeline = markLastAcceptedCard(it.timeline, accepted = false, isDocument = false),
            )
        }
    }

    private fun handleRedo() {
        val snapshot = currentSnapshot ?: return
        val info = _uiState.value.activeFile ?: return
        if (info.fileKind == SessionFileKind.DOCUMENT && patchSession?.canRedo == true) {
            patchSession?.redo()
            _uiState.update {
                it.copy(
                    canUndo = computeCanUndo(snapshot),
                    canRedo = computeCanRedo(snapshot),
                    hasUnsavedEdits = patchSession?.acceptedPatches?.isNotEmpty() == true,
                    timeline = markLastAcceptedCard(it.timeline, accepted = true, isDocument = true),
                )
            }
            return
        }
        val updated = sessionPort.redo(snapshot.sessionId) ?: return
        currentSnapshot = updated
        val updatedInfo = buildActiveFileInfo(updated)
        _uiState.update {
            it.copy(
                activeFile = updatedInfo,
                phase = StudioPhase.Ready(updatedInfo),
                canUndo = computeCanUndo(updated),
                canRedo = computeCanRedo(updated),
                hasUnsavedEdits = updated.activeVersionIndex > 0,
                timeline = markLastAcceptedCard(it.timeline, accepted = true, isDocument = false),
            )
        }
    }

    private fun handleExportRequest(requestedFormat: StudioExportFormat?) {
        val snapshot = currentSnapshot ?: return
        val info = _uiState.value.activeFile ?: return
        val format = requestedFormat ?: if (info.fileKind == SessionFileKind.IMAGE) {
            StudioExportFormat.IMAGE_ACTIVE
        } else {
            StudioExportFormat.DOCUMENT_MARKDOWN
        }
        val suggested = sessionPort.getSuggestedSaveName(snapshot.sessionId, format)
            ?: "${info.displayName.substringBeforeLast('.')}_edited.${format.extension}"
        val mime = if (format == StudioExportFormat.IMAGE_ACTIVE) {
            snapshot.activeVersion?.mimeType ?: format.mimeType
        } else {
            format.mimeType
        }
        _effects.tryEmit(StudioEffect.OpenSaveAs(suggested, mime, format))
    }

    private fun handleExportDestination(event: StudioEvent.ExportDestinationSelected) {
        val snapshot = currentSnapshot ?: return
        val info = _uiState.value.activeFile ?: return
        clearProgress()
        _uiState.update {
            it.copy(
                phase = StudioPhase.Processing(
                    fileInfo = info,
                    skillId = INTERNAL_EXPORT_ID,
                    statusLabel = "Preparing export…",
                    progress = null,
                    cancellable = false,
                )
            )
        }
        scope.launch(ioDispatcher) {
            try {
                val patched = if (info.fileKind == SessionFileKind.DOCUMENT) {
                    val baseParagraphs = documentIngestPort.getAllParagraphs(snapshot.sessionId)
                    patchSession?.applyTo(baseParagraphs) ?: baseParagraphs
                } else {
                    null
                }
                val patchCount = patchSession?.acceptedPatches?.size ?: 0
                when (val res = exportPort.export(
                    sessionId = snapshot.sessionId,
                    activeFile = info,
                    destinationUri = event.destinationUri,
                    format = event.format,
                    patchedParagraphs = patched,
                    appliedPatchCount = patchCount,
                    onProgress = { update -> emitProgress(update) },
                )) {
                    is SaveResult.Saved -> {
                        _uiState.update {
                            it.copy(
                                hasUnsavedEdits = false,
                                phase = StudioPhase.Ready(info),
                            )
                        }
                        _effects.tryEmit(StudioEffect.ShowMessage("Saved ${res.suggestedFileName}"))
                    }
                    is SaveResult.Error -> {
                        setErrorState(
                            fileInfo = info,
                            message = res.reason.message,
                            recoveryAction = StudioErrorRecovery.RETRY,
                            retryEvent = event,
                        )
                    }
                }
            } finally {
                clearProgress()
            }
        }
    }

    private fun handleCancel() {
        activeCancelFlag?.set(true)
        activeCancelFlag = null
        activeJob?.cancel()
        activeJob = null
        clearProgress()
        val info = _uiState.value.activeFile
        if (info != null) {
            _uiState.update { it.copy(phase = StudioPhase.Ready(info)) }
            appendTimeline(TimelineItem.AssistantMessage(newId("msg"), "Cancelled."))
        } else {
            _uiState.update { it.copy(phase = StudioPhase.NoFile) }
        }
    }

    private fun handleRemovePendingAttachment() {
        val removedMsgId = pendingAttachmentMessageId
        pendingAttachmentMessageId = null
        closeCurrentSessionInternal(clearTimeline = false)
        if (removedMsgId != null) {
            _uiState.update { state ->
                state.copy(
                    timeline = state.timeline.filterNot { it.id == removedMsgId },
                )
            }
        }
    }

    private fun handleRemoveActiveFile(forceDiscard: Boolean) {
        if (_uiState.value.hasUnsavedEdits && !forceDiscard) {
            _uiState.update {
                it.copy(
                    pendingDiscardConfirmation = true,
                    pendingDiscardMode = DiscardConfirmationMode.REMOVE_FILE,
                )
            }
            return
        }
        pendingAttachmentMessageId = null
        closeCurrentSessionInternal(clearTimeline = false)
    }

    private fun handleCloseSession(forceDiscard: Boolean) {
        if (_uiState.value.hasUnsavedEdits && !forceDiscard) {
            _uiState.update {
                it.copy(
                    pendingDiscardConfirmation = true,
                    pendingDiscardMode = DiscardConfirmationMode.NEW_CHAT,
                )
            }
            return
        }
        closeCurrentSessionInternal(clearTimeline = true)
    }

    private fun closeCurrentSessionInternal(clearTimeline: Boolean = true) {
        activeCancelFlag?.set(true)
        activeCancelFlag = null
        activeJob?.cancel()
        activeJob = null
        clearProgress()
        if (clearTimeline) {
            chatSession?.stop()
            activeChatJob?.cancel()
            activeChatJob = null
            pendingAttachmentMessageId = null
        }
        val sessionId = currentSnapshot?.sessionId
        if (sessionId != null) {
            patchSession?.clear()
            documentIngestPort.closeDocumentStore(sessionId)
            sessionPort.closeSession(sessionId)
        }
        currentSnapshot = null
        patchSession = null
        if (clearTimeline) {
            pendingCommandAfterAttach = null
            chatSession?.let { session ->
                scope.launch(ioDispatcher) {
                    runCatching { session.reset() }
                }
            }
        }
        _uiState.update { current ->
            if (clearTimeline) {
                StudioUiState(modelState = current.modelState)
            } else {
                current.copy(
                    activeFile = null,
                    hasPendingAttachmentInComposer = false,
                    phase = if (activeChatJob != null) current.phase else StudioPhase.NoFile,
                    canUndo = false,
                    canRedo = false,
                    hasUnsavedEdits = false,
                    pendingDiscardConfirmation = false,
                    pendingDiscardMode = DiscardConfirmationMode.NEW_CHAT,
                    pendingPasswordPrompt = null,
                    pendingLargeFillConfirmation = null,
                )
            }
        }
    }

    private fun emitProgress(update: StudioProgressUpdate) {
        if (progressThrottle.shouldEmit(update)) {
            _progressState.value = update
        }
    }

    private fun clearProgress() {
        progressThrottle.reset()
        _progressState.value = null
    }

    private fun modelStatusMessage(state: ModelState): String = when (state) {
        is ModelState.Ready -> "AI model is ready. You can ask to summarize again."
        ModelState.NotInstalled -> "Summarizing needs the offline AI model. You can import a GGUF file or keep using search and photo edits."
        is ModelState.Downloading -> "Downloading AI model (${(state.progress * 100).toInt()}%)…"
        is ModelState.AwaitingUserConfirmation -> state.message
        is ModelState.Importing -> "Importing AI model (${(state.progress * 100).toInt()}%)…"
        is ModelState.Verifying -> state.message
        is ModelState.Error -> "AI model unavailable: ${state.message}"
    }

    private fun chatModelStatusMessage(state: ModelState): String = when (state) {
        is ModelState.Ready -> "AI model is ready. You can ask your question again."
        ModelState.NotInstalled -> "General chat needs the offline AI model. Download or import a GGUF file to chat — photo edits and document search still work right away."
        is ModelState.Downloading -> "Downloading AI model (${(state.progress * 100).toInt()}%)…"
        is ModelState.AwaitingUserConfirmation -> state.message
        is ModelState.Importing -> "Importing AI model (${(state.progress * 100).toInt()}%)…"
        is ModelState.Verifying -> state.message
        is ModelState.Error -> "AI model unavailable: ${state.message}"
    }

    private fun handleRetry() {
        val retry = (_uiState.value.phase as? StudioPhase.Error)?.retryEvent ?: return
        onEvent(retry)
    }

    private fun handleRestoreLastSession() {
        scope.launch(ioDispatcher) {
            val restorable = sessionPort.listRestorableSessions().firstOrNull() ?: return@launch
            val restored = sessionPort.restoreSession(restorable.sessionId) ?: return@launch
            currentSnapshot = restored
            val session = patchSessionFactory(sessionPort.getPatchSessionFile(restored.sessionId))
            patchSession = session
            val info = buildActiveFileInfo(restored)
            val hasEdits = restored.activeVersionIndex > 0 || session.acceptedPatches.isNotEmpty()
            _uiState.update {
                it.copy(
                    activeFile = info,
                    phase = StudioPhase.Ready(info),
                    canUndo = computeCanUndo(restored),
                    canRedo = computeCanRedo(restored),
                    hasUnsavedEdits = hasEdits,
                    timeline = listOf(
                        TimelineItem.AssistantMessage(
                            id = newId("msg"),
                            text = "Restored previous session: ${info.displayName}.",
                        )
                    ),
                )
            }
        }
    }

    private fun checkLargeInpaintBox(
        info: ActiveFileInfo,
        routing: RoutingResult.Dispatch,
        commandText: String,
    ): LargeFillConfirmationState? {
        val raw = routing.slots["bounding_box"] as? List<*> ?: return null
        if (raw.size != 4) return null
        val coords = raw.mapNotNull {
            when (it) {
                is Number -> it.toInt()
                is String -> it.trim().toIntOrNull()
                else -> null
            }
        }
        if (coords.size != 4) return null
        val filePath = sessionPort.getActiveVersionFilePath(info.sessionId)
        val dims = filePath?.let { sessionPort.readImageDimensions(it) }
            ?: if (info.imageWidthPx != null && info.imageHeightPx != null) {
                StudioImageDimensions(info.imageWidthPx, info.imageHeightPx)
            } else {
                return null
            }
        val boxW = abs(coords[2] - coords[0])
        val boxH = abs(coords[3] - coords[1])
        val isLarge = boxW > dims.widthPx * largeAreaSideFraction ||
            boxH > dims.heightPx * largeAreaSideFraction
        if (!isLarge) return null
        val summary = "Selected area (${boxW}×${boxH} px) is large for this ${dims.widthPx}×${dims.heightPx} px photo. Large fills can show visible seams."
        return LargeFillConfirmationState(
            commandText = commandText,
            routing = routing,
            boxWidthPx = boxW,
            boxHeightPx = boxH,
            imageWidthPx = dims.widthPx,
            imageHeightPx = dims.heightPx,
            areaSummary = summary,
        )
    }

    private fun buildActiveFileInfo(snapshot: SessionSnapshot): ActiveFileInfo {
        val filePath = sessionPort.getActiveVersionFilePath(snapshot.sessionId)
        val dims = if (snapshot.fileKind == SessionFileKind.IMAGE && filePath != null) {
            sessionPort.readImageDimensions(filePath)
        } else {
            null
        }
        return ActiveFileInfo(
            sessionId = snapshot.sessionId,
            displayName = snapshot.originalDisplayName.ifBlank { "Untitled" },
            fileKind = snapshot.fileKind,
            mimeType = snapshot.activeVersion?.mimeType ?: snapshot.originalMimeType,
            sizeBytes = snapshot.activeVersion?.sizeBytes ?: snapshot.originalSizeBytes,
            activeVersionLabel = snapshot.activeVersion?.label ?: "Original",
            activeVersionCount = snapshot.versions.size,
            thumbnailPath = sessionPort.getThumbnailFilePath(snapshot.sessionId, snapshot),
            imageWidthPx = dims?.widthPx,
            imageHeightPx = dims?.heightPx,
        )
    }

    private fun computeCanUndo(snapshot: SessionSnapshot): Boolean =
        if (snapshot.fileKind == SessionFileKind.DOCUMENT) {
            (patchSession?.canUndo == true) || snapshot.canUndo
        } else {
            snapshot.canUndo
        }

    private fun computeCanRedo(snapshot: SessionSnapshot): Boolean =
        if (snapshot.fileKind == SessionFileKind.DOCUMENT) {
            (patchSession?.canRedo == true) || snapshot.canRedo
        } else {
            snapshot.canRedo
        }

    private fun setErrorState(
        fileInfo: ActiveFileInfo?,
        message: String,
        recoveryAction: StudioErrorRecovery,
        retryEvent: StudioEvent?,
    ) {
        _uiState.update {
            it.copy(
                phase = StudioPhase.Error(
                    fileInfo = fileInfo,
                    message = message,
                    recoveryAction = recoveryAction,
                    retryEvent = retryEvent,
                )
            )
        }
        appendTimeline(
            TimelineItem.ErrorCard(
                id = newId("err"),
                message = message,
                recoveryAction = recoveryAction,
                canRetry = retryEvent != null,
            )
        )
    }

    private fun appendTimeline(item: TimelineItem) {
        _uiState.update { it.copy(timeline = it.timeline + item) }
    }

    private fun markLastAcceptedCard(
        items: List<TimelineItem>,
        accepted: Boolean,
        isDocument: Boolean,
    ): List<TimelineItem> {
        val idx = items.indexOfLast {
            if (isDocument) {
                it is TimelineItem.PatchProposalCard && it.accepted != accepted && !it.rejected
            } else {
                it is TimelineItem.ImageResultCard && it.accepted != accepted
            }
        }
        if (idx < 0) return items
        return items.toMutableList().apply {
            val target = this[idx]
            this[idx] = when (target) {
                is TimelineItem.ImageResultCard -> target.copy(accepted = accepted)
                is TimelineItem.PatchProposalCard -> target.copy(accepted = accepted)
                else -> target
            }
        }
    }

    private fun markCardAcceptedById(items: List<TimelineItem>, cardId: String): List<TimelineItem> =
        items.map { item ->
            if (item.id != cardId) return@map item
            when (item) {
                is TimelineItem.ImageResultCard -> item.copy(accepted = true)
                is TimelineItem.PatchProposalCard -> item.copy(accepted = true, rejected = false)
                else -> item
            }
        }

    private fun markLastPendingCardAccepted(items: List<TimelineItem>): List<TimelineItem> {
        val idx = items.indexOfLast {
            (it is TimelineItem.ImageResultCard && !it.accepted) ||
                (it is TimelineItem.PatchProposalCard && !it.accepted)
        }
        if (idx < 0) return items
        return items.toMutableList().apply {
            val target = this[idx]
            this[idx] = when (target) {
                is TimelineItem.ImageResultCard -> target.copy(accepted = true)
                is TimelineItem.PatchProposalCard -> target.copy(accepted = true)
                else -> target
            }
        }
    }

    private fun defaultAlternativesFor(kind: SessionFileKind): List<ClarificationChip> =
        if (kind == SessionFileKind.IMAGE) {
            listOf(
                ClarificationChip("alt_passport", "Passport photo", "US visa photo white background"),
                ClarificationChip("alt_compress", "Compress under 50 KB", "compress photo under 50kb"),
                ClarificationChip("alt_bg", "White background", "replace background with white"),
            )
        } else {
            listOf(
                ClarificationChip("alt_summary", "Summarize", "summarize document"),
                ClarificationChip("alt_search", "Search text", "search for total"),
            )
        }

    private fun newId(prefix: String): String = "${prefix}_${nextId.getAndIncrement()}"

    companion object {
        const val INTERNAL_INGEST_ID = "internal_document_ingest"
        const val INTERNAL_EXPORT_ID = "internal_export"
        const val PROGRESS_THROTTLE_MS = 100L
        const val LARGE_AREA_SIDE_FRACTION = 0.15f
        const val SIMPLE_ENGLISH_LANGUAGE = "simple English"
        const val TAMIL_ENGLISH_FALLBACK_REPLY =
            "Okay, I'll answer in simple English. What would you like help with?"
        const val UNSUPPORTED_WEB_OR_LIVE_ID = "web_or_live_info"
        const val ASK_AI_CHIP_LABEL = "Ask AI"
        const val ATTACH_REQUIRED_MESSAGE = "Attach a photo or document first, and I'll run this right away."
        const val OFFLINE_LIVE_INFO_MESSAGE =
            "I run fully offline with no internet access, so I can't check live information like weather, news, prices, or scores."
    }
}
