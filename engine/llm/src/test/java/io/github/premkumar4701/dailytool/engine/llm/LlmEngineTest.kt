package io.github.premkumar4701.dailytool.engine.llm

import com.arm.aichat.InferenceEngine
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmLoadConfig
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeInferenceEngine(
    private val tokenDelayMs: Long = 0L,
    private val tokens: List<String> = listOf("Hello", " ", "world")
) : InferenceEngine {

    private val _state = MutableStateFlow<InferenceEngine.State>(InferenceEngine.State.Initialized)
    override val state: StateFlow<InferenceEngine.State> = _state.asStateFlow()

    var lastLoadPath: String? = null
    var lastNCtx: Int? = null
    var lastNBatch: Int? = null
    var lastUseExtraBufts: Boolean? = null
    var lastSystemPrompt: String? = null
    var lastGrammar: String? = null
    var loadCount = 0
    var freeContextCount = 0
    var recreateContextCount = 0
    var clearKvCount = 0
    var cleanUpCount = 0
    var failLoadWith: Exception? = null

    override suspend fun loadModel(pathToModel: String) =
        loadModelWithConfig(pathToModel, 2048, 512, 0.2f, null, false)

    override suspend fun loadModelWithConfig(
        pathToModel: String,
        nCtx: Int,
        nBatch: Int,
        temp: Float,
        grammar: String?,
        useExtraBufts: Boolean
    ) {
        failLoadWith?.let { throw it }
        loadCount++
        lastLoadPath = pathToModel
        lastNCtx = nCtx
        lastNBatch = nBatch
        lastGrammar = grammar
        lastUseExtraBufts = useExtraBufts
        _state.value = InferenceEngine.State.ModelReady
    }

    override suspend fun loadWeightsOnly(pathToModel: String, useExtraBufts: Boolean) = Unit
    override suspend fun saveSystemPromptState(): Long = 0L
    override suspend fun restoreSystemPromptState() = Unit
    override suspend fun getNativeSystemInfo(): String = "fake"

    override suspend fun recreateContext(nCtx: Int, nBatch: Int, temp: Float, grammar: String?) {
        recreateContextCount++
        lastNCtx = nCtx
        lastNBatch = nBatch
        lastGrammar = grammar
    }

    override suspend fun freeContextOnly() {
        freeContextCount++
    }

    override suspend fun clearKvCache(clearData: Boolean) {
        clearKvCount++
    }

    override suspend fun resetToSystemPrompt() = Unit

    override suspend fun setSystemPrompt(systemPrompt: String) {
        lastSystemPrompt = systemPrompt
    }

    override fun sendUserPrompt(message: String, predictLength: Int): Flow<String> = flow {
        for (token in tokens) {
            if (tokenDelayMs > 0L) delay(tokenDelayMs)
            emit(token)
        }
    }

    override suspend fun bench(pp: Int, tg: Int, pl: Int, nr: Int): String = "fake-bench"
    override suspend fun verifyPosixMmap(filePath: String): String = "OK"
    override suspend fun classifyWithGrammar(userPrompt: String, options: List<String>): String = ""

    override fun cleanUp() {
        cleanUpCount++
        _state.value = InferenceEngine.State.Initialized
    }

    override fun destroy() = cleanUp()
}

private class FakeLlmEngine : LlmEngine {
    private val _state = MutableStateFlow<LlmState>(LlmState.NotLoaded)
    override val state: StateFlow<LlmState> = _state.asStateFlow()

    override suspend fun load(modelPath: String): Result<Unit> {
        _state.value = LlmState.Ready(modelPath)
        return Result.success(Unit)
    }

    override fun generate(prompt: String, params: LlmGenerateParams): Flow<String> = flow {
        emit("summary:$prompt")
    }

    override suspend fun freeContext() {
        val current = _state.value
        if (current is LlmState.Ready) {
            _state.value = current.copy(contextActive = false)
        }
    }

    override suspend fun unload() {
        _state.value = LlmState.NotLoaded
    }
}

class LlmEngineTest {

