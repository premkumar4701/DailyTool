package io.github.premkumar4701.dailytool.engine.llm

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import com.arm.aichat.isModelLoaded
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmLoadConfig
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    private val backendFactory: () -> InferenceEngine,
    private val fileValidator: (String) -> Boolean
) : LlmEngine {

    constructor(
        context: Context,
        config: LlmLoadConfig = LlmLoadConfig.LOCKED_DEFAULT,
        inferenceMutex: Mutex = Mutex(),
        idleTimeoutMs: Long = LlmLoadConfig.DEFAULT_IDLE_TIMEOUT_MS,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    ) : this(
        config = config,
        inferenceMutex = inferenceMutex,
        idleTimeoutMs = idleTimeoutMs,
        scope = scope,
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
    private var activeGrammar: String? = null
    private var activeSystemPrompt: String? = null
    private var contextActive: Boolean = false
    private var idleJob: Job? = null
    private var activeGenerations: Int = 0

    override suspend fun load(modelPath: String): Result<Unit> = inferenceMutex.withLock {
        cancelIdleTimer()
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
                activeGrammar != params.grammar
            if (needRecreate) {
                engine.recreateContext(
                    nCtx = config.nCtx,
                    nBatch = config.nBatch,
                    temp = params.temperature,
                    grammar = params.grammar
                )
                activeTemp = params.temperature
                activeGrammar = params.grammar
                activeSystemPrompt = null
                contextActive = true
                _state.value = LlmState.Ready(readyPath, contextActive = true)
            } else {
                engine.clearKvCache(clearData = true)
                activeSystemPrompt = null
            }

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

    override suspend fun freeContext() {
        inferenceMutex.withLock {
            val engine = backend ?: return
            val current = _state.value
            if (current is LlmState.Ready && contextActive) {
                engine.freeContextOnly()
                contextActive = false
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
        idleJob = scope.launch {
            delay(idleTimeoutMs)
            inferenceMutex.withLock {
                if (activeGenerations == 0 && _state.value is LlmState.Ready) {
                    unloadLocked()
                }
            }
        }
    }
}
