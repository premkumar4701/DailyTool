package io.github.premkumar4701.dailytool.engine.llm

import com.arm.aichat.ContextFullException
import com.arm.aichat.InferenceEngine
import io.github.premkumar4701.dailytool.engine.llm.model.LlmChatTurnMeta
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmLoadConfig
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.FileNotFoundException
import java.time.LocalDateTime

private class FakeChatLlmEngine(
    private val replyChunks: List<String> = listOf("Paris", " is", " the", " capital."),
    private val continueChunks: List<String> = listOf(" More", " details."),
    private val metaToReturn: LlmChatTurnMeta = LlmChatTurnMeta(
        prefillMs = 120L,
        stopReasonCode = LlmChatTurnMeta.STOP_EOG,
        contextShifted = false,
        generatedTokens = 4,
        currentPositionsUsed = 140,
        contextCapacity = 2048,
    ),
    private val delayPerChunkMs: Long = 0L,
    private val throwOnSend: Throwable? = null,
) : LlmEngine {
    private val _state = MutableStateFlow<LlmState>(LlmState.NotLoaded)
    override val state: StateFlow<LlmState> = _state.asStateFlow()

    var loadCount = 0
    var prepareCount = 0
    var sendCount = 0
    var resetCount = 0
    var cancelCount = 0
    var lastUserMessage: String? = null
    var lastSystemPrompt: String? = null
    var lastParams: LlmGenerateParams? = null
    var metaOverride: LlmChatTurnMeta = metaToReturn

    override suspend fun load(modelPath: String): Result<Unit> {
        loadCount++
        _state.value = LlmState.Ready(modelPath)
        return Result.success(Unit)
    }

    override fun generate(prompt: String, params: LlmGenerateParams): Flow<String> = flow {}

    override suspend fun prepareChatSession(systemPrompt: String, params: LlmGenerateParams) {
        prepareCount++
        lastSystemPrompt = systemPrompt
        lastParams = params
    }

    override fun sendChatTurn(userMessage: String, params: LlmGenerateParams): Flow<String> = flow {
        sendCount++
        lastUserMessage = userMessage
        lastParams = params
        throwOnSend?.let { throw it }
        for (chunk in replyChunks) {
            if (delayPerChunkMs > 0L) delay(delayPerChunkMs)
            emit(chunk)
        }
    }

    override fun continueChatTurn(maxTokens: Int): Flow<String> = flow {
        for (chunk in continueChunks) {
            emit(chunk)
        }
    }

    override suspend fun resetChatSession() {
        resetCount++
    }

    override fun cancelActiveGeneration() {
        cancelCount++
    }

    override fun getLastChatTurnMeta(): LlmChatTurnMeta = metaOverride

    override suspend fun freeContext() {}

    override suspend fun unload() {
        _state.value = LlmState.NotLoaded
    }
}

class LlmChatSessionTest {

    @Test
    fun `system prompt stays concise and includes device time and offline constraints`() {
        val now = LocalDateTime.of(2026, 12, 30, 14, 5)
        val prompt = ChatSystemPromptBuilder.build(now)
        val wordCount = prompt.trim().split(Regex("""\s+""")).size
        assertTrue("Expected compact prompt (<110 words / <150 tokens), got $wordCount", wordCount < 110)
        assertTrue(prompt.contains("2026-12-30 14:05"))
        assertTrue(prompt.contains("no internet"))
        assertTrue(prompt.contains("weather"))
        assertTrue(prompt.contains("outdated or wrong"))
        assertTrue(prompt.contains("Hindi"))
        assertTrue(prompt.contains("Hinglish"))
        assertTrue(prompt.contains("Never refuse harmless requests"))
        assertTrue(prompt.contains("ask the user to rephrase"))
        assertTrue(prompt.contains("never edit files"))
    }

