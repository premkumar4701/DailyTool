package io.github.premkumar4701.dailytool.feature.studio

import com.arm.aichat.ContextFullException
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.session.SaveResult
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.core.storage.session.SessionSnapshot
import io.github.premkumar4701.dailytool.core.storage.session.SessionVersion
import io.github.premkumar4701.dailytool.core.storage.session.StageResult
import io.github.premkumar4701.dailytool.core.storage.session.VersionCommitResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.llm.ChatSession
import io.github.premkumar4701.dailytool.engine.llm.ChatStopReason
import io.github.premkumar4701.dailytool.engine.llm.ChatTurnStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

private class FakeChatSession(
    private val chunks: List<String> = listOf("Answer", " text."),
    private val stopReason: ChatStopReason = ChatStopReason.END_OF_TURN,
    private val throwError: Throwable? = null,
    private val delayMs: Long = 0L,
    override var isModelLoaded: Boolean = true,
) : ChatSession {
    private val _stats = MutableStateFlow<ChatTurnStats?>(null)
    override val lastTurnStats: StateFlow<ChatTurnStats?> = _stats.asStateFlow()

    private val _loading = MutableStateFlow(false)
    override val isLoadingModel: StateFlow<Boolean> = _loading.asStateFlow()

    override var canContinue: Boolean = false
    val sentMessages = mutableListOf<String>()
    var lastReplyLanguage: String? = null
    var stopCalls = 0
    var resetCalls = 0

    override fun start(systemPrompt: String) = Unit

    override fun setReplyLanguage(language: String?) {
        lastReplyLanguage = language
    }

    override fun send(userMessage: String): Flow<String> = flow {
        sentMessages += userMessage
        throwError?.let { throw it }
        for (c in chunks) {
            if (delayMs > 0L) delay(delayMs)
            emit(c)
        }
        canContinue = stopReason == ChatStopReason.MAX_TOKENS
        _stats.value = ChatTurnStats(
            turnNumber = sentMessages.size,
            prefillMs = 150L,
            firstTokenMs = 180L,
            totalMs = 400L,
            generatedTokens = chunks.size,
            tokensPerSecond = 10f,
            stopReason = stopReason,
            contextShifted = false,
            contextPositionsUsed = 120,
            contextCapacity = 2048,
        )
    }

    override fun continueGeneration(): Flow<String> = flow {
        canContinue = false
        emit(" continued.")
    }

    override fun stop() {
        stopCalls++
    }

    override suspend fun reset() {
        resetCalls++
        sentMessages.clear()
        canContinue = false
        _stats.value = null
    }
}

private class StubSessionPort : StudioSessionPort {
    override fun startSessionFromUri(uriString: String, fileKind: SessionFileKind): StageResult {
        val snap = SessionSnapshot(
            sessionId = "s1",
            fileKind = fileKind,
            originalDisplayName = "photo.jpg",
            originalExtension = "jpg",
            originalMimeType = "image/jpeg",
            originalSizeBytes = 1000L,
            createdAtMs = 0L,
            lastAccessedAtMs = 0L,
            versions = listOf(
                SessionVersion(
                    versionId = "v0",
                    sequenceNumber = 0,
                    label = "Original",
                    fileName = "v0.jpg",
                    sizeBytes = 1000L,
                    mimeType = "image/jpeg",
                    thumbnailFileName = null,
                    createdAtMs = 0L,
                )
            ),
            activeVersionIndex = 0,
        )
        return StageResult.Success(snap)
    }
    override fun listRestorableSessions(): List<SessionSnapshot> = emptyList()
    override fun restoreSession(sessionId: String): SessionSnapshot? = null
    override fun commitVersionFile(
        sessionId: String,
        sourcePath: String,
        label: String,
        extension: String?,
        mimeType: String?,
    ): VersionCommitResult = error("unused")
    override fun undo(sessionId: String): SessionSnapshot? = null
    override fun redo(sessionId: String): SessionSnapshot? = null
    override fun getActiveVersionFilePath(sessionId: String): String? = "/tmp/fake.jpg"
    override fun getThumbnailFilePath(sessionId: String, snapshot: SessionSnapshot): String? = null
    override fun getPatchSessionFile(sessionId: String): File? = null
    override fun getSuggestedSaveName(sessionId: String, format: StudioExportFormat): String? = null
    override fun saveActiveVersionToUri(sessionId: String, destinationUri: String): SaveResult = error("unused")
    override fun closeSession(sessionId: String) = Unit
    override fun readImageDimensions(filePath: String): StudioImageDimensions? = StudioImageDimensions(800, 800)
}

private class StubIngestPort : StudioDocumentIngestPort {
    override suspend fun ingest(
        sessionId: String,
        filePath: String,
        mimeType: String,
        fileName: String,
        password: String?,
        isCancelled: () -> Boolean,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): DocumentIngestResult = error("unused")
    override fun getAllParagraphs(sessionId: String): List<DocumentParagraph> = emptyList()
    override fun closeDocumentStore(sessionId: String) = Unit
}

