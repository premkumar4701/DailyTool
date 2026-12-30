package io.github.premkumar4701.dailytool.engine.llm

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.ContextFullException
import com.arm.aichat.InferenceEngine
import com.arm.aichat.isModelLoaded
import io.github.premkumar4701.dailytool.engine.llm.model.LlmChatTurnMeta
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmLoadConfig
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileNotFoundException

/**
 * Production llama.cpp implementation of [LlmEngine] locked to Q4_K_M, repack OFF, n_ctx=2048, n_batch=512.
 */
class LlamaCppEngine internal constructor(
    private val config: LlmLoadConfig,
    private val inferenceMutex: Mutex,
    private val idleTimeoutMs: Long,
    private val scope: CoroutineScope,
    private val ownsScope: Boolean = false,
    private val backendFactory: () -> InferenceEngine,
    private val fileValidator: (String) -> Boolean
) : LlmEngine {

    constructor(
        context: Context,
        config: LlmLoadConfig = LlmLoadConfig.LOCKED_DEFAULT,
        inferenceMutex: Mutex = Mutex(),
        idleTimeoutMs: Long = LlmLoadConfig.DEFAULT_IDLE_TIMEOUT_MS,
        scope: CoroutineScope? = null
    ) : this(
        config = config,
        inferenceMutex = inferenceMutex,
        idleTimeoutMs = idleTimeoutMs,
        scope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO),
        ownsScope = scope == null,
        backendFactory = { AiChat.getInferenceEngine(context.applicationContext) },
        fileValidator = { path ->
            val file = File(path)
            file.exists() && file.isFile && file.canRead()
        }
    )

    private val _state = MutableStateFlow<LlmState>(LlmState.NotLoaded)
    override val state: StateFlow<LlmState> = _state.asStateFlow()

    @Volatile
    private var backend: InferenceEngine? = null
    private var lastModelPath: String? = null
    private var activeTemp: Float = config.temp
    private var activeTopP: Float = 0.95f
    private var activeTopK: Int = 40
    private var activeRepeatPenalty: Float = 1.0f
    private var activeGrammar: String? = null
    private var activeSystemPrompt: String? = null
    private var contextActive: Boolean = false
    private var chatModeActive: Boolean = false
    @Volatile
    private var appInBackground: Boolean = false
    private var idleJob: Job? = null
    private var activeGenerations: Int = 0

    override suspend fun load(modelPath: String): Result<Unit> = inferenceMutex.withLock {
        cancelIdleTimer()
        if (_state.value is LlmState.Ready && lastModelPath == modelPath) {
            return@withLock Result.success(Unit)
        }
        loadLocked(modelPath)
    }

    override fun generate(
        prompt: String,
        params: LlmGenerateParams
    ): Flow<String> = flow {
        inferenceMutex.lock()
        activeGenerations++
        cancelIdleTimer()
        try {
            if (_state.value !is LlmState.Ready) {
                val path = lastModelPath
                    ?: error("LLM model not loaded. Call load(modelPath) before generate().")
                loadLocked(path).getOrThrow()
            }

            val engine = checkNotNull(backend) { "Inference backend unavailable" }
            val readyPath = (_state.value as LlmState.Ready).modelPath

            val needRecreate = !contextActive ||
                activeTemp != params.temperature ||
                activeTopP != params.topP ||
                activeTopK != params.topK ||
                activeRepeatPenalty != params.repeatPenalty ||
                activeGrammar != params.grammar
            if (needRecreate) {
                engine.recreateContextWithSampling(
                    nCtx = config.nCtx,
                    nBatch = config.nBatch,
                    temp = params.temperature,
                    topP = params.topP,
                    topK = params.topK,
                    repeatPenalty = params.repeatPenalty,
                    grammar = params.grammar
                )
                activeTemp = params.temperature
                activeTopP = params.topP
                activeTopK = params.topK
                activeRepeatPenalty = params.repeatPenalty
                activeGrammar = params.grammar
                activeSystemPrompt = null
                contextActive = true
                _state.value = LlmState.Ready(readyPath, contextActive = true)
            } else {
                engine.clearKvCache(clearData = true)
                activeSystemPrompt = null
            }
            chatModeActive = false

            val desiredSystem = params.systemPrompt?.takeIf { it.isNotBlank() }
            if (desiredSystem != null && desiredSystem != activeSystemPrompt) {
                engine.setSystemPrompt(desiredSystem)
                activeSystemPrompt = desiredSystem
            }

            emitAll(engine.sendUserPrompt(prompt, params.maxTokens))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (_state.value !is LlmState.Error.ModelMissing) {
                _state.value = LlmState.Error.RuntimeFailure(
                    message = t.message ?: "LLM generation failed",
                    cause = t
                )
            }
            throw t
        } finally {
            activeGenerations--
            scheduleIdleUnload()
            inferenceMutex.unlock()
        }
    }

    override suspend fun prepareChatSession(
        systemPrompt: String,
        params: LlmGenerateParams
    ) = inferenceMutex.withLock {
        cancelIdleTimer()
        if (_state.value !is LlmState.Ready) {
            val path = lastModelPath
                ?: error("LLM model not loaded. Call load(modelPath) before starting chat.")
            loadLocked(path).getOrThrow()
        }
        val engine = checkNotNull(backend) { "Inference backend unavailable" }
        val readyPath = (_state.value as LlmState.Ready).modelPath
        val needRecreate = !contextActive ||
            !chatModeActive ||
            activeTemp != params.temperature ||
            activeTopP != params.topP ||
            activeTopK != params.topK ||
            activeRepeatPenalty != params.repeatPenalty ||
            activeGrammar != null
        if (needRecreate) {
            engine.recreateContextWithSampling(
                nCtx = config.nCtx,
                nBatch = config.nBatch,
                temp = params.temperature,
                topP = params.topP,
                topK = params.topK,
                repeatPenalty = params.repeatPenalty,
                grammar = null
            )
            activeTemp = params.temperature
            activeTopP = params.topP
            activeTopK = params.topK
            activeRepeatPenalty = params.repeatPenalty
            activeGrammar = null
            activeSystemPrompt = null
            contextActive = true
            _state.value = LlmState.Ready(readyPath, contextActive = true)
        }
        if (!chatModeActive || activeSystemPrompt != systemPrompt) {
            if (activeSystemPrompt != null && activeSystemPrompt != systemPrompt) {
                engine.clearKvCache(clearData = true)
            }
            engine.setSystemPrompt(systemPrompt)
            activeSystemPrompt = systemPrompt
            chatModeActive = true
        }
    }

    override fun sendChatTurn(
        userMessage: String,
        params: LlmGenerateParams
    ): Flow<String> = flow {
        inferenceMutex.lock()
        activeGenerations++
        cancelIdleTimer()
        try {
            val engine = checkNotNull(backend) { "Inference backend unavailable" }
            check(chatModeActive && contextActive) { "Chat session not prepared." }
            emitAll(engine.sendUserPrompt(userMessage, params.maxTokens))
        } catch (e: ContextFullException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (_state.value !is LlmState.Error.ModelMissing) {
                _state.value = LlmState.Error.RuntimeFailure(
                    message = t.message ?: "Chat generation failed",
                    cause = t
                )
            }
            throw t
        } finally {
            activeGenerations--
            scheduleIdleUnload()
            inferenceMutex.unlock()
        }
    }

    override fun continueChatTurn(maxTokens: Int): Flow<String> = flow {
        inferenceMutex.lock()
        activeGenerations++
        cancelIdleTimer()
        try {
            val engine = checkNotNull(backend) { "Inference backend unavailable" }
            check(chatModeActive && contextActive) { "Chat session not prepared." }
            emitAll(engine.continueGeneration(maxTokens))
        } catch (e: ContextFullException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (_state.value !is LlmState.Error.ModelMissing) {
                _state.value = LlmState.Error.RuntimeFailure(
                    message = t.message ?: "Chat continuation failed",
                    cause = t
                )
            }
            throw t
        } finally {
            activeGenerations--
            scheduleIdleUnload()
            inferenceMutex.unlock()
        }
    }

    override suspend fun resetChatSession() {
        inferenceMutex.withLock {
            val engine = backend ?: return
            if (_state.value is LlmState.Ready && contextActive) {
                engine.clearKvCache(clearData = true)
            }
            activeSystemPrompt = null
            chatModeActive = false
        }
    }

    override fun cancelActiveGeneration() {
        backend?.requestCancelGeneration()
    }

    override fun getLastChatTurnMeta(): LlmChatTurnMeta =
        backend?.getLastChatTurnMeta()?.let(LlmChatTurnMeta::parse) ?: LlmChatTurnMeta()

    override fun onAppBackgrounded() {
        appInBackground = true
        scheduleIdleUnload()
    }

    override fun onAppForegrounded() {
        appInBackground = false
        if (chatModeActive) {
            cancelIdleTimer()
        }
    }

    override fun close() {
        cancelIdleTimer()
        backend?.requestCancelGeneration()
        if (ownsScope) {
            scope.cancel()
        }
    }

    override suspend fun freeContext() {
        inferenceMutex.withLock {
            val engine = backend ?: return
            val current = _state.value
            if (current is LlmState.Ready && contextActive) {
                engine.freeContextOnly()
                contextActive = false
                chatModeActive = false
                activeSystemPrompt = null
                _state.value = current.copy(contextActive = false)
            }
        }
    }

    override suspend fun unload() {
        inferenceMutex.withLock {
            cancelIdleTimer()
            unloadLocked()
        }
    }

    private suspend fun loadLocked(modelPath: String): Result<Unit> {
        if (!fileValidator(modelPath)) {
            val missing = LlmState.Error.ModelMissing(modelPath)
            _state.value = missing
            return Result.failure(FileNotFoundException(missing.message))
        }

        _state.value = LlmState.Loading(modelPath)
        return try {
            val engine = ensureBackend()
            engine.state.first {
                it !is InferenceEngine.State.Uninitialized && it !is InferenceEngine.State.Initializing
            }
            engine.loadModelWithConfig(
                pathToModel = modelPath,
                nCtx = config.nCtx,
                nBatch = config.nBatch,
                temp = config.temp,
                grammar = null,
                useExtraBufts = config.useExtraBufts
            )
            lastModelPath = modelPath
            activeTemp = config.temp
            activeGrammar = null
            activeSystemPrompt = null
            contextActive = true
            _state.value = LlmState.Ready(modelPath, contextActive = true)
            scheduleIdleUnload()
            Result.success(Unit)
        } catch (t: Throwable) {
            contextActive = false
            activeSystemPrompt = null
            _state.value = LlmState.Error.RuntimeFailure(
                message = t.message ?: "Failed to load model",
                cause = t
            )
            Result.failure(t)
        }
    }

    private fun unloadLocked() {
        val engine = backend
        if (engine != null && (engine.state.value.isModelLoaded || engine.state.value is InferenceEngine.State.Error)) {
            runCatching { engine.cleanUp() }
        }
        contextActive = false
        chatModeActive = false
        activeSystemPrompt = null
        activeGrammar = null
        _state.value = LlmState.NotLoaded
    }

    private fun ensureBackend(): InferenceEngine =
        backend ?: backendFactory().also { backend = it }

    private fun cancelIdleTimer() {
        idleJob?.cancel()
        idleJob = null
    }

    private fun scheduleIdleUnload() {
        if (idleTimeoutMs <= 0L) return
        cancelIdleTimer()
        if (_state.value !is LlmState.Ready || activeGenerations > 0) return
        // Keep the model loaded while a chat session is active in the foreground;
        // unload after idleTimeoutMs (~5 min) once backgrounded (or when not in chat mode).
        if (chatModeActive && !appInBackground) return
        idleJob = scope.launch {
            delay(idleTimeoutMs)
            inferenceMutex.withLock {
                if (activeGenerations == 0 && _state.value is LlmState.Ready && (!chatModeActive || appInBackground)) {
                    unloadLocked()
                }
            }
        }
    }
}