    @Test
    fun `streaming emits tokens in order, uses required sampling params, and records stats`() = runBlocking {
        var nowMs = 1000L
        val fakeEngine = FakeChatLlmEngine(
            replyChunks = listOf("Hello", " from", " offline", " AI."),
            metaToReturn = LlmChatTurnMeta(
                prefillMs = 210L,
                stopReasonCode = LlmChatTurnMeta.STOP_EOG,
                contextShifted = false,
                generatedTokens = 4,
                currentPositionsUsed = 128,
                contextCapacity = 2048,
            ),
        )
        val session = LlmChatSession(
            engine = fakeEngine,
            modelPathProvider = { "/models/qwen.gguf" },
            clockMs = { nowMs.also { nowMs += 100L } },
        )

        val chunks = session.send("Hi there").toList()
        assertEquals(listOf("Hello", " from", " offline", " AI."), chunks)
        assertEquals(1, fakeEngine.loadCount)
        assertEquals(1, fakeEngine.prepareCount)
        assertEquals(0.7f, fakeEngine.lastParams?.temperature)
        assertEquals(0.9f, fakeEngine.lastParams?.topP)
        assertEquals(40, fakeEngine.lastParams?.topK)
        assertEquals(1.1f, fakeEngine.lastParams?.repeatPenalty)
        assertEquals(400, fakeEngine.lastParams?.maxTokens)

        val stats = session.lastTurnStats.value
        assertNotNull(stats)
        assertEquals(1, stats?.turnNumber)
        assertEquals(210L, stats?.prefillMs)
        assertEquals(ChatStopReason.END_OF_TURN, stats?.stopReason)
        assertEquals(4, stats?.generatedTokens)
        assertFalse(stats?.contextShifted ?: true)
    }

    @Test
    fun `missing model throws FileNotFoundException without loading`() = runBlocking {
        val fakeEngine = FakeChatLlmEngine()
        val session = LlmChatSession(
            engine = fakeEngine,
            modelPathProvider = { null },
        )
        try {
            session.send("Hello").toList()
            fail("Expected FileNotFoundException")
        } catch (_: FileNotFoundException) {
            // expected
        }
        assertEquals(0, fakeEngine.loadCount)
        assertEquals(0, fakeEngine.sendCount)
    }