private class StubDispatchPort : StudioSkillDispatchPort {
    var dispatchCount = 0
    override suspend fun dispatch(
        activeFile: ActiveFileInfo,
        filePath: String,
        routing: RoutingResult.Dispatch,
        modelState: ModelState,
        isCancelled: () -> Boolean,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): StudioDispatchOutcome {
        dispatchCount++
        return StudioDispatchOutcome.Cancelled("stub")
    }
}

private class StubExportPort : StudioExportPort {
    override suspend fun export(
        sessionId: String,
        activeFile: ActiveFileInfo,
        destinationUri: String,
        format: StudioExportFormat,
        patchedParagraphs: List<DocumentParagraph>?,
        appliedPatchCount: Int,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): SaveResult = error("unused")
}

@OptIn(ExperimentalCoroutinesApi::class)
class StudioChatRoutingTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var scope: CoroutineScope

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        scope = CoroutineScope(SupervisorJob() + testDispatcher)
    }

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun makeVm(
        modelState: ModelState = ModelState.Ready("/models/qwen.gguf", "qwen"),
        chatSession: FakeChatSession = FakeChatSession(),
    ): Triple<StudioViewModel, FakeChatSession, StubDispatchPort> {
        val dispatch = StubDispatchPort()
        val vm = StudioViewModel(
            sessionPort = StubSessionPort(),
            documentIngestPort = StubIngestPort(),
            skillDispatchPort = dispatch,
            exportPort = StubExportPort(),
            modelStateFlow = MutableStateFlow(modelState),
            ioDispatcher = testDispatcher,
            externalScope = scope,
            chatSession = chatSession,
        )
        return Triple(vm, chatSession, dispatch)
    }

    @Test
    fun `question with no file routes to general chat`() = runTest(testDispatcher) {
        val (vm, chat, dispatch) = makeVm()
        vm.onEvent(StudioEvent.SendCommand("What is photosynthesis?"))
        advanceUntilIdle()

        assertEquals(listOf("What is photosynthesis?"), chat.sentMessages)
        assertEquals(0, dispatch.dispatchCount)
        val reply = vm.uiState.value.timeline.filterIsInstance<TimelineItem.AssistantMessage>().single()
        assertTrue(reply.isChatReply)
        assertFalse(reply.isStreaming)
        assertEquals("Answer text.", reply.text)
    }

    @Test
    fun `make a US visa photo with no file prompts to attach instead of chatting`() = runTest(testDispatcher) {
        val (vm, chat, _) = makeVm()
        vm.onEvent(StudioEvent.SendCommand("make a US visa photo"))
        advanceUntilIdle()

        assertTrue(chat.sentMessages.isEmpty())
        assertTrue(vm.uiState.value.timeline.any { it is TimelineItem.AttachRequiredCard })
    }

    @Test
    fun `live info returns fixed offline message without calling chat model`() = runTest(testDispatcher) {
        val (vm, chat, _) = makeVm()
        vm.onEvent(StudioEvent.SendCommand("what's the weather"))
        advanceUntilIdle()

        assertTrue(chat.sentMessages.isEmpty())
        val msg = vm.uiState.value.timeline.filterIsInstance<TimelineItem.AssistantMessage>().single()
        assertFalse(msg.isChatReply)
        assertEquals(StudioViewModel.OFFLINE_LIVE_INFO_MESSAGE, msg.text)
    }

    @Test
    fun `vague prompt with file attached shows chips plus Ask AI chip`() = runTest(testDispatcher) {
        val (vm, chat, dispatch) = makeVm()
        vm.onEvent(StudioEvent.FileSelected("content://doc/photo.jpg", SessionFileKind.IMAGE, "photo.jpg", "image/jpeg"))
        advanceUntilIdle()

        vm.onEvent(StudioEvent.SendCommand("hmm hello"))
        advanceUntilIdle()

        assertTrue(chat.sentMessages.isEmpty())
        assertEquals(0, dispatch.dispatchCount)
        val clarify = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ClarificationCard>().single()
        val askAi = clarify.chips.firstOrNull { it.label == StudioViewModel.ASK_AI_CHIP_LABEL }
        assertTrue("Expected Ask AI chip", askAi != null)
        assertTrue(askAi!!.forceChat)

        vm.onEvent(StudioEvent.TapChip(askAi))
        advanceUntilIdle()
        assertEquals(listOf("hmm hello"), chat.sentMessages)
    }

    @Test
    fun `question with file attached routes directly to chat`() = runTest(testDispatcher) {
        val (vm, chat, dispatch) = makeVm()
        vm.onEvent(StudioEvent.FileSelected("content://doc/photo.jpg", SessionFileKind.IMAGE, "photo.jpg", "image/jpeg"))
        advanceUntilIdle()

        vm.onEvent(StudioEvent.SendCommand("why is the sky blue?"))
        advanceUntilIdle()

        assertEquals(listOf("why is the sky blue?"), chat.sentMessages)
        assertEquals(0, dispatch.dispatchCount)
    }

    @Test
    fun `model missing shows ModelSetupCard without calling chat`() = runTest(testDispatcher) {
        val (vm, chat, _) = makeVm(modelState = ModelState.NotInstalled)
        vm.onEvent(StudioEvent.SendCommand("explain gravity"))
        advanceUntilIdle()

        assertTrue(chat.sentMessages.isEmpty())
        assertTrue(vm.uiState.value.timeline.any { it is TimelineItem.ModelSetupCard })
    }

    @Test
    fun `context overflow marks message context full and New chat resets session`() = runTest(testDispatcher) {
        val (vm, chat, _) = makeVm(chatSession = FakeChatSession(throwError = ContextFullException()))
        vm.onEvent(StudioEvent.SendCommand("tell me more"))
        advanceUntilIdle()

        val reply = vm.uiState.value.timeline.filterIsInstance<TimelineItem.AssistantMessage>().single()
        assertTrue(reply.isContextFull)

        vm.onEvent(StudioEvent.CloseSession(forceDiscard = true))
        advanceUntilIdle()
        assertEquals(1, chat.resetCalls)
        assertTrue(vm.uiState.value.timeline.isEmpty())
    }

    @Test
    fun `answer in Tamil falls back to simple English with fixed reply and one-time note`() = runTest(testDispatcher) {
        val (vm, chat, _) = makeVm()
        vm.onEvent(StudioEvent.SendCommand("answer in Tamil"))
        advanceUntilIdle()

        assertEquals(StudioViewModel.SIMPLE_ENGLISH_LANGUAGE, chat.lastReplyLanguage)
        assertEquals(StudioViewModel.SIMPLE_ENGLISH_LANGUAGE, vm.uiState.value.replyLanguage)
        // Bare Tamil directive answers deterministically in English without calling the LLM.
        assertTrue(chat.sentMessages.isEmpty())
        assertTrue(vm.uiState.value.timeline.none { it is TimelineItem.UnsupportedCard })
        val firstReply = vm.uiState.value.timeline.filterIsInstance<TimelineItem.AssistantMessage>().single()
        assertEquals(StudioViewModel.TAMIL_ENGLISH_FALLBACK_REPLY, firstReply.text)
        assertTrue(firstReply.tamilAccuracyNotice)

        vm.onEvent(StudioEvent.SendCommand("Tell me about Chennai"))
        advanceUntilIdle()
        assertEquals(listOf("Tell me about Chennai"), chat.sentMessages)
        val replies = vm.uiState.value.timeline.filterIsInstance<TimelineItem.AssistantMessage>()
        assertEquals(2, replies.size)
        assertFalse(replies.last().tamilAccuracyNotice)
    }

    @Test
    fun `reply in Hindi stays Hindi while explain in Tanglish falls back to simple English`() = runTest(testDispatcher) {
        val (vm, chat, _) = makeVm()
        vm.onEvent(StudioEvent.SendCommand("reply in Hindi"))
        advanceUntilIdle()
        assertEquals("Hindi", chat.lastReplyLanguage)
        assertTrue(vm.uiState.value.timeline.none { it is TimelineItem.UnsupportedCard })

        vm.onEvent(StudioEvent.SendCommand("explain in Tanglish"))
        advanceUntilIdle()
        assertEquals(StudioViewModel.SIMPLE_ENGLISH_LANGUAGE, chat.lastReplyLanguage)
        assertTrue(vm.uiState.value.timeline.none { it is TimelineItem.UnsupportedCard })
    }

    @Test
    fun `Tamil script question with file attached routes directly to chat`() = runTest(testDispatcher) {
        val (vm, chat, dispatch) = makeVm()
        vm.onEvent(StudioEvent.FileSelected("content://doc/photo.jpg", SessionFileKind.IMAGE, "photo.jpg", "image/jpeg"))
        advanceUntilIdle()

        vm.onEvent(StudioEvent.SendCommand("தமிழ்நாடு தலைநகரம் என்ன"))
        advanceUntilIdle()

        assertEquals(1, chat.sentMessages.size)
        assertEquals(0, dispatch.dispatchCount)
        assertTrue(vm.uiState.value.timeline.filterIsInstance<TimelineItem.AssistantMessage>().last().tamilAccuracyNotice)
    }

    @Test
    fun `translate without file routes to chat while translate with file shows unsupported card`() = runTest(testDispatcher) {
        val (vm, chat, _) = makeVm()
        vm.onEvent(StudioEvent.SendCommand("translate hello to tamil"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.timeline.none { it is TimelineItem.UnsupportedCard })
        assertEquals(1, chat.sentMessages.size)

        vm.onEvent(StudioEvent.FileSelected("content://doc/photo.jpg", SessionFileKind.IMAGE, "photo.jpg", "image/jpeg"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("translate this pdf into tamil"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.timeline.any { it is TimelineItem.UnsupportedCard })
    }
}