    @Test
    fun `lazy initialization uses locked config and streams tokens`() = runBlocking {
        var backendCreated = false
        val fakeBackend = FakeInferenceEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = LlamaCppEngine(
                config = LlmLoadConfig.LOCKED_DEFAULT,
                inferenceMutex = Mutex(),
                idleTimeoutMs = 0L,
                scope = scope,
                backendFactory = {
                    backendCreated = true
                    fakeBackend
                },
                fileValidator = { true }
            )

            assertEquals(LlmState.NotLoaded, engine.state.value)
            assertFalse("Backend must not be instantiated before load()", backendCreated)

            val loaded = engine.load("/models/qwen.gguf")
            assertTrue(loaded.isSuccess)
            assertTrue(backendCreated)
            assertEquals(2048, fakeBackend.lastNCtx)
            assertEquals(512, fakeBackend.lastNBatch)
            assertEquals(false, fakeBackend.lastUseExtraBufts)
            assertEquals(LlmState.Ready("/models/qwen.gguf", contextActive = true), engine.state.value)

            val output = engine.generate(
                prompt = "Summarize this",
                params = LlmGenerateParams(maxTokens = 64, systemPrompt = "Be brief.")
            ).toList().joinToString("")
            assertEquals("Hello world", output)
            assertEquals("Be brief.", fakeBackend.lastSystemPrompt)
            assertEquals(1, fakeBackend.clearKvCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `missing model emits ModelMissing without creating backend or crashing`() = runBlocking {
        var backendCreated = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = LlamaCppEngine(
                config = LlmLoadConfig.LOCKED_DEFAULT,
                inferenceMutex = Mutex(),
                idleTimeoutMs = 0L,
                scope = scope,
                backendFactory = {
                    backendCreated = true
                    FakeInferenceEngine()
                },
                fileValidator = { false }
            )

            val result = engine.load("/does/not/exist.gguf")
            assertTrue(result.isFailure)
            assertFalse(backendCreated)
            val state = engine.state.value
            assertTrue("Expected ModelMissing, got $state", state is LlmState.Error.ModelMissing)
            assertEquals("/does/not/exist.gguf", (state as LlmState.Error.ModelMissing).modelPath)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `freeContext releases KV context and next generate recreates it`() = runBlocking {
        val fakeBackend = FakeInferenceEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = LlamaCppEngine(
                config = LlmLoadConfig.LOCKED_DEFAULT,
                inferenceMutex = Mutex(),
                idleTimeoutMs = 0L,
                scope = scope,
                backendFactory = { fakeBackend },
                fileValidator = { true }
            )

            engine.load("/models/qwen.gguf").getOrThrow()
            engine.freeContext()
            assertEquals(1, fakeBackend.freeContextCount)
            assertEquals(LlmState.Ready("/models/qwen.gguf", contextActive = false), engine.state.value)

            engine.generate("Hi again").toList()
            assertEquals(1, fakeBackend.recreateContextCount)
            assertEquals(LlmState.Ready("/models/qwen.gguf", contextActive = true), engine.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `unloads on high-res image above 8MP and after idle timeout`() = runBlocking {
        val fakeBackend = FakeInferenceEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = LlamaCppEngine(
                config = LlmLoadConfig.LOCKED_DEFAULT,
                inferenceMutex = Mutex(),
                idleTimeoutMs = 120L,
                scope = scope,
                backendFactory = { fakeBackend },
                fileValidator = { true }
            )

            engine.load("/models/qwen.gguf").getOrThrow()
            engine.prepareForHighResImage(pixelCount = 4_000_000L)
            assertTrue(engine.state.value is LlmState.Ready)

            engine.prepareForHighResImage(pixelCount = 12_000_000L)
            assertEquals(LlmState.NotLoaded, engine.state.value)
            assertEquals(1, fakeBackend.cleanUpCount)

            // Idle auto-unload after reload
            engine.load("/models/qwen.gguf").getOrThrow()
            assertTrue(engine.state.value is LlmState.Ready)
            delay(250L)
            assertEquals(LlmState.NotLoaded, engine.state.value)
            assertEquals(2, fakeBackend.cleanUpCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `shared mutex serializes llm generation with image pipeline`() = runBlocking {
        val sharedMutex = Mutex()
        val fakeBackend = FakeInferenceEngine(tokenDelayMs = 60L, tokens = listOf("a", "b"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = LlamaCppEngine(
                config = LlmLoadConfig.LOCKED_DEFAULT,
                inferenceMutex = sharedMutex,
                idleTimeoutMs = 0L,
                scope = scope,
                backendFactory = { fakeBackend },
                fileValidator = { true }
            )
            engine.load("/models/qwen.gguf").getOrThrow()

            val events = mutableListOf<String>()
            val genJob = async {
                events += "llm_start"
                engine.generate("test").toList()
                events += "llm_end"
            }
            delay(20L)
            val imageJob = async {
                sharedMutex.withLock {
                    events += "image_acquired"
                }
            }
            genJob.await()
            imageJob.await()
            assertEquals(listOf("llm_start", "llm_end", "image_acquired"), events)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `fake LlmEngine contract satisfies lifecycle transitions`() = runBlocking {
        val fake: LlmEngine = FakeLlmEngine()
        assertEquals(LlmState.NotLoaded, fake.state.value)
        assertTrue(fake.load("m.gguf").isSuccess)
        assertEquals(LlmState.Ready("m.gguf", contextActive = true), fake.state.value)
        assertEquals(listOf("summary:hello"), fake.generate("hello").toList())
        fake.freeContext()
        assertEquals(LlmState.Ready("m.gguf", contextActive = false), fake.state.value)
        fake.unload()
        assertEquals(LlmState.NotLoaded, fake.state.value)
    }
}