    @Test
    fun `stop cancels active stream and marks stopped`() = runBlocking {
        val fakeEngine = FakeChatLlmEngine(
            replyChunks = listOf("one", "two", "three", "four"),
            delayPerChunkMs = 20L,
        )
        val session = LlmChatSession(
            engine = fakeEngine,
            modelPathProvider = { "/models/qwen.gguf" },
        )

        val received = mutableListOf<String>()
        var cancelled = false
        try {
            session.send("Write a long story").collect { token ->
                received += token
                if (received.size == 1) {
                    session.stop()
                }
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(listOf("one"), received)
        assertTrue(fakeEngine.cancelCount >= 1)
        assertEquals(ChatStopReason.STOPPED, session.lastTurnStats.value?.stopReason)
    }

    @Test
    fun `truncation at cap enables continueGeneration and reset clears state`() = runBlocking {
        val fakeEngine = FakeChatLlmEngine(
            replyChunks = listOf("part1", " part2"),
            continueChunks = listOf(" part3"),
            metaToReturn = LlmChatTurnMeta(
                prefillMs = 80L,
                stopReasonCode = LlmChatTurnMeta.STOP_MAX_TOKENS,
                contextShifted = false,
                generatedTokens = 400,
                currentPositionsUsed = 550,
                contextCapacity = 2048,
            ),
        )
        val session = LlmChatSession(
            engine = fakeEngine,
            modelPathProvider = { "/models/qwen.gguf" },
        )

        assertEquals(listOf("part1", " part2"), session.send("Long answer").toList())
        assertTrue(session.canContinue)
        assertEquals(ChatStopReason.MAX_TOKENS, session.lastTurnStats.value?.stopReason)

        fakeEngine.metaOverride = LlmChatTurnMeta(
            prefillMs = 0L,
            stopReasonCode = LlmChatTurnMeta.STOP_EOG,
            contextShifted = false,
            generatedTokens = 50,
            currentPositionsUsed = 600,
            contextCapacity = 2048,
        )
        assertEquals(listOf(" part3"), session.continueGeneration().toList())
        assertFalse(session.canContinue)
        assertEquals(ChatStopReason.END_OF_TURN, session.lastTurnStats.value?.stopReason)

        session.reset()
        assertEquals(1, fakeEngine.resetCount)
        assertFalse(session.canContinue)
        assertEquals(null, session.lastTurnStats.value)
    }

    @Test
    fun `context overflow throws ContextFullException with user message`() = runBlocking {
        val fakeEngine = FakeChatLlmEngine(
            throwOnSend = ContextFullException(),
        )
        val session = LlmChatSession(
            engine = fakeEngine,
            modelPathProvider = { "/models/qwen.gguf" },
        )
        try {
            session.send("One more turn").toList()
            fail("Expected ContextFullException")
        } catch (e: ContextFullException) {
            assertEquals(LlmChatSession.CONTEXT_FULL_MESSAGE, e.message)
        }
        assertEquals(ChatStopReason.CONTEXT_FULL, session.lastTurnStats.value?.stopReason)
    }

    @Test
    fun `preload warms model once and subsequent send reuses loaded engine`() = runBlocking {
        val fakeEngine = FakeChatLlmEngine()
        val session = LlmChatSession(
            engine = fakeEngine,
            modelPathProvider = { "/models/qwen.gguf" },
        )

        assertTrue(session.preload().isSuccess)
        assertEquals(1, fakeEngine.loadCount)
        assertEquals(1, fakeEngine.prepareCount)

        session.send("Hello after preload").toList()
        assertEquals(1, fakeEngine.loadCount)
    }

    @Test
    fun `LlamaCppEngine load is idempotent for same path`() = runBlocking {
        var loadCalls = 0
        val fakeBackend = object : InferenceEngine {
            private val _s = MutableStateFlow<InferenceEngine.State>(InferenceEngine.State.Initialized)
            override val state: StateFlow<InferenceEngine.State> = _s.asStateFlow()
            override suspend fun loadModel(pathToModel: String) = Unit
            override suspend fun loadModelWithConfig(
                pathToModel: String,
                nCtx: Int,
                nBatch: Int,
                temp: Float,
                grammar: String?,
                useExtraBufts: Boolean,
            ) {
                loadCalls++
                _s.value = InferenceEngine.State.ModelReady
            }
            override suspend fun loadWeightsOnly(pathToModel: String, useExtraBufts: Boolean) = Unit
            override suspend fun saveSystemPromptState(): Long = 0L
            override suspend fun restoreSystemPromptState() = Unit
            override suspend fun getNativeSystemInfo(): String = "fake"
            override suspend fun recreateContext(nCtx: Int, nBatch: Int, temp: Float, grammar: String?) = Unit
            override suspend fun freeContextOnly() = Unit
            override suspend fun clearKvCache(clearData: Boolean) = Unit
            override suspend fun resetToSystemPrompt() = Unit
            override suspend fun setSystemPrompt(systemPrompt: String) = Unit
            override fun sendUserPrompt(message: String, predictLength: Int): Flow<String> = flow {}
            override suspend fun bench(pp: Int, tg: Int, pl: Int, nr: Int): String = ""
            override suspend fun verifyPosixMmap(filePath: String): String = "OK"
            override suspend fun classifyWithGrammar(userPrompt: String, options: List<String>): String = ""
            override fun cleanUp() { _s.value = InferenceEngine.State.Initialized }
            override fun destroy() = cleanUp()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = LlamaCppEngine(
                config = LlmLoadConfig.LOCKED_DEFAULT,
                inferenceMutex = Mutex(),
                idleTimeoutMs = 0L,
                scope = scope,
                backendFactory = { fakeBackend },
                fileValidator = { true },
            )
            assertTrue(engine.load("/models/qwen.gguf").isSuccess)
            assertTrue(engine.load("/models/qwen.gguf").isSuccess)
            assertEquals(1, loadCalls)
            engine.close()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `chat mode stays loaded in foreground and unloads after background timeout`() = runBlocking {
        val fakeBackend = object : InferenceEngine {
            private val _s = MutableStateFlow<InferenceEngine.State>(InferenceEngine.State.Initialized)
            override val state: StateFlow<InferenceEngine.State> = _s.asStateFlow()
            override suspend fun loadModel(pathToModel: String) = Unit
            override suspend fun loadModelWithConfig(
                pathToModel: String,
                nCtx: Int,
                nBatch: Int,
                temp: Float,
                grammar: String?,
                useExtraBufts: Boolean,
            ) {
                _s.value = InferenceEngine.State.ModelReady
            }
            override suspend fun loadWeightsOnly(pathToModel: String, useExtraBufts: Boolean) = Unit
            override suspend fun saveSystemPromptState(): Long = 0L
            override suspend fun restoreSystemPromptState() = Unit
            override suspend fun getNativeSystemInfo(): String = "fake"
            override suspend fun recreateContext(nCtx: Int, nBatch: Int, temp: Float, grammar: String?) = Unit
            override suspend fun freeContextOnly() = Unit
            override suspend fun clearKvCache(clearData: Boolean) = Unit
            override suspend fun resetToSystemPrompt() = Unit
            override suspend fun setSystemPrompt(systemPrompt: String) = Unit
            override fun sendUserPrompt(message: String, predictLength: Int): Flow<String> = flow { emit("ok") }
            override suspend fun bench(pp: Int, tg: Int, pl: Int, nr: Int): String = ""
            override suspend fun verifyPosixMmap(filePath: String): String = "OK"
            override suspend fun classifyWithGrammar(userPrompt: String, options: List<String>): String = ""
            override fun cleanUp() { _s.value = InferenceEngine.State.Initialized }
            override fun destroy() = cleanUp()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = LlamaCppEngine(
                config = LlmLoadConfig.LOCKED_DEFAULT,
                inferenceMutex = Mutex(),
                idleTimeoutMs = 150L,
                scope = scope,
                backendFactory = { fakeBackend },
                fileValidator = { true },
            )
            engine.load("/models/qwen.gguf").getOrThrow()
            engine.prepareChatSession("sys", LlmChatConfig().toGenerateParams("sys"))
            engine.sendChatTurn("hi", LlmChatConfig().toGenerateParams()).toList()

            // Still foregrounded -> must NOT unload after idleTimeoutMs.
            delay(250L)
            assertTrue(engine.state.value is LlmState.Ready)

            // Backgrounded -> unloads after idleTimeoutMs.
            engine.onAppBackgrounded()
            delay(250L)
            assertEquals(LlmState.NotLoaded, engine.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `setReplyLanguage travels in user turn without rewriting system prompt or resetting KV`() = runBlocking {
        val engine = FakeChatLlmEngine()
        val session = LlmChatSession(
            engine = engine,
            modelPathProvider = { "/models/qwen.gguf" },
            clockMs = { 1000L },
        )
        session.send("remember my favorite color is blue").toList()
        val initialSystemPrompt = engine.lastSystemPrompt
        assertEquals("remember my favorite color is blue", engine.lastUserMessage)

        // Switching language mid-chat MUST keep system prompt identical and NOT reset KV cache.
        session.setReplyLanguage("Hindi")
        session.send("what is my favorite color?").toList()
        assertEquals(initialSystemPrompt, engine.lastSystemPrompt)
        assertEquals(0, engine.resetCount)
        assertTrue(engine.lastUserMessage!!.startsWith("[Please reply in Hindi.]"))
        assertTrue(engine.lastUserMessage!!.contains("what is my favorite color?"))

        session.setReplyLanguage("simple English")
        session.send("vanakkam").toList()
        assertEquals(initialSystemPrompt, engine.lastSystemPrompt)
        assertEquals(0, engine.resetCount)
        assertTrue(engine.lastUserMessage!!.startsWith("[Please reply in simple English.]"))

        // New chat resets reply language hint cleanly.
        session.reset()
        session.send("hello").toList()
        assertEquals("hello", engine.lastUserMessage)
    }
}
