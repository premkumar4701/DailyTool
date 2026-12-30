package com.arm.aichat.internal

import android.content.Context
import android.util.Log
import com.arm.aichat.ContextFullException
import com.arm.aichat.InferenceEngine
import com.arm.aichat.UnsupportedArchitectureException
import com.arm.aichat.internal.InferenceEngineImpl.Companion.getInstance
import dalvik.annotation.optimization.FastNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * JNI wrapper for the llama.cpp library providing Android-friendly access to large language models.
 *
 * This class implements a singleton pattern for managing the lifecycle of a single LLM instance.
 * All operations are executed on a dedicated single-threaded dispatcher to ensure thread safety
 * with the underlying C++ native code.
 *
 * The typical usage flow is:
 * 1. Get instance via [getInstance]
 * 2. Load a model with [loadModel]
 * 3. Send prompts with [sendUserPrompt]
 * 4. Generate responses as token streams
 * 5. Perform [cleanUp] when done with a model
 * 6. Properly [destroy] when completely done
 *
 * State transitions are managed automatically and validated at each operation.
 *
 * @see ai_chat.cpp for the native implementation details
 */
internal class InferenceEngineImpl private constructor(
    private val nativeLibDir: String
) : InferenceEngine {

    companion object {
        private const val TAG = "InferenceEngineImpl"

        private fun stateLabel(state: InferenceEngine.State): String = when (state) {
            InferenceEngine.State.Uninitialized -> "Uninitialized"
            InferenceEngine.State.Initializing -> "Initializing"
            InferenceEngine.State.Initialized -> "Initialized"
            InferenceEngine.State.LoadingModel -> "LoadingModel"
            InferenceEngine.State.UnloadingModel -> "UnloadingModel"
            InferenceEngine.State.ModelReady -> "ModelReady"
            InferenceEngine.State.Benchmarking -> "Benchmarking"
            InferenceEngine.State.ProcessingSystemPrompt -> "ProcessingSystemPrompt"
            InferenceEngine.State.ProcessingUserPrompt -> "ProcessingUserPrompt"
            InferenceEngine.State.Generating -> "Generating"
            is InferenceEngine.State.Error -> "Error"
        }

        @Volatile
        private var instance: InferenceEngine? = null

        /**
         * Create or obtain [InferenceEngineImpl]'s single instance.
         *
         * @param Context for obtaining native library directory
         * @throws IllegalArgumentException if native library path is invalid
         * @throws UnsatisfiedLinkError if library failed to load
         */
        internal fun getInstance(context: Context) =
            instance ?: synchronized(this) {
                val nativeLibDir = context.applicationInfo.nativeLibraryDir
                require(nativeLibDir.isNotBlank()) { "Expected a valid native library path!" }

                try {
                    Log.i(TAG, "Instantiating InferenceEngineImpl,,,")
                    InferenceEngineImpl(nativeLibDir).also { instance = it }
                } catch (e: UnsatisfiedLinkError) {
                    Log.e(TAG, "Failed to load native library from $nativeLibDir", e)
                    throw e
                }
            }
    }

    /**
     * JNI methods
     * @see ai_chat.cpp
     */
    @FastNative
    private external fun init(nativeLibDir: String)

    @FastNative
    private external fun load(modelPath: String): Int

    @FastNative
    private external fun loadWithOptions(modelPath: String, useExtraBufts: Boolean): Int

    @FastNative
    private external fun saveSystemPromptStateNative(): Long

    @FastNative
    private external fun restoreSystemPromptStateNative(): Int

    @FastNative
    private external fun prepare(): Int

    @FastNative
    private external fun prepareWithConfig(
        nCtx: Int,
        nBatch: Int,
        temp: Float,
        grammar: String?
    ): Int

    @FastNative
    private external fun prepareWithSampling(
        nCtx: Int,
        nBatch: Int,
        temp: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        grammar: String?
    ): Int

    @FastNative
    private external fun extendGenerationNative(extraTokens: Int): Int

    @FastNative
    private external fun getLastChatMetaNative(): String

    @FastNative
    private external fun resetToSystemPromptNative(): Int

    @FastNative
    private external fun clearKvCacheNative(clearData: Boolean)

    @FastNative
    private external fun freeContextOnlyNative()

    @FastNative
    private external fun systemInfo(): String

    @FastNative
    private external fun benchModel(pp: Int, tg: Int, pl: Int, nr: Int): String

    @FastNative
    private external fun processSystemPrompt(systemPrompt: String): Int

    @FastNative
    private external fun processUserPrompt(userPrompt: String, predictLength: Int): Int

    @FastNative
    private external fun generateNextToken(): String?

    @FastNative
    private external fun unload()

    @FastNative
    private external fun shutdown()

    @FastNative
    private external fun verifyPosixMmapNative(filePath: String): String

    @FastNative
    private external fun classifyWithGrammarNative(userPrompt: String, optionsCsv: String): String

    private val _state =
        MutableStateFlow<InferenceEngine.State>(InferenceEngine.State.Uninitialized)
    override val state: StateFlow<InferenceEngine.State> = _state.asStateFlow()

    private var _readyForSystemPrompt = false
    @Volatile
    private var _nativeLibLoaded = false
    @Volatile
    private var _cancelGeneration = false

    /**
     * Single-threaded coroutine dispatcher & scope for LLama asynchronous operations
     */
    private val llamaDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val llamaScope = CoroutineScope(llamaDispatcher + SupervisorJob())

    init {
        llamaScope.launch {
            try {
                check(_state.value is InferenceEngine.State.Uninitialized) {
                    "Cannot load native library in ${stateLabel(_state.value)}!"
                }
                _state.value = InferenceEngine.State.Initializing
                Log.i(TAG, "Loading native library...")
                System.loadLibrary("ai-chat")
                _nativeLibLoaded = true
                init(nativeLibDir)
                _state.value = InferenceEngine.State.Initialized
                Log.i(TAG, "Native library loaded! System info: \n${systemInfo()}")

            } catch (e: Throwable) {
                Log.e(TAG, "Failed to load native library", e)
                _state.value = InferenceEngine.State.Error(e as? Exception ?: RuntimeException(e))
            }
        }
    }

    /**
     * Load the LLM
     */
    override suspend fun loadModel(pathToModel: String) =
        withContext(llamaDispatcher) {
            when (val currentState = _state.value) {
                is InferenceEngine.State.Initialized -> Unit
                is InferenceEngine.State.Error -> {
                    if (!_nativeLibLoaded) {
                        throw IllegalStateException(
                            "Cannot load model: native library failed to load",
                            currentState.exception
                        )
                    }
                    Log.w(TAG, "Recovering from Error state before loading model...")
                    unload()
                    _state.value = InferenceEngine.State.Initialized
                }
                is InferenceEngine.State.ModelReady -> {
                    Log.i(TAG, "Unloading previous model before loading new model...")
                    _readyForSystemPrompt = false
                    if (_nativeLibLoaded) unload()
                    _state.value = InferenceEngine.State.Initialized
                }
                else -> error("Cannot load model in ${stateLabel(currentState)}!")
            }

            try {
                Log.i(TAG, "Checking access to model file... \n$pathToModel")
                File(pathToModel).let {
                    require(it.exists()) { "File not found" }
                    require(it.isFile) { "Not a valid file" }
                    require(it.canRead()) { "Cannot read file" }
                }

                Log.i(TAG, "Loading model... \n$pathToModel")
                _readyForSystemPrompt = false
                _state.value = InferenceEngine.State.LoadingModel
                load(pathToModel).let {
                    if (it == 2) {
                        throw UnsupportedArchitectureException("No GGML compute backends loaded from $nativeLibDir")
                    } else if (it != 0) {
                        throw UnsupportedArchitectureException("Native llama_model_load_from_file failed (code=$it)")
                    }
                }
                prepare().let {
                    if (it != 0) throw IOException("Failed to prepare resources")
                }
                Log.i(TAG, "Model loaded!")
                _readyForSystemPrompt = true

                _cancelGeneration = false
                _state.value = InferenceEngine.State.ModelReady
            } catch (e: Exception) {
                Log.e(TAG, (e.message ?: "Error loading model") + "\n" + pathToModel, e)
                _state.value = InferenceEngine.State.Error(e)
                throw e
            }
        }

    override suspend fun loadModelWithConfig(
        pathToModel: String,
        nCtx: Int,
        nBatch: Int,
        temp: Float,
        grammar: String?,
        useExtraBufts: Boolean
    ) = withContext(llamaDispatcher) {
        prepareCleanStateForModelLoad()
        try {
            validateModelFile(pathToModel)
            _readyForSystemPrompt = false
            _state.value = InferenceEngine.State.LoadingModel
            val loadCode = loadWithOptions(pathToModel, useExtraBufts)
            if (loadCode == 2) {
                throw UnsupportedArchitectureException("No GGML compute backends loaded from $nativeLibDir")
            } else if (loadCode != 0) {
                throw UnsupportedArchitectureException("Native llama_model_load_from_file failed (code=$loadCode)")
            }
            val prepCode = prepareWithConfig(nCtx, nBatch, temp, grammar)
            if (prepCode != 0) throw IOException("Failed to prepare context/grammar (code=$prepCode)")
            _readyForSystemPrompt = true
            _cancelGeneration = false
            _state.value = InferenceEngine.State.ModelReady
        } catch (e: Exception) {
            Log.e(TAG, (e.message ?: "Error loading model") + "\n" + pathToModel, e)
            _state.value = InferenceEngine.State.Error(e)
            throw e
        }
    }

    override suspend fun loadWeightsOnly(pathToModel: String, useExtraBufts: Boolean) = withContext(llamaDispatcher) {
        prepareCleanStateForModelLoad()
        try {
            validateModelFile(pathToModel)
            _readyForSystemPrompt = false
            _state.value = InferenceEngine.State.LoadingModel
            val loadCode = loadWithOptions(pathToModel, useExtraBufts)
            if (loadCode == 2) {
                throw UnsupportedArchitectureException("No GGML compute backends loaded from $nativeLibDir")
            } else if (loadCode != 0) {
                throw UnsupportedArchitectureException("Native llama_model_load_from_file failed (code=$loadCode)")
            }
            _cancelGeneration = false
            _state.value = InferenceEngine.State.ModelReady
        } catch (e: Exception) {
            _state.value = InferenceEngine.State.Error(e)
            throw e
        }
    }

    override suspend fun saveSystemPromptState(): Long = withContext(llamaDispatcher) {
        check(_state.value is InferenceEngine.State.ModelReady) {
            "Cannot save state in ${stateLabel(_state.value)}"
        }
        val bytes = saveSystemPromptStateNative()
        if (bytes <= 0L) throw IOException("saveSystemPromptStateNative failed (code=$bytes)")
        bytes
    }

    override suspend fun restoreSystemPromptState() = withContext(llamaDispatcher) {
        check(_state.value is InferenceEngine.State.ModelReady) {
            "Cannot restore state in ${stateLabel(_state.value)}"
        }
        val code = restoreSystemPromptStateNative()
        if (code != 0) throw IOException("restoreSystemPromptStateNative failed (code=$code)")
        _readyForSystemPrompt = false
    }

    override suspend fun getNativeSystemInfo(): String = withContext(llamaDispatcher) {
        check(_nativeLibLoaded) { "Native library not loaded" }
        systemInfo()
    }

    override suspend fun recreateContext(nCtx: Int, nBatch: Int, temp: Float, grammar: String?) =
        withContext(llamaDispatcher) {
            check(_state.value is InferenceEngine.State.ModelReady) {
                "Cannot recreate context in ${stateLabel(_state.value)}"
            }
            val prepCode = prepareWithConfig(nCtx, nBatch, temp, grammar)
            if (prepCode != 0) throw IOException("Failed to recreate context (code=$prepCode)")
            _readyForSystemPrompt = true
        }

    override suspend fun recreateContextWithSampling(
        nCtx: Int,
        nBatch: Int,
        temp: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        grammar: String?
    ) = withContext(llamaDispatcher) {
        check(_state.value is InferenceEngine.State.ModelReady) {
            "Cannot recreate context in ${stateLabel(_state.value)}"
        }
        val prepCode = prepareWithSampling(nCtx, nBatch, temp, topP, topK, repeatPenalty, grammar)
        if (prepCode != 0) throw IOException("Failed to recreate context (code=$prepCode)")
        _readyForSystemPrompt = true
    }

    override fun requestCancelGeneration() {
        _cancelGeneration = true
    }

    override fun getLastChatTurnMeta(): String =
        if (_nativeLibLoaded) getLastChatMetaNative() else "0|0|0|0|0|0"

    override suspend fun freeContextOnly() = withContext(llamaDispatcher) {
        if (_nativeLibLoaded) {
            freeContextOnlyNative()
        }
        _readyForSystemPrompt = false
    }

    override suspend fun clearKvCache(clearData: Boolean) = withContext(llamaDispatcher) {
        if (_nativeLibLoaded) {
            clearKvCacheNative(clearData)
        }
        _readyForSystemPrompt = true
    }

    override suspend fun resetToSystemPrompt() = withContext(llamaDispatcher) {
        check(_state.value is InferenceEngine.State.ModelReady) {
            "Cannot reset conversation in ${stateLabel(_state.value)}"
        }
        val code = resetToSystemPromptNative()
        if (code != 0) throw IOException("Failed to reset conversation to system prompt (code=$code)")
    }

    private fun prepareCleanStateForModelLoad() {
        when (val currentState = _state.value) {
            is InferenceEngine.State.Initialized -> Unit
            is InferenceEngine.State.Error -> {
                if (!_nativeLibLoaded) {
                    throw IllegalStateException(
                        "Cannot load model: native library failed to load",
                        currentState.exception
                    )
                }
                unload()
                _state.value = InferenceEngine.State.Initialized
            }
            is InferenceEngine.State.ModelReady -> {
                _readyForSystemPrompt = false
                if (_nativeLibLoaded) unload()
                _state.value = InferenceEngine.State.Initialized
            }
            else -> error("Cannot load model in ${stateLabel(currentState)}!")
        }
    }

    private fun validateModelFile(pathToModel: String) {
        File(pathToModel).let {
            require(it.exists()) { "File not found" }
            require(it.isFile) { "Not a valid file" }
            require(it.canRead()) { "Cannot read file" }
        }
    }

    /**
     * Process the plain text system prompt
     *
     * TODO-han.yin: return error code if system prompt not correct processed?
     */
    override suspend fun setSystemPrompt(prompt: String) =
        withContext(llamaDispatcher) {
            require(prompt.isNotBlank()) { "Cannot process empty system prompt!" }
            check(_readyForSystemPrompt) { "System prompt must be set ** RIGHT AFTER ** model loaded!" }
            check(_state.value is InferenceEngine.State.ModelReady) {
                "Cannot process system prompt in ${stateLabel(_state.value)}!"
            }

            Log.i(TAG, "Sending system prompt...")
            _readyForSystemPrompt = false
            _state.value = InferenceEngine.State.ProcessingSystemPrompt
            processSystemPrompt(prompt).let { result ->
                if (result != 0) {
                    RuntimeException("Failed to process system prompt: $result").also {
                        _state.value = InferenceEngine.State.Error(it)
                        throw it
                    }
                }
            }
            Log.i(TAG, "System prompt processed! Awaiting user prompt...")
            _state.value = InferenceEngine.State.ModelReady
        }

    /**
     * Send plain text user prompt to LLM, which starts generating tokens in a [Flow]
     */
    override fun sendUserPrompt(
        message: String,
        predictLength: Int,
    ): Flow<String> = flow {
        require(message.isNotEmpty()) { "User prompt discarded due to being empty!" }
        check(_state.value is InferenceEngine.State.ModelReady) {
            "User prompt discarded due to: ${stateLabel(_state.value)}"
        }

        try {
            Log.i(TAG, "Sending user prompt...")
            _cancelGeneration = false
            _readyForSystemPrompt = false
            _state.value = InferenceEngine.State.ProcessingUserPrompt

            processUserPrompt(message, predictLength).let { result ->
                if (result == -10) {
                    _state.value = InferenceEngine.State.ModelReady
                    throw ContextFullException()
                }
                if (result != 0) {
                    val err = IOException("Failed to process user prompt (code=$result)")
                    _state.value = InferenceEngine.State.Error(err)
                    throw err
                }
            }

            Log.i(TAG, "User prompt processed. Generating assistant prompt...")
            _state.value = InferenceEngine.State.Generating
            while (!_cancelGeneration) {
                generateNextToken()?.let { utf8token ->
                    if (utf8token.isNotEmpty()) emit(utf8token)
                } ?: break
            }
            if (_cancelGeneration) {
                Log.i(TAG, "Assistant generation aborted per requested.")
            } else {
                Log.i(TAG, "Assistant generation complete. Awaiting user prompt...")
            }
            _state.value = InferenceEngine.State.ModelReady
        } catch (e: ContextFullException) {
            Log.w(TAG, "Context full during prompt prefill.")
            _state.value = InferenceEngine.State.ModelReady
            throw e
        } catch (e: CancellationException) {
            Log.i(TAG, "Assistant generation's flow collection cancelled.")
            _state.value = InferenceEngine.State.ModelReady
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error during generation!", e)
            _state.value = InferenceEngine.State.Error(e)
            throw e
        }
    }.flowOn(llamaDispatcher)

    override fun continueGeneration(predictLength: Int): Flow<String> = flow {
        check(_state.value is InferenceEngine.State.ModelReady) {
            "Cannot continue generation in ${stateLabel(_state.value)}"
        }
        try {
            _cancelGeneration = false
            val rc = extendGenerationNative(predictLength)
            if (rc == -10) {
                throw ContextFullException()
            }
            if (rc != 0) {
                throw IOException("Failed to continue generation (code=$rc)")
            }
            _state.value = InferenceEngine.State.Generating
            while (!_cancelGeneration) {
                generateNextToken()?.let { utf8token ->
                    if (utf8token.isNotEmpty()) emit(utf8token)
                } ?: break
            }
            _state.value = InferenceEngine.State.ModelReady
        } catch (e: ContextFullException) {
            _state.value = InferenceEngine.State.ModelReady
            throw e
        } catch (e: CancellationException) {
            _state.value = InferenceEngine.State.ModelReady
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error during continuation!", e)
            _state.value = InferenceEngine.State.Error(e)
            throw e
        }
    }.flowOn(llamaDispatcher)

    /**
     * Benchmark the model
     */
    override suspend fun bench(pp: Int, tg: Int, pl: Int, nr: Int): String =
        withContext(llamaDispatcher) {
            check(_state.value is InferenceEngine.State.ModelReady) {
                "Benchmark request discarded due to: ${stateLabel(_state.value)}"
            }
            Log.i(TAG, "Start benchmark (pp: $pp, tg: $tg, pl: $pl, nr: $nr)")
            _readyForSystemPrompt = false   // Just to be safe
            _state.value = InferenceEngine.State.Benchmarking
            benchModel(pp, tg, pl, nr).also {
                _state.value = InferenceEngine.State.ModelReady
            }
        }

    override suspend fun verifyPosixMmap(filePath: String): String =
        withContext(llamaDispatcher) {
            check(_nativeLibLoaded) { "Cannot verify POSIX mmap: native library not loaded" }
            verifyPosixMmapNative(filePath)
        }

    override suspend fun classifyWithGrammar(userPrompt: String, options: List<String>): String =
        withContext(llamaDispatcher) {
            check(_state.value is InferenceEngine.State.ModelReady) {
                "Cannot classify in ${stateLabel(_state.value)}"
            }
            require(userPrompt.isNotBlank()) { "User prompt cannot be blank" }
            require(options.size >= 2) { "Need at least 2 classification options" }
            classifyWithGrammarNative(userPrompt, options.joinToString(","))
        }

    /**
     * Unloads the model and frees resources, or reset error states
     */
    override fun cleanUp() {
        _cancelGeneration = true
        runBlocking(llamaDispatcher) {
            when (val state = _state.value) {
                is InferenceEngine.State.ModelReady -> {
                    Log.i(TAG, "Unloading model and free resources...")
                    _readyForSystemPrompt = false
                    _state.value = InferenceEngine.State.UnloadingModel

                    if (_nativeLibLoaded) unload()

                    _state.value = InferenceEngine.State.Initialized
                    Log.i(TAG, "Model unloaded!")
                    Unit
                }

                is InferenceEngine.State.Error -> {
                    if (!_nativeLibLoaded) {
                        Log.w(TAG, "Cannot reset error state: native library is not loaded.")
                        return@runBlocking
                    }
                    Log.i(TAG, "Resetting error states...")
                    _state.value = InferenceEngine.State.Initialized
                    Log.i(TAG, "States reset!")
                    Unit
                }

                else -> throw IllegalStateException("Cannot unload model in ${stateLabel(state)}")
            }
        }
    }

    /**
     * Cancel all ongoing coroutines and free GGML backends
     */
    override fun destroy() {
        _cancelGeneration = true
        runBlocking(llamaDispatcher) {
            _readyForSystemPrompt = false
            if (_nativeLibLoaded) {
                when (_state.value) {
                    is InferenceEngine.State.Uninitialized -> {}
                    is InferenceEngine.State.Initialized -> shutdown()
                    else -> { unload(); shutdown() }
                }
            }
        }
        llamaScope.cancel()
    }
}
